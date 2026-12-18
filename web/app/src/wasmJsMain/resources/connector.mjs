// The page side of Parrot Connector (docs/web-connector-protocol.txt, version 1) and the routing
// of every request Ktor's browser engine sends (Platform.wasmJs.kt in lib/network calls
// globalThis.parrotConnector.fetch). Plan: docs/web-connector-app-plan.txt.
//   - Parrot Cloud and the page's own files: always the browser's fetch.
//   - An origin the extension has approved: through the extension.
//   - Any other: the browser's fetch; when that gets no answer and the extension is there, the
//     user is asked once per origin per page session (not for covers; not for the app's guessed https
//     try of a scheme-less address, GUESS_HEADER, when nothing answers there at all), and if they allow it the
//     same request goes again through the extension.
// Checked by web/tools/connector-routing-check.mjs.

// Parrot Connector in each store. Paste each ID and listing address here once the store shows them:
// Chrome and Edge give the same package different IDs, when its draft is uploaded. The
// "Get Parrot Connector" link (server-notice.mjs) uses the listing of the browser it is shown in.
// web/tools/release-check.mjs fails while a placeholder is left.
export const STORES = {
    chrome: { id: "gjiehfkleenppbjmafjdbjjjlbjjjphm", url: "https://chromewebstore.google.com/detail/gjiehfkleenppbjmafjdbjjjlbjjjphm" },
    edge: { id: "bpikalfcncapnipgbfbehpgikjmnobjb", url: "https://microsoftedge.microsoft.com/addons/detail/bpikalfcncapnipgbfbehpgikjmnobjb" }, // Store ID 0RDCKCS50F2K
    firefox: { url: "https://addons.mozilla.org/firefox/addon/parrot-connector/" }, // no ID: Firefox goes through relay.js
};
// The address the store builds accept (web/connector/build.mjs PARROT_WEB_ORIGIN); any other page,
// localhost included, talks to the development build.
export const RELEASE_ORIGIN = "https://parrotapp.dev";
export const DEV_EXTENSION_ID = "epmokadgabaicjcelbbmhohndpjfecgk";

