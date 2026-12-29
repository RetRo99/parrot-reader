// The neural voices on web (docs/web-voices-plan.md part 2, docs/web-supertonic-plan.md): a voice's
// pack, downloaded on demand from the web's mirror of the phones' GitHub release into the browser's
// cache, and its models run with onnxruntime-web in a worker of their own (voice-worker.mjs). globalThis.parrotVoices
// (Kokoro) and globalThis.parrotVoices.supertonic; the Kotlin side is WebVoicePack.kt.
// Self-check of the download: node web/tools/voice-pack-check.mjs
import { Sha256 } from "./book-zip.mjs";
import { audioProblem, chooseBackend, probeEnvironment, selfCheckProblem, selfCheckSlow, SELF_CHECK, switchesFrom } from "./voice-backend.mjs";

// The web's copy of the voice pack files (GitHub's release files refuse browsers): a public
// Hugging Face model repo (owner, 2026-10-25), every response with Access-Control-Allow-Origin;
// large files redirect (302/307) to Hugging Face's CDN, which fetch follows. Layout: flat,
// <mirror><asset name>, the last part of each manifest url (e.g. <mirror>kokoro-model.int8.onnx).
// Flat means a changed file takes a new asset name, or it would overwrite the version before it.
// Which files, and their size and sha256, come from voice-manifest.json in the app itself (the
// phones' kokoro-misaki entry), so the mirror can never hand the app other files.
export const VOICE_MIRROR = "https://huggingface.co/Retro99/parrot-tts-models/resolve/main/";

export const GITHUB_RELEASES = "https://github.com/RetRo99/tts-models/releases/download/";

// One cache per pack: its mark, cleanup and removal then cannot reach the other's files. Kokoro's
// keeps the name it always had, so a pack kept by an earlier build stays installed.
export const SUPERTONIC_CACHE = "parrot-voices-supertonic";
const CACHE = "parrot-voices", MARK = "installed.json", SHA = "X-Parrot-Sha256";
const ASSET = /^([A-Za-z0-9._-]+)\/([A-Za-z0-9._-]+)$/;
// Checks only (not a release, a loopback address): ?voiceMirror=http://127.0.0.1:<port>/ , kept
// for later loads; ?voiceMirror= alone goes back to VOICE_MIRROR.
const LOOPBACK = /^http:\/\/(localhost|127\.0\.0\.1):[0-9]{1,5}\/$/, OVERRIDE = "parrot.voiceMirror";

