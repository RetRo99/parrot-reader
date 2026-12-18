// A minimal WebDriver BiDi client for Firefox (its --remote-debugging-port). Node 22+, nothing to
// install. One session per connection; Firefox allows one session at a time and keeps it when the
// connection drops without session.end (measured, Firefox 158; it cannot be joined again), so
// callers end it in a finally; a left-over session needs a Firefox restart.
//   const b = await bidi(9352, { acceptInsecureCerts: true });
//   await b.send("browsingContext.getTree", {}); b.on("log.entryAdded", f); b.close();
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function bidi(port, capabilities = {}) {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/session`);
    await new Promise((ok, bad) => { ws.onopen = ok; ws.onerror = () => bad(new Error("no BiDi on port " + port)); });
    let next = 1;
    const waiting = new Map(), listeners = new Map();
    ws.onmessage = (e) => {
        const m = JSON.parse(e.data);
        if (m.id && waiting.has(m.id)) {
            const { ok, bad } = waiting.get(m.id); waiting.delete(m.id);
            if (m.type === "error") bad(Object.assign(new Error(`${m.error}: ${m.message}`), { bidi: m })); else ok(m.result);
        } else if (m.type === "event") for (const f of listeners.get(m.method) || []) f(m.params);
    };
    ws.onclose = () => { for (const { bad } of waiting.values()) bad(new Error("BiDi connection closed")); waiting.clear(); };
    const send = (method, params = {}) => new Promise((ok, bad) => {
        const id = next++; waiting.set(id, { ok, bad }); ws.send(JSON.stringify({ id, method, params }));
    });
    await send("session.new", { capabilities: { alwaysMatch: capabilities } });
    const b = {
        send,
        on(method, f) { if (!listeners.has(method)) listeners.set(method, []); listeners.get(method).push(f); },
        subscribe: (events, contexts) => send("session.subscribe", { events, ...(contexts ? { contexts } : {}) }),
        async tops() { return (await send("browsingContext.getTree", { maxDepth: 0 })).contexts; },
        // Runs an expression (awaited) in a context; returns the value as plain JSON when it is JSON-like.
        async eval(context, expression, sandbox) {
            const r = await send("script.evaluate", { expression, target: { context, ...(sandbox ? { sandbox } : {}) }, awaitPromise: true, resultOwnership: "none", serializationOptions: { maxObjectDepth: 20 } });
            if (r.type === "exception") throw new Error("page threw: " + (r.exceptionDetails?.text || JSON.stringify(r.exceptionDetails)).slice(0, 500));
            return plain(r.result);
        },
        async open(url, wait = "complete") {
            const { context } = await send("browsingContext.create", { type: "tab" });
            await send("browsingContext.navigate", { context, url, wait });
            return context;
        },
        close: async () => { try { await send("session.end"); } catch (_) {} ws.close(); },
    };
    return b;
}

// A BiDi remote value as plain JSON.
export function plain(v) {
    if (!v) return v;
    switch (v.type) {
        case "undefined": return undefined;
        case "null": return null;
        case "string": case "boolean": return v.value;
        case "number": return typeof v.value === "number" ? v.value : Number(v.value);
        case "bigint": return BigInt(v.value);
        case "array": return (v.value || []).map(plain);
        case "object": return Object.fromEntries((v.value || []).map(([k, x]) => [typeof k === "string" ? k : plain(k), plain(x)]));
        default: return { type: v.type };
    }
}
