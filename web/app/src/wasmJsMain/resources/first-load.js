// The first screen, before the app exists: what Parrot is doing while its files come in, and how
// far along it is. The words and the bar are in index.html (#first-load), so they show with the
// first paint; this script only changes them. Self-check: node --test web/tools/first-load-check.mjs
//
// Progress: the app's two big .wasm files (about 33 MB, nearly all of a first visit) are the app's
// own requests (parrot.js fetches them); fetch is wrapped here so their bytes are counted as they
// pass, and the browser reads them once. Sizes come from offline-files.json (written by
// web/app/build.gradle.kts). Where that list cannot be read (offline with a kept copy), the screen
// says "Starting…" with no numbers. Gone when the app has put its first screen into #root.

const WASM = /^[0-9a-f]{20}\.wasm$/;

function wasmFiles(list) {
    return Array.isArray(list?.files) ? list.files.filter((file) => WASM.test(file.path)) : [];
}

// parts: [{loaded, total}]. One file of unknown size (total 0) makes the whole total unknown (0).
function sumProgress(parts) {
    let loaded = 0, total = 0, known = parts.length > 0;
    for (const part of parts) {
        loaded += Math.min(part.loaded, part.total || part.loaded);
        total += part.total;
        if (!part.total) known = false;
    }
    return { loaded, total: known ? total : 0 };
}

// The hash-named wasm file a request is for (a string, URL or Request, relative to base), or null.
// Matched by name, so a request made before offline-files.json has been read is still counted.
function wasmNameOf(input, base) {
    try {
        const name = new URL(String(input?.url ?? input), base).pathname.split("/").pop();
        return WASM.test(name) ? name : null;
    } catch (error) { return null; }
}

const isAbort = (error) => error?.name === "AbortError";
// A module the browser could not compile or link: a bad download or no memory, so try again.
// A .mjs the app imports at start that did not load (Chrome, Firefox and Safari word it differently) is one too.
const failureOfRejection = (reason) => /^(CompileError|LinkError)$/.test(reason?.name)
    || (reason?.name === "TypeError" && /dynamically imported module|Importing a module script failed/.test(reason.message)) ? "failed" : null;
// Only the app's own script is fatal when it fails to load; the others never block the app.
const isAppScript = (address, base) => new URL(address, base).pathname.endsWith("/parrot.js");

// "stalled": no byte for downloadMs while downloading (firstByteMs before the first byte: parrot.js
// comes first). "slow": startMs after the last byte (or the start of "Starting…") with no first screen.
// While bytes are still arriving a start is never slow: the timer counts from the last byte.
function stalled(s) {
    if (s.phase === "downloading") return s.now - s.lastByteAt > (s.gotBytes ? s.downloadMs : s.firstByteMs) ? "stalled" : null;
    if (s.phase === "starting") return s.now - Math.max(s.startedAt ?? 0, s.lastByteAt) > s.startMs ? "slow" : null;
    return null;
}

// The step the numbers say: "Starting…" only once the last requested byte is in (open: requests still
// streaming; seen: requests made), or when nothing has come for 3 s though a listed file was never asked for.
function phaseOf(s) {
    if (!s.seen) return null;
    if (s.open > 0) return "downloading";
    if (!s.total || s.loaded >= s.total || s.idleMs > 3000) return "starting";
    return "downloading";
}

// The answer the app gets: the real one's status and headers over [body], with url, redirected and type
// (basic, cors) put back, since a script-made Response has none of them.
function countedResponse(answer, body) {
    const counted = new Response(body, { status: answer.status, statusText: answer.statusText, headers: answer.headers });
    Object.defineProperties(counted, { url: { value: answer.url }, redirected: { value: answer.redirected }, type: { value: answer.type } });
    return counted;
}

// Only an ok answer with a body, and a status that allows one, is wrapped; anything else passes through.
const canWrap = (answer) => answer.ok && !!answer.body && ![101, 204, 205, 304].includes(answer.status);

