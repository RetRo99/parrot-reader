// A neural voice's models on onnxruntime-web, in a worker of their own (voice-pack.mjs starts it).
// The page ends the worker when the voice closes: a WebAssembly memory never shrinks, so ending
// the worker that owns it is the only way to give the models' memory back to the device.
// Open reads the model from CacheStorage. Run transfers a single inference's tensors.
// Render keeps Supertonic's tensors in the worker across steps. Replies are { id, out } or { id, error }.
import { measureAudio, selfCheckInputs } from "./voice-backend.mjs";
let ort = null;
let provider = "wasm", failRuns = false, failSelfCheck = false, lostSent = false;
const sessions = {};
let activeRender = null;
let fixedEstimatorInputs = [];

// ep "webgpu" loads the JSPI build (ort.jspi.min.mjs, under the host's 25 MiB file limit), or with kind "asyncify" (a browser without
// JSPI) ort.webgpu.min.mjs, whose 26.8 MB .wasm the host cannot serve whole: it comes as two parts, joined here and handed over.
async function runtime(ortDir, ep, kind) {
    if (ort) return ort;
    provider = ep === "webgpu" ? "webgpu" : "wasm";
    const base = new URL(ortDir, self.location.href).href;
    const asyncify = provider === "webgpu" && kind === "asyncify";
    ort = await import(base + (asyncify ? "ort.webgpu.min.mjs" : provider === "webgpu" ? "ort.jspi.min.mjs" : "ort.wasm.min.mjs"));
    ort.env.wasm.wasmPaths = base;
    if (asyncify) {
        const parts = [];
        for (const part of ["part1", "part2"]) {
            const answer = await fetch(base + "ort-wasm-simd-threaded.asyncify.wasm." + part);
            if (!answer.ok) throw new Error("ort asyncify " + part + ": " + answer.status);
            parts.push(new Uint8Array(await answer.arrayBuffer()));
        }
        const joined = new Uint8Array(parts[0].length + parts[1].length);
        joined.set(parts[0]); joined.set(parts[1], parts[0].length);
        ort.env.wasm.wasmBinary = joined;
    }
    // Already in a worker: onnxruntime's own proxy worker would only add a second one.
    ort.env.wasm.proxy = false;
    // Threads need a cross-origin isolated page (_headers: Document-Isolation-Policy, or COOP + COEP where that is unknown);
    // elsewhere (Safari, or a host without those headers) one thread. Capped at 4, measured 2026-11-04 (Kokoro int8, Heart,
    // 10 sentences, 18-core Mac): real-time factor 1.48 on 1 thread, 0.97 on 2, 0.74 on 4, 0.65 on 8, 0.62 on 12. Two threads are
    // still slower than speech; four are the first clearly faster, and beyond them 8 gains 12 percent while taking the page
    // thread's cores (hardwareConcurrency counts efficiency cores and hyperthreads on phones and laptops).
    // (docs/manual-qa-evidence/2026-11-04/web-tts-threads/NOTES.md)
    ort.env.wasm.numThreads = self.crossOriginIsolated ? Math.min(4, navigator.hardwareConcurrency || 1) : 1;
    return ort;
}

// Held until this worker is gone: the browser then frees it, and the page knows this memory is back (voice-pack.mjs `gone`).
let held = null;
const hold = (lock) => held ??= lock && self.navigator.locks
    // A refused request (storage blocked) must not hang the open: the worker goes on without the lock.
    ? new Promise((resolve) => navigator.locks.request(lock, () => { resolve(); return new Promise(() => {}); }).catch(resolve))
    : Promise.resolve();

// WebKit (also Chrome and Firefox on iPhone) cannot read a Blob of a big model back (QA-BUG-0880).
const WEBKIT = /AppleWebKit/.test(navigator.userAgent) && !/Chrome\/|Chromium|Edg\//.test(navigator.userAgent);

// The model's bytes from the browser's cache. Through a Blob they are read straight into one buffer (Chromium,
// Firefox); Response.arrayBuffer() gathers chunks first and peaks about 120 MB higher on Kokoro in Chromium
// (web/tools/voice-pack-memory.mjs). WebKit takes the second way at once, and anything whose Blob fails after
// all falls back to it.
async function readModel(cache, key, name) {
    const hit = () => caches.open(cache).then((store) => store.match(key));
    const first = await hit();
    if (!first) throw new Error("no model kept: " + name);
    if (!WEBKIT) {
        try {
            return new Uint8Array(await (await first.blob()).arrayBuffer());
        } catch (_) { /* below */ }
    }
    const again = WEBKIT ? first : await hit();
    if (!again) throw new Error("no model kept: " + name);
    return new Uint8Array(await again.arrayBuffer());
}

const tensor = ({ kind, data, dims }) => new ort.Tensor(kind, data, dims);

// An open tab may start this worker after a deploy, using the previous page's estimator protocol.
function runInputs(inputs, keys) {
    const fixed = [];
    const tensors = inputs.map((input, i) => {
        const key = keys?.[i];
        if (input) {
            const value = tensor(input);
            if (key) fixed[i] = { key, value };
            return value;
        }
        const previous = fixedEstimatorInputs[i];
        if (!key || previous?.key !== key) throw new Error("Missing fixed estimator input " + i);
        fixed[i] = previous;
        return previous.value;
    });
    fixedEstimatorInputs = fixed;
    return tensors;
}

