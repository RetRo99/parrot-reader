// Which backend Supertonic runs on, and the checks that keep a bad one out of the listener's ears (docs/web-voices-plan.md,
// run web-webgpu-r1/r2). Pure functions, so they are tested without a GPU: web/tools/voice-backend-check.mjs.
// Used by voice-pack.mjs (the page) and voice-worker.mjs (the self-check's input and measurement).

/** What the page's browser offers, read once per page. `env` is the global scope (a test passes its own). */
export async function probeEnvironment(env = globalThis, limitMs = 3000) {
    let adapter = null, timer;
    // A stalled GPU process never answers: after the limit the browser counts as having no adapter, so the voice still opens (on wasm).
    const late = new Promise((ok) => { timer = setTimeout(ok, limitMs, null); });
    try { adapter = await Promise.race([env.navigator?.gpu?.requestAdapter?.(), late]) ?? null; } catch (_) { /* no adapter */ } finally { clearTimeout(timer); }
    const nav = env.navigator ?? {}, ua = nav.userAgent || "";
    return {
        adapter: adapter !== null,
        fallbackAdapter: !!(adapter?.isFallbackAdapter || adapter?.info?.isFallbackAdapter),
        // The JSPI build of onnxruntime-web needs both.
        jspi: typeof env.WebAssembly?.Suspending === "function" && typeof env.WebAssembly?.promising === "function",
        // Phones and tablets are not measured: Android, iPhone, iPad, "Mobile" in the agent, or an iPad that says it is a Mac.
        mobile: nav.userAgentData?.mobile === true || /Android|iPhone|iPad|iPod|Mobile/i.test(ua) || (nav.platform === "MacIntel" && nav.maxTouchPoints > 1),
    };
}

/**
 * { backend: "wasm" | "webgpu", runtime: "jspi" | "asyncify" (WebGPU only), why }. `forced` and `forcedRuntime` are the test switch;
 * only Supertonic ever leaves wasm. A real adapter and no JSPI (desktop Safari) runs the asyncify build of onnxruntime.
 */
export function chooseBackend({ supertonic, forced, forcedRuntime, adapter, fallbackAdapter, jspi, mobile }) {
    if (!supertonic) return { backend: "wasm", why: "only Supertonic uses the GPU" };
    if (forced === "wasm") return { backend: "wasm", why: "forced to wasm" };
    if (forced === "webgpu") return { backend: "webgpu", runtime: forcedRuntime ?? (jspi ? "jspi" : "asyncify"), why: "forced to WebGPU" };
    if (!adapter) return { backend: "wasm", why: "no WebGPU adapter" };
    if (fallbackAdapter) return { backend: "wasm", why: "the adapter is a software (fallback) one" };
    if (mobile) return { backend: "wasm", why: "a phone or tablet browser (not measured)" };
    if (!jspi) return { backend: "webgpu", runtime: forcedRuntime ?? "asyncify", why: "a real GPU adapter, no JSPI (asyncify runtime), a desktop browser" };
    return { backend: "webgpu", runtime: forcedRuntime ?? "jspi", why: "a real GPU adapter, JSPI, a desktop browser" };
}

/** null when the samples can be played; else why not. An empty piece is an empty text, not a broken device. */
export function audioProblem(samples) {
    if (!samples.length) return null;
    let peak = 0;
    for (const x of samples) {
        if (!Number.isFinite(x)) return "the audio is not finite";
        peak = Math.max(peak, Math.abs(x));
    }
    return peak < 1e-4 ? "the audio is silent" : null;
}

// The test switch, read like voiceMirror (voice-pack.mjs): ?voiceBackend=wasm|webgpu forces a backend,
// ?voiceFail=webgpu makes a WebGPU run throw (check W3), ?voiceFail=selfcheck makes the open-time self-check fail. Loopback pages only, never a release; kept in
// localStorage for later loads, an empty value clears. `keep`: what to store (null: remove).
export function switchesFrom({ search, stored, host, release }) {
    const none = { forced: null, fail: null, runtime: null, keep: {} };
    if (release || !["localhost", "127.0.0.1"].includes(host)) return none;
    const params = new URLSearchParams(search), keep = {};
    const read = (key, allowed) => {
        const asked = params.get(key);
        if (asked !== null) keep[key] = allowed.includes(asked) ? asked : null;
        const value = asked !== null ? asked : stored[key];
        return allowed.includes(value) ? value : null;
    };
    const forced = read("voiceBackend", ["wasm", "webgpu"]);
    const fail = read("voiceFail", ["webgpu", "selfcheck"]);
    const runtime = read("voiceRuntime", ["jspi", "asyncify"]);
    return { forced, fail, runtime, keep };
}