// What to write into the page: only what differs from last time, so the live region is not rewritten per chunk.
function nextWrites(before, said) {
    const out = {};
    if (!before || before.status !== said.status) out.status = said.status;
    if (!before || before.detail !== said.detail) out.detail = said.detail;
    return out;
}

const megabytes = (bytes) => String(Math.round(bytes / 1e6));

// What the screen says. status: read out when it changes; detail and percent: drawn, not read out.
function words(state) {
    switch (state.phase) {
        case "downloading": {
            const known = state.total > 0;
            return {
                status: "Downloading Parrot…",
                detail: known ? megabytes(state.loaded) + " of " + megabytes(state.total) + " MB" : "",
                percent: known ? Math.floor(state.loaded * 100 / state.total) : null,
                retry: false,
            };
        }
        case "slow": return { status: "Parrot is taking longer than usual to start.", detail: "", percent: null, retry: true };
        case "starting": return { status: "Starting…", detail: "", percent: null, retry: false };
        case "unsupported": return { status: "Parrot needs a newer browser. Open it in a recent Chrome, Edge, Safari or Firefox.", detail: "", percent: null, retry: false };
        default: return { status: "Parrot couldn't load. Check your connection, then try again.", detail: "", percent: null, retry: true };
    }
}

// The app's signals (Main.kt): its first drawn frame ends the loader; a start that failed shows the error.
// Compose's element in #root is no signal: it goes in before anything is drawn (QA-BUG-3967).
const onAppSignal = (type) => type === "parrot-first-frame" ? "remove" : type === "parrot-start-failed" ? "failed" : null;

// The step a visit that never drew last reached (stored under START_KEY), worth reporting on the next visit;
// null when it drew, was closed while still downloading, or the value is not one we wrote.
const START_KEY = "parrot-start-step";
const reportableStart = (step) => typeof step === "string" && step !== "download" && /^[a-z][a-z_]{0,40}$/.test(step) ? step : null;

