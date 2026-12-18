// The neural voices on web (docs/web-voices-plan.md part 2, docs/web-supertonic-plan.md): a voice's
// pack, downloaded on demand from the web's mirror of the phones' GitHub release into the browser's
// cache, and its models run with onnxruntime-web in a worker of their own (voice-worker.mjs). globalThis.parrotVoices
// (Kokoro) and globalThis.parrotVoices.supertonic; the Kotlin side is WebVoicePack.kt.
// Self-check of the download: node web/tools/voice-pack-check.mjs
import { Sha256 } from "./book-zip.mjs";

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
// so removing one leaves the other able to run offline.
export function createVoicePacks({ fetch, caches, mirror, manifestUrl, origin, keepAlso = [], cacheName = CACHE }) {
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

    return {
        mirror, mirrorUrl,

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
            const keep = new Set([...listed(current).map((file) => key(file.sha256)), ...keepAlso]);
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
                    if (await cache.match(address)) continue;
                    const answer = await fetch(address, { signal });
                    // A sign-in page (hotel or airport Wi-Fi) answers 200 with HTML: never keep it as code.
                    if (!answer.ok || /text\/html/i.test(answer.headers.get("Content-Type") || "")) throw new Error(address + ": " + answer.status);
                    await cache.put(address, answer);
                }
                if (signal.aborted) return "cancelled";
                const mark = { version: entry.version, bytes: total, files: listed(entry) };
                await cache.put(markKey, new Response(JSON.stringify(mark), { headers: { "Content-Type": "application/json" } }));
                // What no file of this version uses (an older version's) goes.
                const keep = new Set([markKey, ...keepAlso, ...mark.files.map((file) => key(file.sha256))]);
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
export const DEFAULT_LIMITS = { open: 180000, run: 300000, retry: 60000, freed: 3000 };
let limits = DEFAULT_LIMITS;
export function useLimitsForTest(ms) { limits = { ...DEFAULT_LIMITS, ...ms }; }

// Resolves once every ended worker is gone. terminate() only asks: a worker busy in a model run keeps
// its thread, and its WebAssembly memory, until the browser forces it about 2 s later (Chromium), so
// a model opened at once would sit beside the old one (a switch peaked ~200 MB higher, NOTES of
// 2026-11-03 web-tts-worker-fixes). Each worker holds a Web Lock for its life (voice-worker.mjs); the
// browser frees it when the worker's thread is gone, the only signal there is. An idle worker goes at once.
let gone = Promise.resolve();
const locks = globalThis.navigator?.locks;

function modelWorker() {
    const worker = startWorker(), waiting = new Map();
    const lock = locks && "parrot-voice-worker-" + crypto.randomUUID();
    let next = 0, ended = null, endedWith;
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
        worker.postMessage({ id, ...message }, transfer);
    });
    return {
        // An open's requests have no limit of their own: the whole open is under one (models.open).
        // `model` is where the worker reads the model from the browser's cache itself: the page never holds its bytes.
        open: (name, model) => ask({ type: "open", name, cache: model.cache, key: model.key, ortDir: ORT_DIR, lock }),
        run: (name, inputs) => ask({ type: "run", name, inputs }, [], limits.run),
        whileAlive: (promise) => Promise.race([promise, dead]),
        get failed() { return ended !== null; },
        end(error = new Error("the voice was closed")) { fail(error); },
    };
}

// A voice's models (name -> file in its pack), opened together in one worker and closed together.
// After a failure (worker error, timeout) the next run opens them again from the same pack, so the
// voice comes back by itself; a close forgets the pack, so nothing reopens after it.
function models(files, voice) {
    let worker = null, opening = null, starting = null, pack = null;
    function start(packs) {
        if (worker && !worker.failed) return Promise.resolve();
        worker = null; // a failed worker is forgotten: a new one starts
        // One open at a time: a caller that gave up (cancelled) must not start a second one beside it.
        return opening ??= (async () => {
            const one = starting = modelWorker();
            const timer = setTimeout(() => one.end(new Error("the voice's worker timed out (open)")), limits.open);
            try {
                // The models load only once the workers ended before are gone (or after limits.freed).
                await one.whileAlive(gone);
                for (const [name, path] of files) {
                    const model = await one.whileAlive(packs.where(path));
                    if (!model) throw new Error("no " + voice + " model kept: " + name);
                    await one.open(name, model);
                }
            } catch (error) {
                one.end(error);
                throw error;
            } finally {
                clearTimeout(timer);
                starting = null;
            }
            // A close that came after the last reply ended this worker: it must not bring the pack back.
            if (one.failed) throw new Error("the voice was closed");
            worker = one;
            pack = packs;
        })().finally(() => { opening = null; });
    }
    // Reopens since the last good one: a voice that cannot open (out of memory) stops trying after
    // three, then tries once more each time `limits.retry` has passed since the last failed try.
    let reopenFailures = 0, lastFailure = 0;
    return {
        open(packs) {
            reopenFailures = 0;
            return start(packs);
        },
        async run(name, inputs) {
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
            const one = worker;
            if (!one) throw new Error(voice + " is not loaded");
            return one.run(name, inputs);
        },
        async close() {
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
    /** One piece: ids (Int32Array, padded), style row, speed. Resolves to the samples (Float32Array). */
    async run(ids, style, speed) {
        const out = await kokoroModels.run("model", [
            { kind: "int64", data: BigInt64Array.from(ids, (id) => BigInt(id)), dims: [1, ids.length] },
            { kind: "float32", data: style, dims: [1, style.length] },
            { kind: "float32", data: Float32Array.of(speed), dims: [1] },
        ]);
        return out.data;
    },
    close: () => kokoroModels.close(),
    wavUrl: (bytes) => URL.createObjectURL(new Blob([bytes], { type: "audio/wav" })),
    revoke: (url) => URL.revokeObjectURL(url),
};

// Supertonic's four models, in one worker. Its pipeline is the shared Kotlin SupertonicOnnx, which
// asks for one model at a time.
const supertonicModels = models(["duration_predictor", "text_encoder", "vector_estimator", "vocoder"].map((name) => [name, name + ".int8.onnx"]), "Supertonic");

export const supertonic = {
    /** Loads the installed pack's models; resolves when they can run. */
    open: (packs) => supertonicModels.open(packs),
    /** One run of one model. inputs: { kind, data, dims } in the model's own order. Resolves to its first output's { data, dims }. */
    run: (name, inputs) => supertonicModels.run(name, inputs),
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
    // onnxruntime-web is not in the offline list (14 MB few readers use): it is kept with the pack.
    const keepAlso = ORT_FILES.map((name) => new URL(ORT_DIR + name, document.baseURI).href);
    const setup = { fetch: globalThis.fetch.bind(globalThis), caches: globalThis.caches, mirror: useDefaultMirror ? VOICE_MIRROR : chosenMirror(), manifestUrl: new URL("voice-manifest.json", document.baseURI).href, origin: location.origin, keepAlso };
    const packs = createVoicePacks(setup);
    const supertonicPack = createVoicePacks({ ...setup, cacheName: SUPERTONIC_CACHE });
    globalThis.parrotVoices = {
        ...packs, kokoro: { ...kokoro, open: () => kokoro.open(packs) },
        supertonic: { ...supertonicPack, ...supertonic, open: () => supertonic.open(supertonicPack) },
    };
}