// `keepAlso`: the app's own addresses kept with the pack (onnxruntime-web's files), so sw.js can
// answer for them offline; they are not counted in the pack's size. Each pack keeps its own copy,
// so removing one leaves the other able to run offline. `runtimeAlso`: this app version's GPU runtime addresses (keepRuntime
// may have kept them): the pruning spares them but never creates them.
export function createVoicePacks({ fetch, caches, mirror, manifestUrl, origin, keepAlso = [], runtimeAlso = [], cacheName = CACHE }) {
    const key = (sha) => origin + "/voices/" + sha;
    const markKey = origin + "/voices/" + MARK;
    let manifestText = null, aborter = null;
    let current = null; // the app's manifest entry last asked about: files are read by its hashes only
    const listed = (entry) => entry.files.map(({ path, size, sha256 }) => ({ path, size, sha256: sha256.toLowerCase() }));
    const same = (mark, entry) => mark.version === entry.version && JSON.stringify(mark.files) === JSON.stringify(listed(entry));

    const mirrorUrl = (url) => {
        if (typeof url !== "string" || !url.startsWith(GITHUB_RELEASES)) return null;
        const [, tag, name] = ASSET.exec(url.slice(GITHUB_RELEASES.length)) || [];
        return name && ![tag, name].some((part) => part === "." || part === "..") ? mirror + name : null;
    };

    async function installedMark() {
        if (!(await caches.has(cacheName))) return null;
        const hit = await (await caches.open(cacheName)).match(markKey);
        return hit ? JSON.parse(await hit.text()) : null;
    }

    // One file into the cache, hashed while it streams; kept only when size and hash match. The bytes go from
    // the network to the cache in chunks and are never held whole: a phone has little memory, and a Blob of
    // Kokoro's size cannot be put or read back in WebKit (QA-BUG-0880). A stream that ends wrong errors the
    // put, which then stores nothing.
    async function fetchOne(cache, file, signal, onBytes) {
        const answer = await fetch(mirrorUrl(file.url), { signal, cache: "no-store" });
        if (!answer.ok || !answer.body) throw new Error(file.path + ": " + answer.status);
        const hash = new Sha256(), sha = file.sha256.toLowerCase();
        let got = 0, failure = null;
        const checked = new TransformStream({
            transform(chunk, controller) {
                try {
                    if (got + chunk.length > file.size) throw new Error(file.path + " is longer than the manifest says");
                    hash.update(chunk);
                    got += chunk.length;
                    onBytes(chunk.length);
                } catch (error) { failure = error; throw error; }
                controller.enqueue(chunk);
            },
            flush() {
                if (got !== file.size || hash.hex() !== sha) {
                    failure = new Error(file.path + " is not the file in the manifest");
                    throw failure;
                }
            },
        });
        try {
            await cache.put(key(sha), new Response(answer.body.pipeThrough(checked), { headers: { [SHA]: sha, "Content-Length": String(file.size) } }));
        } catch (error) {
            // Whatever failed (a wrong byte, a dropped or aborted stream), a browser may still have kept something: nothing stays.
            await cache.delete(key(sha)).catch(() => {});
            throw failure || error; // the browser may report its own error for what the check refused
        }
    }

    // True when the file kept under its hash really is that file: its bytes are hashed again, because the header
    // only says what a download meant to keep (a killed tab or a browser's partial write can leave other bytes).
    // A kept file that is not it is deleted, so it is fetched again.
    async function keptRight(cache, file) {
        const sha = file.sha256.toLowerCase();
        const hit = await cache.match(key(sha));
        if (!hit) return false;
        let right = false;
        try {
            if (hit.headers.get(SHA) === sha && hit.body) {
                const reader = hit.body.getReader(), hash = new Sha256();
                let got = 0;
                for (;;) {
                    const { done, value } = await reader.read();
                    if (done) break;
                    hash.update(value);
                    got += value.length;
                }
                right = got === file.size && hash.hex() === sha;
            }
        } catch (_) { /* unreadable: not right */ }
        if (!right) await cache.delete(key(sha)).catch(() => {});
        return right;
    }

    // An app file kept with the pack so sw.js can answer for it offline (no-op when already kept).
    async function keepAddress(cache, address, signal) {
        if (await cache.match(address)) return;
        const answer = await fetch(address, { signal });
        // A sign-in page (hotel or airport Wi-Fi) answers 200 with HTML: never keep it as code.
        if (!answer.ok || /text\/html/i.test(answer.headers.get("Content-Type") || "")) throw new Error(address + ": " + answer.status);
        await cache.put(address, answer);
    }

    return {
        mirror, mirrorUrl,

        /**
         * Keeps more of the app's runtime files with the pack (the WebGPU build of onnxruntime, fetched only once a voice
         * ran on the GPU). They are not part of "installed", so a pack kept before this build stays installed.
         */
        async keepRuntime(addresses) {
            const cache = await caches.open(cacheName);
            for (const address of addresses) await keepAddress(cache, address);
        },

        /** The app's voice-manifest.json as text, or null when it cannot be read. Asked once per page. */
        async manifest() {
            if (manifestText) return manifestText;
            try {
                const answer = await fetch(manifestUrl);
                if (answer.ok) manifestText = await answer.text();
            } catch (_) { /* offline on a first visit: the voice is not offered */ }
            return manifestText;
        },

        /**
         * JSON {version, bytes, files} of the pack in the cache when it is the manifest entry
         * `entryJson` (the app's), or null. A pack an older app kept is not it: its mark and the
         * files the entry does not list go, so the download is offered again.
         */
        async installed(entryJson) {
            current = JSON.parse(entryJson);
            const mark = await installedMark();
            if (!mark) return null;
            const cache = await caches.open(cacheName);
            if (same(mark, current)) {
                // onnxruntime's files of this app version are kept with the pack; without them it cannot run offline.
                for (const address of keepAlso) if (!(await cache.match(address))) return null;
                return JSON.stringify(mark);
            }
            const keep = new Set([...listed(current).map((file) => key(file.sha256)), ...keepAlso, ...runtimeAlso]);
            for (const request of await cache.keys()) if (!keep.has(request.url)) await cache.delete(request.url);
            return null;
        },

        /**
         * Downloads the manifest entry `entryJson` (checked by the Kotlin side). Files already kept
         * with the right hash are not fetched again, so a failed, closed or reloaded download goes on
         * where it was. "ok", "cancelled" or "failed: <why>".
         */
        async download(entryJson, onProgress) {
            const entry = current = JSON.parse(entryJson);
            const files = entry.files;
            if (!files.length || files.some((file) => !mirrorUrl(file.url))) return "failed: a file outside the release";
            const total = files.reduce((sum, file) => sum + file.size, 0);
            aborter = new AbortController();
            const signal = aborter.signal;
            try {
                const cache = await caches.open(cacheName);
                let done = 0;
                const missing = [];
                for (const file of files) {
                    if (await keptRight(cache, file)) done += file.size;
                    else missing.push(file);
                }
                onProgress(done, total);
                for (const file of missing) {
                    if (signal.aborted) return "cancelled";
                    await fetchOne(cache, file, signal, (bytes) => { done += bytes; if (!signal.aborted) onProgress(done, total); });
                }
                for (const address of keepAlso) {
                    if (signal.aborted) return "cancelled";
                    await keepAddress(cache, address, signal);
                }
                if (signal.aborted) return "cancelled";
                const mark = { version: entry.version, bytes: total, files: listed(entry) };
                await cache.put(markKey, new Response(JSON.stringify(mark), { headers: { "Content-Type": "application/json" } }));
                // What no file of this version uses (an older version's) goes.
                const keep = new Set([markKey, ...keepAlso, ...runtimeAlso, ...mark.files.map((file) => key(file.sha256))]);
                for (const request of await cache.keys()) if (!keep.has(request.url)) await cache.delete(request.url);
                return "ok";
            } catch (error) {
                if (signal.aborted) return "cancelled";
                // The browser's storage for this site is full: the reader is told so (WebKokoroVoice).
                return error && error.name === "QuotaExceededError" ? "quota" : "failed: " + String(error && error.message || error);
            } finally {
                aborter = null;
            }
        },

        cancel() { if (aborter) aborter.abort(); },

        /** Deletes the pack; the bytes it held (the files kept, finished or not). */
        async remove() {
            if (!(await caches.has(cacheName))) return 0;
            const cache = await caches.open(cacheName);
            let freed = 0;
            for (const request of await cache.keys()) {
                if (request.url === markKey) continue;
                const hit = await cache.match(request.url);
                freed += Number(hit?.headers.get("Content-Length")) || 0;
            }
            await caches.delete(cacheName);
            return freed;
        },

        /** Where an installed file is kept by its path in the pack, { cache, key } for the worker to read itself, or null. */
        async where(path) {
            const file = current?.files.find((one) => one.path === path);
            const at = file && key(file.sha256.toLowerCase());
            return at && await (await caches.open(cacheName)).match(at) ? { cache: cacheName, key: at } : null;
        },

        /** An installed file's bytes by its path in the pack, or null. The voices do not use it: the worker reads its own model. */
        async read(path) {
            const file = current?.files.find((one) => one.path === path);
            const hit = file && await (await caches.open(cacheName)).match(key(file.sha256.toLowerCase()));
            return hit ? new Uint8Array(await hit.arrayBuffer()) : null;
        },
    };
}