// ---- The self-check when a voice opens on WebGPU ----
// Every number measured so far came from one Apple GPU. On a card whose int8 operators misbehave the audio could be
// finite and not silent, which the fallback would miss. So before its first sentence a WebGPU voice runs one small
// fixed input through the estimator (one step) and the vocoder, and compares coarse numbers with what wasm gave.

const FRAMES = 8, TEXT = 6;
function generator(seed) {
    let state = seed;
    const uniform = () => { state = (state + 0x6D2B79F5) | 0; let t = Math.imul(state ^ (state >>> 15), 1 | state); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
    return (scale) => Math.sqrt(-2 * Math.log(Math.max(uniform(), 1e-4))) * Math.cos(2 * Math.PI * uniform()) * scale;
}

/** The estimator's seven inputs (names in SupertonicOnnx's order) as { kind, data, dims }. Same every time. */
export function selfCheckInputs() {
    const normal = generator(20261205);
    const filled = (n, value) => Float32Array.from({ length: n }, value);
    const f32 = (data, dims) => ({ kind: "float32", data, dims });
    return {
        estimator: [
            f32(filled(144 * FRAMES, () => normal(1)), [1, 144, FRAMES]),
            f32(filled(256 * TEXT, () => normal(0.5)), [1, 256, TEXT]),
            f32(filled(50 * 256, () => normal(0.3)), [1, 50, 256]),
            f32(filled(FRAMES, () => 1), [1, 1, FRAMES]),
            f32(filled(TEXT, () => 1), [1, 1, TEXT]),
            f32(Float32Array.of(0), [1]),
            f32(Float32Array.of(5), [1]),
        ],
        frames: FRAMES,
    };
}

/** Coarse numbers of a clip: length, level (dB) and six octave bands (mean square of Haar details, dB, high to low). */
export function measureAudio(samples) {
    let energy = 0;
    for (const x of samples) energy += x * x;
    const db = (power) => 10 * Math.log10(power + 1e-12);
    const bands = [];
    let level = Float64Array.from(samples);
    for (let band = 0; band < 6; band++) {
        const half = level.length >> 1, next = new Float64Array(half);
        let detail = 0;
        for (let i = 0; i < half; i++) {
            const a = level[2 * i], b = level[2 * i + 1];
            next[i] = (a + b) / Math.SQRT2;
            detail += ((a - b) ** 2) / 2;
        }
        bands.push(db(detail / Math.max(half, 1)));
        level = next;
    }
    return { length: samples.length, rmsDb: db(energy / Math.max(samples.length, 1)), bands };
}

/**
 * What wasm gave for selfCheckInputs() with the pack's int8 models (web/tools/webgpu-gate/selfcheck.mjs, headless Brave 157,
 * identical in 5 runs). WebGPU on an Apple GPU differed by at most 0.14 dB in the band numbers and 0.05 dB in level; the
 * tolerance is 3 dB for level and 4 dB per band, over 20 times that, and far under what a broken operator does (tens of dB).
 */
export const SELF_CHECK = {
    length: 24576,
    rmsDb: -18.86,
    bands: [-26.30, -19.90, -15.87, -14.41, -12.10, -11.13],
    tolerance: { rmsDb: 3, bandDb: 4 },
    // The longest the self-check may take, ms; a first one over it is run once more, warm (voice-pack.mjs). First runs measured (shader compile included): Brave 438, Safari 229, Brave asyncify 178,
    // about 60 to 110 warm; Firefox's WebGPU as it was 7500 (docs/manual-qa-evidence/2026-12-05/web-webgpu-ff). 3000 is 7 times the slowest
    // good one and under half of the bad one: a card or browser that needs longer is slower per sentence than wasm anyway.
    maxMs: 3000,
};

/** null when the first self-check took no longer than `limit` ms; else a sentence for the log (the voice then runs on wasm). */
export const selfCheckSlow = (ms, limit = SELF_CHECK.maxMs) => ms > limit ? `self-check: took ${Math.round(ms)} ms, limit ${limit}` : null;

/** null when `measured` is close enough to `expected`; else a sentence for the log. */
export function selfCheckProblem(measured, expected = SELF_CHECK, tolerance = expected.tolerance) {
    if (![measured.rmsDb, ...measured.bands].every(Number.isFinite)) return "self-check: the audio is not finite";
    if (measured.length !== expected.length) return `self-check: length ${measured.length}, expected ${expected.length}`;
    if (Math.abs(measured.rmsDb - expected.rmsDb) > tolerance.rmsDb) return `self-check: level ${measured.rmsDb.toFixed(1)} dB, expected ${expected.rmsDb.toFixed(1)}`;
    for (const [i, value] of measured.bands.entries()) {
        if (Math.abs(value - expected.bands[i]) > tolerance.bandDb) return `self-check: band ${i} ${value.toFixed(1)} dB, expected ${expected.bands[i].toFixed(1)}`;
    }
    return null;
}