// Firefox services a WebGPU device only when something is submitted to it, else every 100 ms: each GPUBuffer.mapAsync takes 100 ms, and the
// int8 pack makes 169 readbacks a sentence (onnxruntime runs DynamicQuantizeLinear and QuantizeLinear on the CPU): 17 s a sentence. While a run is
// in flight an empty submit every timer tick answers them in 4 ms (0.9 s a sentence). Measured: docs/manual-qa-evidence/2026-12-05/web-webgpu-ff/NOTES.md.
const FIREFOX = /Firefox\//.test(navigator.userAgent);
let gpuDevice = null;
async function keepBusy(stopped) {
    try { while (!stopped()) { gpuDevice.queue.submit([]); await new Promise((tick) => setTimeout(tick, 0)); } } catch (_) { /* a lost device: the run itself reports it */ }
}

// A lost GPU device is told to the page once; its next call goes to a wasm worker (voice-pack.mjs).
async function watchDevice() {
    try {
        const device = await ort.env.webgpu.device;
        if (FIREFOX) gpuDevice = device;
        device?.lost?.then((info) => {
            if (!lostSent) { lostSent = true; self.postMessage({ lost: String(info?.reason || "") + " " + String(info?.message || "") }); }
        });
    } catch (_) { /* no device to watch: a failing run is still caught */ }
}

async function infer(name, tensors, hooked = true) {
    const session = sessions[name];
    if (!session) throw new Error(name + " is not loaded");
    if (hooked && failRuns && provider === "webgpu") throw new Error("WebGPU run failed (test hook)");
    const feeds = {};
    session.inputNames.forEach((input, i) => { feeds[input] = tensors[i]; });
    let over = false;
    const busy = gpuDevice && provider === "webgpu" ? keepBusy(() => over) : null;
    try { return (await session.run(feeds))[session.outputNames[0]]; } finally { over = true; await busy; }
}

// One fixed estimator step and the vocoder on it, measured (voice-backend.mjs SELF_CHECK holds what wasm gave).
async function selfCheck() {
    const { estimator } = selfCheckInputs();
    const latent = await infer("vector_estimator", estimator.map(tensor), false);
    const wav = await infer("vocoder", [new ort.Tensor("float32", latent.data, latent.dims)], false);
    const measured = measureAudio(wav.data);
    if (failSelfCheck) measured.rmsDb += 30; // test hook: ?voiceFail=selfcheck
    return measured;
}

async function renderPhase(phase, id, inputs) {
    if (phase === "discard") {
        if (activeRender?.id === id) activeRender = null;
        return null;
    }
    if (phase === "begin") activeRender = { id, tensors: inputs.map(tensor), step: 0 };
    const current = activeRender;
    if (!current || current.id !== id) throw new Error("Supertonic render expired");
    if (phase === "vocode") {
        activeRender = null;
        return infer("vocoder", [current.tensors[0]]);
    }
    if (phase !== "begin" && phase !== "step") throw new Error("Invalid Supertonic render phase");
    const tensors = current.tensors;
    if (current.step > 0) tensors[5] = new ort.Tensor("float32", Float32Array.of(current.step), tensors[5].dims);
    const latent = await infer("vector_estimator", tensors);
    // A cancelled request can finish after a new piece starts. Only update its own state.
    tensors[0] = new ort.Tensor("float32", latent.data, tensors[0].dims);
    current.step++;
    return null;
}

self.onmessage = async ({ data: { id, type, name, cache, key, ortDir, inputs, keys, phase, render, lock, ep, runtime: kind, failRuns: fail, failSelfCheck: failCheck } }) => {
    try {
        if (type === "open") {
            await hold(lock);
            const bytes = await readModel(cache, key, name);
            failRuns = fail === true;
            failSelfCheck = failCheck === true;
            const runner = await runtime(ortDir, ep, kind);
            sessions[name] = await runner.InferenceSession.create(bytes, { executionProviders: [provider] });
            if (provider === "webgpu") await watchDevice();
            // onnxruntime has its own copy: free this one now (about 120 MB for Kokoro) instead of at the next garbage collection.
            bytes.buffer.transfer?.(0);
            self.postMessage({ id, out: name === "vocoder" ? { render: true } : null });
            return;
        }
        if (type === "selfcheck") {
            self.postMessage({ id, out: await selfCheck() });
            return;
        }
        let out;
        if (type === "render") {
            fixedEstimatorInputs = [];
            out = await renderPhase(phase, render, inputs);
        } else {
            activeRender = null;
            out = await infer(name, runInputs(inputs, name === "vector_estimator" ? keys : undefined));
        }
        if (!out) {
            self.postMessage({ id, out: null });
            return;
        }
        // The CPU output owns a fresh buffer from ONNX Runtime. No worker code reads it after this.
        const data = out.data;
        self.postMessage({ id, out: { data, dims: out.dims } }, [data.buffer]);
    } catch (error) {
        self.postMessage({ id, error: String(error && error.message || error) });
    }
};