// ---- The model, with onnxruntime-web ----

// web/app/build.gradle.kts copies onnxruntime-web's three files here; the version is in the
// name because the host keeps .wasm files for a year (_headers), so a new version needs a new folder.
const ORT_DIR = "ort-1.30.0/";
const ORT_FILES = ["ort.wasm.min.mjs", "ort-wasm-simd-threaded.mjs", "ort-wasm-simd-threaded.wasm"];
// The JSPI build, for the GPU (the other WebGPU builds are over the host's 25 MiB file limit). Not in ORT_FILES: that list
// decides "the pack is installed", and a user who has the pack must not be asked to download it again.
const JSPI_FILES = ["ort.jspi.min.mjs", "ort-wasm-simd-threaded.jspi.mjs", "ort-wasm-simd-threaded.jspi.wasm"];
// The asyncify build, for a browser with WebGPU and no JSPI (desktop Safari). Its .wasm is 26.8 MB, over the host's 25 MiB limit, so
// the build ships it in two parts and voice-worker.mjs joins them.
const ASYNCIFY_FILES = ["ort.webgpu.min.mjs", "ort-wasm-simd-threaded.asyncify.mjs", "ort-wasm-simd-threaded.asyncify.wasm.part1", "ort-wasm-simd-threaded.asyncify.wasm.part2"];

