// A neural voice's models on onnxruntime-web, in a worker of their own (voice-pack.mjs starts it).
// The page ends the worker when the voice closes: a WebAssembly memory never shrinks, so ending
// the worker that owns it is the only way to give the models' memory back to the device.
// Messages: { id, type: "open", name, cache, key, ortDir } (the model is read from that CacheStorage entry, here, not sent) and { id, type: "run", name, inputs };
// each answered { id, out } or { id, error }.
let ort = null;
const sessions = {};

async function runtime(ortDir) {
    if (ort) return ort;
    ort = await import(new URL(ortDir + "ort.wasm.min.mjs", self.location.href).href);
    ort.env.wasm.wasmPaths = new URL(ortDir, self.location.href).href;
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

self.onmessage = async ({ data: { id, type, name, cache, key, ortDir, inputs, lock } }) => {
    try {
        if (type === "open") {
            await hold(lock);
            const bytes = await readModel(cache, key, name);
            sessions[name] = await (await runtime(ortDir)).InferenceSession.create(bytes, { executionProviders: ["wasm"] });
            // onnxruntime has its own copy: free this one now (about 120 MB for Kokoro) instead of at the next garbage collection.
            bytes.buffer.transfer?.(0);
            self.postMessage({ id, out: null });
            return;
        }
        const session = sessions[name];
        if (!session) throw new Error(name + " is not loaded");
        const feeds = {};
        session.inputNames.forEach((input, i) => { feeds[input] = new ort.Tensor(inputs[i].kind, inputs[i].data, inputs[i].dims); });
        const out = (await session.run(feeds))[session.outputNames[0]];
        self.postMessage({ id, out: { data: out.data, dims: out.dims } }); // copied, not moved: small
    } catch (error) {
        self.postMessage({ id, error: String(error && error.message || error) });
    }
};