if (typeof module !== "undefined") module.exports = { wasmFiles, sumProgress, megabytes, words, wasmNameOf, isAbort, failureOfRejection, isAppScript, stalled, nextWrites, phaseOf, canWrap, countedResponse, onAppSignal, reportableStart };
else (() => {
    const box = document.getElementById("first-load");
    if (!box) return;
    const $ = (name) => box.querySelector("[data-" + name + "]");
    let done = false, dead = false, said = null;
    const DOWNLOAD_MS = 30_000, FIRST_BYTE_MS = 90_000, START_MS = 60_000;   // generous: slow phones, slow links

    const show = (state) => {
        if (done || (dead && state.phase !== "failed" && state.phase !== "unsupported")) return;
        const next = words(state), writes = nextWrites(said, next);
        // "slow" looks like the error screen (message, Retry, no bar).
        const look = state.phase === "slow" ? "failed" : state.phase;
        if (box.dataset.phase !== look) box.dataset.phase = look;
        if ("status" in writes) $("status").textContent = writes.status;
        if ("detail" in writes) $("detail").textContent = writes.detail;
        said = next;
        const bar = $("bar");
        if (next.percent === null) bar.removeAttribute("aria-valuenow"); else bar.setAttribute("aria-valuenow", next.percent);
        bar.style.setProperty("--done", (next.percent ?? 0) + "%");
        $("retry").hidden = !next.retry;
    };
    $("retry").addEventListener("click", () => location.reload());

    // A visit that never drew left its last step behind; Main.kt reports it once analytics is up, and moves the step on.
    try {
        globalThis.parrotUndrawnStart = reportableStart(localStorage.getItem(START_KEY));
        localStorage.setItem(START_KEY, "download");
    } catch (error) { /* no storage: nothing to report */ }
    const signal = (event) => {
        const action = onAppSignal(event.type);
        if (action === "failed") return fail();
        if (action !== "remove") return;
        // Every drawn page clears the step, the app's after the other-tab page too.
        try { localStorage.removeItem(START_KEY); } catch (error) { /* no storage */ }
        if (done) return;
        done = true;
        // Two animation frames let the drawn frame reach the screen (0.5 s in a hidden tab, where there are none).
        requestAnimationFrame(() => requestAnimationFrame(() => box.remove()));
        setTimeout(() => box.remove(), 500);
    };
    addEventListener("parrot-first-frame", signal);
    addEventListener("parrot-start-failed", signal);

    // dead: a hard error (the app's script, a bad module); the numbers no longer overwrite it. A stall or a slow start is
    // not dead: bytes that come again put the numbers back.
    const fail = (phase = "failed", hard = true) => { if (hard) dead = true; show({ phase }); };
    addEventListener("error", (event) => { if (event.target?.tagName === "SCRIPT" && isAppScript(event.target.src, document.baseURI)) fail(); }, true);
    addEventListener("unhandledrejection", (event) => { const phase = failureOfRejection(event.reason); if (phase) fail(phase); });

    // WebAssembly GC: a module with one struct type is valid only where the app can run.
    const gc = new Uint8Array([0, 0x61, 0x73, 0x6d, 1, 0, 0, 0, 1, 3, 1, 0x5f, 0]);
    if (typeof WebAssembly !== "object" || !WebAssembly.validate(gc)) return fail("unsupported");

    const realFetch = globalThis.fetch.bind(globalThis);
    const parts = {};                      // by file name: {loaded, total}; total from offline-files.json, 0 until it is read
    let phase = "downloading", lastByteAt = Date.now(), startedAt = Date.now(), gotBytes = false, open = 0, seen = 0;
    const setPhase = (next) => { if (phase !== next) { phase = next; startedAt = Date.now(); } };
    const update = () => {
        const sum = sumProgress(Object.values(parts));
        const next = phaseOf({ ...sum, open, seen, idleMs: Date.now() - lastByteAt });
        if (!next) return;
        setPhase(next);
        show(next === "starting" ? { phase: next } : { phase: next, ...sum });
    };
    // The app's request for one of its wasm files: the same answer, its bytes counted on the way.
    globalThis.fetch = (input, init) => {
        const name = wasmNameOf(input, document.baseURI);
        const asked = realFetch(input, init);
        if (!name) return asked;
        parts[name] ??= { loaded: 0, total: 0 };
        seen++; open++;
        let over = false;
        const ended = () => { if (!over) { over = true; open--; update(); } };
        return asked.then((answer) => {
            if (!answer.ok) { open--; fail(); return answer; }
            if (!canWrap(answer)) { open--; return answer; }
            const reader = answer.body.getReader();
            const body = new ReadableStream({
                pull: (out) => reader.read().then(({ done, value }) => {
                    if (done) { ended(); return out.close(); }
                    parts[name].loaded += value.length;
                    lastByteAt = Date.now(); gotBytes = true;
                    update();
                    out.enqueue(value);
                }, (error) => { if (!isAbort(error)) fail(); ended(); out.error(error); }),
                cancel: (reason) => { ended(); return reader.cancel(reason); },
            });
            return countedResponse(answer, body);
        }, (error) => { open--; if (!isAbort(error)) fail(); throw error; });
    };

    setInterval(() => {
        if (done) return;
        const kind = stalled({ phase, now: Date.now(), lastByteAt, startedAt, gotBytes, downloadMs: DOWNLOAD_MS, firstByteMs: FIRST_BYTE_MS, startMs: START_MS });
        if (!kind) update();               // while stalled the error stays up; the next byte puts the numbers back
        else if (!dead) fail(kind === "slow" ? "slow" : "failed", false);
    }, 1000);

    (async () => {
        try {
            const answer = await realFetch("offline-files.json", { cache: "no-store" });
            if (answer.ok) for (const file of wasmFiles(await answer.json())) (parts[file.path] ??= { loaded: 0, total: 0 }).total = file.size;
        } catch (error) { /* no list: no numbers */ }
        if (!Object.keys(parts).length) { setPhase("starting"); show({ phase }); }
        update();
    })();
})();