// Each open voice runs in a worker of its own (voice-worker.mjs), ended when the voice closes: the
// models' WebAssembly memory never shrinks, so ending its worker is the only way to give it back
// (docs/manual-qa-evidence/2026-11-03/web-tts-memory/NOTES.md). It also keeps inference off the page.
let startWorker = () => new Worker(new URL("voice-worker.mjs", document.baseURI), { type: "module" });
// For web/tools/voice-pack-check.mjs: a fake worker in place of the real one.
export function useWorkerForTest(start) { startWorker = start; }

// A worker that never answers (a hung Wasm call, a stalled pack read) must not hold the voice's lock
// for ever. Slowest honest times measured on a loaded Mac (NOTES, fix round 2): a full 510-id Kokoro
// piece 47 s, a whole open 1.3 s; so 300 s per run and 180 s per open leave room for a phone several
// times slower. A page frozen in the background may fire a timer late: the voice recovers from that
// like any failure (the next run reopens). A timeout ends the worker. retry: how long a voice that
// gave up reopening waits before it tries once more (about a page or two of reading). freed: the
// longest a new open waits for an ended worker to be gone (see `gone` below).
export const DEFAULT_LIMITS = { open: 180000, run: 300000, retry: 60000, freed: 3000, selfCheck: SELF_CHECK.maxMs };
let limits = DEFAULT_LIMITS;
export function useLimitsForTest(ms) { limits = { ...DEFAULT_LIMITS, ...ms }; }

// Resolves once every ended worker is gone. terminate() only asks: a worker busy in a model run keeps
// its thread, and its WebAssembly memory, until the browser forces it about 2 s later (Chromium), so
// a model opened at once would sit beside the old one (a switch peaked ~200 MB higher, NOTES of
// 2026-11-03 web-tts-worker-fixes). Each worker holds a Web Lock for its life (voice-worker.mjs); the
// browser frees it when the worker's thread is gone, the only signal there is. An idle worker goes at once.
let gone = Promise.resolve();
const locks = globalThis.navigator?.locks;

