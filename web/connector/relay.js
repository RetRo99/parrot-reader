// Parrot Connector's content script (Firefox: there is no externally_connectable). Carries the
// protocol's JSON objects (docs/web-connector-protocol.txt) between the Parrot page's
// window.postMessage and the extension's background: one-shot questions with runtime.sendMessage,
// each fetch over its own runtime Port. Top frame only (manifest: all_frames false).
//   page  -> {parrotConnector: "page", id, op: "ask"|"connect"|"post"|"disconnect", msg}
//   relay -> {parrotConnector: "connector", id, op: "answer"|"post"|"disconnect", msg, error}
(() => {
    const api = globalThis.browser ?? chrome;
    const manifest = api.runtime.getManifest();
    // The exact pages are the include_globs (Firefox match patterns cannot name a port); checked
    // here on the exact origin, and again in the background.
    const pages = manifest.content_scripts.flatMap((c) => c.include_globs).map((m) => m.replace(/\/\*$/, ""));
    if (!pages.includes(location.origin)) return;
    const ports = new Map();
    const tell = (id, op, extra) => window.postMessage({ parrotConnector: "connector", id, op, ...extra }, location.origin);

    window.addEventListener("message", (event) => {
        // Only the page's own window: never a frame (book pages are frames) nor another window.
        if (event.source !== window || event.origin !== location.origin) return;
        const m = event.data;
        if (m?.parrotConnector !== "page" || typeof m.id !== "number") return;
        // Copied out of the page's object: only plain data goes on.
        let msg;
        try { msg = m.msg === undefined ? undefined : JSON.parse(JSON.stringify(m.msg)); } catch (_) { return; }
        if (m.op === "ask") {
            api.runtime.sendMessage(msg).then((answer) => tell(m.id, "answer", { msg: answer }), (e) => tell(m.id, "answer", { error: String(e?.message || e) }));
        } else if (m.op === "connect" && !ports.has(m.id)) {
            let port;
            try { port = api.runtime.connect({ name: "fetch" }); } catch (e) { return tell(m.id, "disconnect", { error: String(e?.message || e) }); }
            ports.set(m.id, port);
            port.onMessage.addListener((x) => tell(m.id, "post", { msg: x }));
            port.onDisconnect.addListener(() => { ports.delete(m.id); tell(m.id, "disconnect", {}); });
        } else if (m.op === "post") {
            try { ports.get(m.id)?.postMessage(msg); } catch (_) {}
        } else if (m.op === "disconnect") {
            const port = ports.get(m.id); ports.delete(m.id);
            try { port?.disconnect(); } catch (_) {}
        }
    });
})();