/** This browser's store: "edge" on Microsoft Edge, "firefox" on Firefox, "chrome" anywhere else. */
export function storeFor(nav = globalThis.navigator) {
    const ua = nav?.userAgent || "";
    if (nav?.userAgentData?.brands?.some((b) => b.brand === "Microsoft Edge") || /\bEdg\//.test(ua)) return "edge";
    return /\bFirefox\//.test(ua) ? "firefox" : "chrome";
}

/** The extension the page at pageOrigin talks to in this store's browser. */
export const extensionIdFor = (pageOrigin, store) => (pageOrigin === RELEASE_ORIGIN && STORES[store].id) || DEV_EXTENSION_ID;
const HELLO_MS = 1500;
// The app's mark on its guessed https try of an address typed without a scheme (kosync R8); never sent on.
export const GUESS_HEADER = "x-parrot-guessed-scheme";
const PROBE_MS = 3000;
const NULL_BODY = new Set([101, 103, 204, 205, 304]);

const fromB64 = (s) => Uint8Array.fromBase64 ? Uint8Array.fromBase64(s) : Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
function toB64(bytes) {
    if (bytes.toBase64) return bytes.toBase64();
    let s = "";
    for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
    return btoa(s);
}

// The failure Ktor and the notice know as "no answer" (server-notice.mjs isNoAnswer).
const noAnswer = (code, message) => Object.assign(new TypeError(`Failed to fetch (Parrot Connector ${code}: ${message})`), { code });

export function createConnector({ runtime, directFetch, pageOrigin, cloudOrigin, isChromium = false, isFirefox = false, isEdge = false, extensionId = DEV_EXTENSION_ID, helloMs = HELLO_MS, probeMs = PROBE_MS }) {
    let installed = false;
    const approved = new Map();   // origin -> Promise<boolean>, asked once per page session
    const asked = new Map();      // origin -> Promise<"granted"|"denied">, at most once per page session
    const denied = new Set();
    const yes = new Set();        // origins known approved now (noticeKind cannot wait for a promise)

    // One-shot question; null when there is no answer.
    const ask = (message) => new Promise((done) => {
        if (!runtime?.sendMessage) return done(null);
        try {
            runtime.sendMessage(extensionId, message, (answer) => { void runtime.lastError; done(answer ?? null); });
        } catch (_) { done(null); }
    });

    const hello = ask({ t: "hello" }).then((a) => { installed = a?.t === "hello" && a.protocol === 1; });
    const ready = Promise.race([hello, new Promise((r) => setTimeout(r, helloMs))]);

    // Readwise (feature/saved readwise) is not the user's server either: its token never goes through the extension.
    const isDirect = (url) => url.hostname.endsWith(".supabase.co") || url.hostname === "readwise.io";
    const isCloud = (url, request) => url.origin === cloudOrigin || isDirect(url) || request.headers.has("apikey");
    const isOwn = (url) => url.origin === pageOrigin;
    const isCover = (request) => (request.headers.get("accept") || "").toLowerCase().startsWith("image/");

    function isApproved(origin) {
        if (!approved.has(origin)) approved.set(origin, ask({ t: "approved", origin }).then((a) => {
            if (a?.approved === true) yes.add(origin);
            return a?.approved === true;
        }));
        return approved.get(origin);
    }

    const open = new Map();       // origin -> { withdrawn }, the question whose window may still be open
    const waiting = new Map();    // origin -> requests waiting for that question now

    function approve(origin) {
        if (!asked.has(origin)) {
            const question = { withdrawn: false };
            open.set(origin, question);
            asked.set(origin, (async () => {
                let a = await ask({ t: "approve", origin });
                // The worker was stopped while the user decided ("message port closed"): ask what was decided.
                if (a === null) a = (await ask({ t: "approved", origin }))?.approved ? { result: "granted" } : null;
                if (open.get(origin) === question) open.delete(origin);
                const result = a?.result === "granted" ? "granted" : "denied";
                if (result === "granted") { approved.set(origin, Promise.resolve(true)); yes.add(origin); } else if (!question.withdrawn) denied.add(origin);
                return result;
            })());
        }
        return asked.get(origin);
    }

    // approve() for one request: when the request gives up (its signal aborts) and no other request waits for the
    // same question, the question is taken back so its window closes (QA-BUG-0317), and the next request asks anew.
    async function approveFor(origin, signal) {
        const question = approve(origin);
        waiting.set(origin, (waiting.get(origin) ?? 0) + 1);
        let onAbort;
        try {
            return await Promise.race([question, new Promise((_, reject) => {
                if (signal.aborted) return reject(signal.reason);
                onAbort = () => reject(signal.reason);
                signal.addEventListener("abort", onAbort, { once: true });
            })]);
        } finally {
            signal.removeEventListener("abort", onAbort);
            const left = waiting.get(origin) - 1;
            left > 0 ? waiting.set(origin, left) : waiting.delete(origin);
            const pending = open.get(origin);
            if (signal.aborted && left === 0 && pending) {
                pending.withdrawn = true;
                open.delete(origin);
                asked.delete(origin);
                ask({ t: "withdraw", origin });
            }
        }
    }

    // One request through the extension, one Port; the answer's body is pulled piece by piece.
    async function viaExtension(request) {
        const body = request.method === "GET" || request.method === "HEAD" ? null : new Uint8Array(await request.arrayBuffer());
        const signal = request.signal;
        if (signal?.aborted) throw signal.reason;
        const port = runtime.connect(extensionId, { name: "fetch" });
        const origin = new URL(request.url).origin;
        return new Promise((resolve, reject) => {
            let controller = null, pulled = null, finished = false;
            const fail = (error) => {
                if (finished) return;
                finished = true;
                try { port.disconnect(); } catch (_) {}
                if (controller) { try { controller.error(error); } catch (_) {} pulled?.(); } else reject(error);
            };
            signal?.addEventListener("abort", () => { if (!finished) { try { port.postMessage({ t: "cancel" }); } catch (_) {} fail(signal.reason); } }, { once: true });
            port.onDisconnect.addListener(() => { void runtime.lastError; fail(noAnswer("worker-restarted", "the extension closed the connection")); });
            port.onMessage.addListener((m) => {
                if (m.t === "error") {
                    if (m.code === "not-approved" && m.origin === origin) { approved.set(origin, Promise.resolve(false)); yes.delete(origin); }
                    return fail(m.code === "cancelled" && signal?.aborted ? signal.reason : noAnswer(m.code, m.message));
                }
                if (m.t === "head") {
                    const empty = NULL_BODY.has(m.status) || request.method === "HEAD";
                    const stream = empty ? null : new ReadableStream({
                        start(c) { controller = c; },
                        pull() { return new Promise((next) => { pulled = next; port.postMessage({ t: "more" }); }); },
                        cancel() { finished = true; try { port.disconnect(); } catch (_) {} },
                    }, { highWaterMark: 0 });
                    if (empty) { finished = true; try { port.disconnect(); } catch (_) {} }
                    return resolve(new Response(stream, { status: m.status, statusText: m.statusText, headers: m.headers }));
                }
                if (m.t === "chunk") { controller.enqueue(fromB64(m.b64)); pulled?.(); pulled = null; }
                if (m.t === "end") { finished = true; try { controller?.close(); } catch (_) {} pulled?.(); pulled = null; try { port.disconnect(); } catch (_) {} }
            });
            port.postMessage({ t: "req", url: request.url, method: request.method, headers: [...request.headers], body: body && body.length ? toB64(body) : null });
        });
    }

    // Whether anything answers at a guessed address, once per origin per page session. A no-cors request reaches a server
    // whatever its CORS headers and fails only when nothing answers (https guessed for a server that speaks only http).
    // Only marked guesses are probed: a home server from an https page may be unprobeable (mixed content, local network
    // access) where the extension would still reach it, so an unmarked request is always asked about.
    const probed = new Map(); // origin -> Promise<boolean>
    function answers(origin) {
        if (!probed.has(origin)) probed.set(origin, directFetch(new Request(origin + "/", { mode: "no-cors", credentials: "omit", signal: AbortSignal.timeout(probeMs) }))
            .then(() => true, () => false));
        return probed.get(origin);
    }

    async function connectorFetch(input, init) {
        const request = new Request(input instanceof Request ? input : new URL(String(input), pageOrigin + "/"), init);
        const guessed = request.headers.has(GUESS_HEADER);
        request.headers.delete(GUESS_HEADER);
        const url = new URL(request.url);
        if (isOwn(url) || isCloud(url, request)) return directFetch(request);
        await ready;
        if (!installed) return directFetch(request);
        const origin = url.origin;
        if (await isApproved(origin)) return viaExtension(request);
        try {
            return await directFetch(request.clone());
        } catch (failure) {
            // Only "no answer" (a TypeError) asks; an abort or anything else is the caller's.
            // approve() asks once per origin; later failures (also while its window is open) share that answer.
            if (!(failure instanceof TypeError) || isCover(request)) throw failure;
            if (guessed && !(await answers(origin))) throw failure;
            if ((await approveFor(origin, request.signal)) !== "granted") throw failure;
            return viaExtension(request);
        }
    }

    // Which notice text fits a failed request to this address (server-notice.mjs):
    // "get-connector" (Chromium, extension missing), "get-connector-edge" (Edge, extension missing),
    // "get-connector-firefox" (Firefox, extension missing), "denied", "approved", or null (the old text).
    function noticeKind(address) {
        let url;
        try { url = new URL(address); } catch (_) { return null; }
        if (isOwn(url) || url.origin === cloudOrigin || isDirect(url)) return null;
        if (!installed) return isEdge ? "get-connector-edge" : isChromium ? "get-connector" : isFirefox ? "get-connector-firefox" : null;
        if (denied.has(url.origin)) return "denied";
        return yes.has(url.origin) ? "approved" : null;
    }

    return {
        fetch: connectorFetch,
        ready,
        noticeKind,
        state: () => ({ installed, approved: [...yes], denied: [...denied], asked: [...asked.keys()] }),
    };
}

/**
 * Firefox (and any browser without externally_connectable): a chrome.runtime look-alike carried by
 * Parrot Connector's content script (web/connector/relay.js) over this window's postMessage, so
 * createConnector speaks to it unchanged. Nothing answers when the extension is not there.
 */
export function relayRuntime(win = globalThis) {
    let next = 1;
    const waiting = new Map(); // id -> the one-shot's answer callback
    const ports = new Map();   // id -> { message: [], disconnect: [] }
    const runtime = { lastError: undefined };
    const post = (id, op, msg) => win.postMessage({ parrotConnector: "page", id, op, msg }, win.location.origin);
    win.addEventListener("message", (event) => {
        // Only the relay in this same window (never a frame); our own "page" messages come back here too.
        if (event.source !== win || event.origin !== win.location.origin) return;
        const m = event.data;
        if (m?.parrotConnector !== "connector") return;
        if (m.op === "answer" && waiting.has(m.id)) {
            const answer = waiting.get(m.id);
            waiting.delete(m.id);
            runtime.lastError = m.error ? { message: m.error } : undefined;
            try { answer(m.error ? undefined : m.msg); } finally { runtime.lastError = undefined; }
            return;
        }
        const port = ports.get(m.id);
        if (!port) return;
        if (m.op === "post") for (const f of port.message) f(m.msg);
        else if (m.op === "disconnect") { ports.delete(m.id); for (const f of port.disconnect) f(); }
    });
    runtime.sendMessage = (_extensionId, msg, answer) => {
        const id = next++;
        waiting.set(id, answer || (() => {}));
        post(id, "ask", msg);
    };
    runtime.connect = () => {
        const id = next++, port = { message: [], disconnect: [] };
        ports.set(id, port);
        post(id, "connect");
        return {
            onMessage: { addListener: (f) => port.message.push(f) },
            onDisconnect: { addListener: (f) => port.disconnect.push(f) },
            postMessage: (msg) => { if (ports.has(id)) post(id, "post", msg); },
            disconnect: () => { if (ports.delete(id)) post(id, "disconnect"); },
        };
    };
    return runtime;
}

/** Puts the page's connector at globalThis.parrotConnector (once; Main.kt via installServerNotice). */
export function installConnector() {
    if (globalThis.parrotConnector) return globalThis.parrotConnector;
    let cloudOrigin = null;
    try { cloudOrigin = new URL(globalThis.parrotCloud.url).origin; } catch (_) {}
    const isChromium = !!globalThis.navigator?.userAgentData?.brands?.some((b) => b.brand === "Chromium");
    const store = storeFor();
    const isFirefox = store === "firefox";
    // Chromium: externally_connectable, or nothing (unchanged). Elsewhere: the content script's relay.
    const runtime = globalThis.chrome?.runtime?.connect ? globalThis.chrome.runtime : isChromium ? null : relayRuntime(globalThis);
    const directFetch = globalThis.fetch.bind(globalThis);
    const connector = createConnector({ runtime, directFetch, pageOrigin: location.origin, cloudOrigin, isChromium, isFirefox,
        isEdge: store === "edge", extensionId: extensionIdFor(location.origin, store) });
    // This browser's listing, for the app's own "Get Parrot Connector" links; null where no store has it.
    connector.storeUrl = isChromium || isFirefox ? STORES[store].url : null;
    return (globalThis.parrotConnector = connector);
}