function modelWorker(backend = "wasm") {
    const worker = startWorker(), waiting = new Map();
    const lock = locks && "parrot-voice-worker-" + crypto.randomUUID();
    let next = 0, ended = null, endedWith;
    let canRender = false, lost = null;
    // Rejects when the worker ends: what an open waits on outside the worker (a pack read) stops then too.
    const dead = new Promise((_, reject) => { endedWith = reject; });
    dead.catch(() => {});
    // A worker that failed, timed out or was closed is ended for good and every waiting request rejected.
    const fail = (error) => {
        if (!ended) {
            ended = error;
            worker.terminate();
            endedWith(error);
            // At the cap the request is withdrawn, and one the browser refuses (storage blocked) waits for nothing.
            const stop = new AbortController();
            const freed = new Promise((resolve) => setTimeout(() => { stop.abort(); resolve(); }, limits.freed));
            if (lock) gone = Promise.all([gone, Promise.race([locks.request(lock, { signal: stop.signal }, () => {}).catch(() => {}), freed])]);
        }
        for (const [, [, reject]] of waiting) reject(error);
        waiting.clear();
    };
    worker.onmessage = ({ data }) => {
        if (data.lost !== undefined) {
            // The GPU device went away: what waits on it would never be answered. The voice moves to wasm (models.withWorker).
            lost = new Error("WebGPU device lost: " + data.lost);
            for (const [, [, reject]] of waiting) reject(lost);
            waiting.clear();
            return;
        }
        const [resolve, reject] = waiting.get(data.id) || []; // a late reply (its request timed out) is dropped
        waiting.delete(data.id);
        if (data.error) reject?.(new Error(data.error)); else resolve?.(data.out);
    };
    // The worker could not load (offline without its file) or ran out of memory, or sent what cannot be read.
    worker.onerror = (event) => { event.preventDefault?.(); fail(new Error("the voice's worker failed: " + (event.message || "no reason"))); };
    worker.onmessageerror = () => fail(new Error("the voice's worker failed: unreadable message"));
    const ask = (message, transfer = [], limit = 0) => new Promise((resolve, reject) => {
        if (ended) { reject(ended); return; }
        const id = next++;
        const timer = limit && setTimeout(() => fail(new Error("the voice's worker timed out (" + message.type + ")")), limit);
        const settle = (call) => (value) => { clearTimeout(timer); call(value); };
        waiting.set(id, [settle(resolve), settle(reject)]);
        try {
            worker.postMessage({ id, ...message }, transfer);
        } catch (error) {
            waiting.delete(id);
            settle(reject)(error);
        }
    });
    const api = {
        // An open's requests have no limit of their own: the whole open is under one (models.open).
        // `model` is where the worker reads the model from the browser's cache itself: the page never holds its bytes.
        // `extra`: for a WebGPU worker, { ep: "webgpu", failRuns, failSelfCheck }; a wasm worker's message is what it always was.
        async open(name, model, extra = {}) {
            const out = await ask({ type: "open", name, cache: model.cache, key: model.key, ortDir: ORT_DIR, lock, ...extra });
            if (name === "vocoder") canRender = out?.render === true;
        },
        // A WebGPU worker gets its inputs by copy, so a run that fails there can be repeated on wasm.
        run: (name, inputs, transfer) => ask({ type: "run", name, inputs }, backend === "webgpu" ? [] : transfer, limits.run),
        selfCheck: () => ask({ type: "selfcheck" }, [], limits.run),
        backend,
        get lost() { return lost; },
        renderer() {
            if (!canRender) return null;
            const render = next++;
            const stage = (phase, inputs, transfer) => ask({ type: "render", phase, render, inputs }, backend === "webgpu" ? [] : transfer, limits.run);
            return {
                backend, owner: api,
                begin: (inputs) => stage("begin", inputs, inputs.map(({ data }) => data.buffer)),
                step: () => stage("step"),
                vocode: () => stage("vocode"),
                discard: () => stage("discard").catch(() => {}),
            };
        },
        whileAlive: (promise) => Promise.race([promise, dead]),
        get failed() { return ended !== null; },
        end(error = new Error("the voice was closed")) { fail(error); },
    };
    return api;
}

// What the page's browser offers for WebGPU, and the test switch (?voiceBackend, ?voiceFail; voice-backend.mjs). Read once.
let environment = null, switches = null;
const forgetFalls = [];
export function useEnvironmentForTest(value) { environment = value && Promise.resolve(value); forgetFalls.forEach((forget) => forget()); }
export function useSwitchesForTest(value) { switches = value; }
const logLine = (...parts) => console.debug("[parrot-voice]", ...parts);
function testSwitches() {
    if (switches) return switches;
    try {
        const read = switchesFrom({
            search: location.search, host: location.hostname, release: !!globalThis.parrotRelease,
            stored: { voiceBackend: localStorage.getItem("parrot.voiceBackend"), voiceFail: localStorage.getItem("parrot.voiceFail"), voiceRuntime: localStorage.getItem("parrot.voiceRuntime") },
        });
        for (const [key, value] of Object.entries(read.keep)) {
            if (value) localStorage.setItem("parrot." + key, value); else localStorage.removeItem("parrot." + key);
        }
        return read;
    } catch (_) { /* no page or no storage: no switch */ }
    return { forced: null, fail: null, runtime: null, keep: {} };
}

