// Test-only page side of the Parrot Connector protocol (docs/web-connector-protocol.txt), loaded by
// test-page.html. Parrot's own client is a later run's (connector.mjs). Chromium: chrome.runtime;
// elsewhere (Firefox) the content script relay through the app's relayRuntime (test-page.html
// puts it at globalThis.relayRuntime). globalThis.connector:
//   hello(), approved(origin), approve(origin)   one-shot questions; answer objects as sent
//   fetch(url, {method, headers, body, timeoutMs, signal}) -> Response; on failure an Error with
//   .code (the protocol's error code) and .origin (for not-approved)
//   probe(url, init)  the same, answered as plain data (for DevTools)
// An Error's message is "<code>: <text>".
(() => {
    const ID = "epmokadgabaicjcelbbmhohndpjfecgk";
    const fail = (code, message, origin) => Object.assign(new Error(code + ": " + message), { code, origin });
    const b64 = (bytes) => bytes.toBase64();
    const unb64 = (s) => Uint8Array.fromBase64(s);

    const rt = () => globalThis.chrome?.runtime?.connect ? chrome.runtime : globalThis.relayRuntime;
    const ask = (msg) => new Promise((done, reject) => {
        const runtime = rt();
        if (!runtime?.sendMessage) return reject(fail("not-installed", "Parrot Connector is not reachable from this page"));
        runtime.sendMessage(ID, msg, (answer) => {
            const lost = runtime.lastError;
            if (lost) return reject(fail(/port closed/i.test(lost.message) ? "worker-restarted" : "not-installed", lost.message));
            if (answer?.t === "error") return reject(fail(answer.code, answer.message, answer.origin));
            done(answer);
        });
    });

    async function cfetch(url, init = {}) {
        const runtime = rt();
        if (!runtime?.connect) throw fail("not-installed", "Parrot Connector is not reachable from this page");
        let body = init.body;
        if (typeof body === "string") body = new TextEncoder().encode(body);
        else if (body instanceof URLSearchParams) body = new TextEncoder().encode(body.toString());
        else if (body instanceof ArrayBuffer) body = new Uint8Array(body);
        const headers = [...new Headers(init.headers || {})];
        if (init.body instanceof URLSearchParams && !headers.some(([k]) => k === "content-type")) headers.push(["content-type", "application/x-www-form-urlencoded;charset=UTF-8"]);
        const port = runtime.connect(ID, { name: "fetch" });
        let finished = false, onHead, onBad, controller = null;
        const headPromise = new Promise((res, rej) => { onHead = res; onBad = rej; });
        let failure = null;
        const failAll = (e) => { finished = true; failure = e; onBad(e); try { controller?.error(e); } catch (_) {} };
        port.onMessage.addListener((m) => {
            if (m.t === "head") {
                const nullBody = [101, 103, 204, 205, 304].includes(m.status);
                const stream = nullBody ? null : new ReadableStream({
                    start(c) { controller = c; },
                    pull() { port.postMessage({ t: "more" }); return new Promise((r) => { pulled = r; }); },
                    cancel() { finished = true; port.disconnect(); },
                }, { highWaterMark: 0 });
                const res = new Response(stream, { status: m.status, statusText: m.statusText, headers: m.headers });
                Object.defineProperty(res, "url", { value: m.url }); Object.defineProperty(res, "redirected", { value: m.redirected });
                // A body read that fails surfaces in the page as a plain TypeError; the code is here.
                Object.defineProperty(res, "failure", { get: () => failure });
                onHead(res);
            } else if (m.t === "chunk") { controller.enqueue(unb64(m.b64)); pulled?.(); pulled = null; }
            else if (m.t === "end") { finished = true; try { controller?.close(); } catch (_) {} pulled?.(); }
            else if (m.t === "error") failAll(fail(m.code, m.message, m.origin));
        });
        let pulled = null;
        port.onDisconnect.addListener(() => { if (!finished) failAll(fail("worker-restarted", "Parrot Connector closed the connection")); });
        init.signal?.addEventListener("abort", () => { if (!finished) port.postMessage({ t: "cancel" }); });
        port.postMessage({ t: "req", url: String(url), method: init.method || "GET", headers, body: body ? b64(body) : undefined, timeoutMs: init.timeoutMs });
        return headPromise;
    }

    // For the checks: the whole answer as plain data, or the error's code, origin and message.
    async function probe(url, init = {}) {
        let r = null;
        try {
            r = await cfetch(url, init); const b = new Uint8Array(await r.arrayBuffer());
            return { status: r.status, url: r.url, redirected: r.redirected, bytes: b.length, text: new TextDecoder().decode(b.slice(0, 4000)), headers: [...r.headers] };
        } catch (e) { const f = r?.failure || e; return { code: f.code, origin: f.origin, message: f.message }; }
    }

    globalThis.connector = {
        id: ID,
        hello: () => ask({ t: "hello" }),
        approved: (origin) => ask({ t: "approved", origin }),
        approve: (origin) => ask({ t: "approve", origin }),
        fetch: cfetch,
        probe,
    };
})();