// A voice's models (name -> file in its pack), opened together in one worker and closed together.
// After a failure (worker error, timeout) the next run opens them again from the same pack, so the
// voice comes back by itself; a close forgets the pack, so nothing reopens after it.
// `gpu`: the voice may run on WebGPU (Supertonic only). It does when the browser can (voice-backend.mjs chooseBackend); it
// then runs a small self-check before its first sentence. A failed WebGPU open, a failed self-check, a run that throws, a lost
// device or audio that is not finite or is silent each send the voice to wasm (the sentence is made again there) until the
// page is reloaded: the listener hears every sentence either way.
function models(files, voice, gpu = false) {
    let worker = null, opening = null, starting = null, pack = null, epoch = 0, wasmOnly = false;
    forgetFalls.push(() => { wasmOnly = false; });
    const gpuRuntime = (runtime) => (runtime === "asyncify" ? ASYNCIFY_FILES : JSPI_FILES).map((name) => new URL(ORT_DIR + name, globalThis.document?.baseURI ?? "http://localhost/").href);
    async function choose() {
        if (!gpu) return { backend: "wasm" };
        const forced = testSwitches().forced;
        if (wasmOnly) return { backend: "wasm", why: "after a WebGPU problem" };
        environment ??= probeEnvironment();
        return chooseBackend({ supertonic: true, forced, forcedRuntime: testSwitches().runtime, ...(await environment) });
    }
    // The voice leaves the GPU for good (until reload). `used`: the worker that failed, ended here; one line per fall.
    function fallBack(used, cause) {
        if (used.fellBack) return;
        used.fellBack = true;
        wasmOnly = true;
        logLine(voice, "falls back to wasm:", String(cause?.message || cause));
        used.end(cause instanceof Error ? cause : new Error(String(cause)));
    }
    function start(packs) {
        if (worker && !worker.failed) return Promise.resolve();
        worker = null; // a failed worker is forgotten: a new one starts
        // One open at a time: a caller that gave up (cancelled) must not start a second one beside it.
        return opening ??= (async () => {
            const mine = epoch;
            let choice = gpu ? await choose() : { backend: "wasm" };
            for (;;) {
                const webgpu = choice.backend === "webgpu";
                const one = starting = modelWorker(choice.backend);
                if (mine !== epoch) one.end(); // closed while the browser was being asked: the open below is rejected at once
                const timer = setTimeout(() => one.end(new Error("the voice's worker timed out (open)")), limits.open);
                try {
                    // The models load only once the workers ended before are gone (or after limits.freed).
                    await one.whileAlive(gone);
                    const flags = webgpu ? { ep: "webgpu", runtime: choice.runtime, ...(testSwitches().fail === "webgpu" ? { failRuns: true } : {}), ...(testSwitches().fail === "selfcheck" ? { failSelfCheck: true } : {}) } : {};
                    for (const [name, path] of files) {
                        const model = await one.whileAlive(packs.where(path));
                        if (!model) throw new Error("no " + voice + " model kept: " + name);
                        await one.open(name, model, flags);
                    }
                    if (webgpu) {
                        // Timed, and run once more when slow: the first run pays the shader compile, so only a card that is slow warm too goes to wasm.
                        const timed = async () => { const began = performance.now(); return { measured: await one.whileAlive(one.selfCheck()), ms: performance.now() - began }; };
                        let check = await timed();
                        if (selfCheckSlow(check.ms, limits.selfCheck)) check = await timed();
                        const problem = selfCheckProblem(check.measured, SELF_CHECK) ?? selfCheckSlow(check.ms, limits.selfCheck);
                        if (problem) throw new Error(problem);
                    }
                } catch (error) {
                    one.end(error);
                    // A close that came during the open is not a GPU problem.
                    if (!webgpu || mine !== epoch) throw error;
                    wasmOnly = true;
                    logLine(voice, "WebGPU open failed, falling back to wasm:", String(error?.message || error));
                    choice = { backend: "wasm", why: "after a WebGPU problem" };
                    continue;
                } finally {
                    clearTimeout(timer);
                    starting = null;
                }
                // A close that came after the last reply ended this worker: it must not bring the pack back.
                if (one.failed) throw new Error("the voice was closed");
                if (gpu) logLine(voice, "backend:", choice.backend, "(" + choice.why + ")");
                // Kept for offline use only now that it worked: the worker has just fetched these (immutable), so they come from the HTTP cache.
                if (webgpu) Promise.resolve().then(() => packs.keepRuntime?.(gpuRuntime(choice.runtime))).catch(() => {});
                worker = one;
                pack = packs;
                return;
            }
        })().finally(() => { opening = null; });
    }
    // Reopens since the last good one: a voice that cannot open (out of memory) stops trying after
    // three, then tries once more each time `limits.retry` has passed since the last failed try.
    let reopenFailures = 0, lastFailure = 0;
    async function ensure() {
        if (pack && worker?.backend === "webgpu" && worker.lost) fallBack(worker, worker.lost);
        if (pack && (!worker || worker.failed)) {
            if (reopenFailures >= 3 && performance.now() - lastFailure < limits.retry) throw new Error(voice + " could not be reopened");
            try {
                await start(pack);
                reopenFailures = 0;
            } catch (error) {
                reopenFailures++;
                lastFailure = performance.now();
                throw error;
            }
        }
        if (!worker) throw new Error(voice + " is not loaded");
    }
    // `use` runs on the current worker; on a WebGPU worker a failure moves the voice to wasm and `use` runs again there.
    async function withWorker(use) {
        for (;;) {
            await ensure();
            const used = worker;
            try {
                return await use(used);
            } catch (error) {
                if (used.backend !== "webgpu" || !pack) throw error;
                fallBack(used, error);
            }
        }
    }
    // Audio from a WebGPU vocoder is checked before anyone hears it.
    const checked = (backend, out) => {
        const problem = backend === "webgpu" && out?.data ? audioProblem(out.data) : null;
        if (problem) throw new Error(problem);
        return out;
    };
    // A renderer survives the voice's move to wasm: it remembers its begin inputs and the steps done, and replays them there.
    function resilient(first) {
        let current = first, begun = null, steps = 0;
        const replay = async () => {
            current = await withWorker((one) => one.renderer());
            if (!current) throw new Error(voice + " cannot render here");
            if (begun) {
                await current.begin(begun);
                for (let i = 0; i < steps; i++) await current.step();
            }
        };
        const guard = async (call) => {
            for (;;) {
                const used = current;
                try {
                    return await call(used);
                } catch (error) {
                    if (used.backend !== "webgpu" || !pack) throw error;
                    fallBack(used.owner, error);
                    await replay();
                }
            }
        };
        return {
            begin: async (inputs) => { await guard((r) => r.begin(inputs)); begun = inputs; steps = 0; },
            step: async () => { await guard((r) => r.step()); steps++; },
            vocode: () => guard(async (r) => checked(r.backend, await r.vocode())),
            discard: () => current.discard(),
        };
    }
    return {
        open(packs) {
            reopenFailures = 0;
            return start(packs);
        },
        run: (name, inputs, transfer) => withWorker(async (one) => {
            const out = await one.run(name, inputs, transfer);
            return name === "vocoder" ? checked(one.backend, out) : out;
        }),
        async renderer() {
            const first = await withWorker((one) => one.renderer());
            return first && resilient(first);
        },
        async close() {
            epoch++;
            pack = null;
            starting?.end(); // an open still going is ended at once, its reads and requests rejected
            await opening?.catch(() => {});
            const was = worker;
            worker = null;
            was?.end();
        },
    };
}

const kokoroModels = models([["model", "model.int8.onnx"]], "Kokoro");

export const kokoro = {
    /** Loads the installed pack's model; resolves when it can run. */
    open: (packs) => kokoroModels.open(packs),
    /** One piece. When transferStyle is set, the caller gives the worker its style buffer. */
    async run(ids, style, speed, transferStyle = false) {
        const tokens = BigInt64Array.from(ids, (id) => BigInt(id));
        const rate = Float32Array.of(speed);
        const transfer = [tokens.buffer, rate.buffer];
        if (transferStyle) transfer.push(style.buffer);
        const out = await kokoroModels.run("model", [
            { kind: "int64", data: tokens, dims: [1, tokens.length] },
            { kind: "float32", data: style, dims: [1, style.length] },
            { kind: "float32", data: rate, dims: [1] },
        ], transfer);
        return out.data;
    },
    close: () => kokoroModels.close(),
    wavUrl: (bytes) => URL.createObjectURL(new Blob([bytes], { type: "audio/wav" })),
    revoke: (url) => URL.revokeObjectURL(url),
};

// Supertonic's four models, in one worker. Its pipeline is the shared Kotlin SupertonicOnnx, which
// asks for one model at a time.
const supertonicModels = models(["duration_predictor", "text_encoder", "vector_estimator", "vocoder"].map((name) => [name, name + ".int8.onnx"]), "Supertonic", true);

export const supertonic = {
    /** Loads the installed pack's models; resolves when they can run. */
    open: (packs) => supertonicModels.open(packs),
    /** One run with ordered { kind, data, dims } inputs. transferInputs gives the worker their buffers. */
    run: (name, inputs, transferInputs = false) => supertonicModels.run(
        name, inputs, transferInputs ? [...new Set(inputs.map(({ data }) => data.buffer))] : undefined,
    ),
    /** One piece keeps its intermediate tensors in the same worker until vocoded or discarded. */
    renderer: () => supertonicModels.renderer(),
    close: () => supertonicModels.close(),
};

function chosenMirror() {
    if (globalThis.parrotRelease) return VOICE_MIRROR;
    try {
        const asked = new URLSearchParams(location.search).get("voiceMirror");
        if (asked !== null) {
            if (LOOPBACK.test(asked)) localStorage.setItem(OVERRIDE, asked);
            else localStorage.removeItem(OVERRIDE);
        }
        const kept = localStorage.getItem(OVERRIDE);
        if (kept && LOOPBACK.test(kept)) return kept;
    } catch (_) { /* no storage: the mirror */ }
    return VOICE_MIRROR;
}

export function installParrotVoices(useDefaultMirror = false) {
    if (globalThis.parrotVoices || !globalThis.caches) return;
    testSwitches(); // reads and keeps ?voiceBackend / ?voiceFail now: the app may rewrite the address before a voice opens
    // onnxruntime-web is not in the offline list (14 MB few readers use): it is kept with the pack.
    const keepAlso = ORT_FILES.map((name) => new URL(ORT_DIR + name, document.baseURI).href);
    // The GPU runtime files of this app version (kept by keepRuntime after a good WebGPU open): a pack update must not prune them.
    const runtimeAlso = [...JSPI_FILES, ...ASYNCIFY_FILES].map((name) => new URL(ORT_DIR + name, document.baseURI).href);
    const setup = { fetch: globalThis.fetch.bind(globalThis), caches: globalThis.caches, mirror: useDefaultMirror ? VOICE_MIRROR : chosenMirror(), manifestUrl: new URL("voice-manifest.json", document.baseURI).href, origin: location.origin, keepAlso, runtimeAlso };
    const packs = createVoicePacks(setup);
    const supertonicPack = createVoicePacks({ ...setup, cacheName: SUPERTONIC_CACHE });
    globalThis.parrotVoices = {
        ...packs, kokoro: { ...kokoro, open: () => kokoro.open(packs) },
        supertonic: { ...supertonicPack, ...supertonic, open: () => supertonic.open(supertonicPack) },
    };
}
