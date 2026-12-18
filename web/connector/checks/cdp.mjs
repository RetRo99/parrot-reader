// A small DevTools-protocol client for the checks (Node 22+ WebSocket).
import { writeFileSync } from "node:fs";

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function connect(port) {
    const version = await (await fetch(`http://127.0.0.1:${port}/json/version`)).json();
    const ws = new WebSocket(version.webSocketDebuggerUrl);
    await new Promise((r, j) => { ws.addEventListener("open", r, { once: true }); ws.addEventListener("error", j, { once: true }); });
    let id = 0; const waiting = new Map(); const listeners = new Set();
    ws.addEventListener("message", (m) => {
        const msg = JSON.parse(m.data);
        if (msg.id && waiting.has(msg.id)) { waiting.get(msg.id)(msg); waiting.delete(msg.id); } else if (msg.method) for (const l of listeners) l(msg);
    });
    const send = (method, params = {}, sessionId) => new Promise((r) => { const i = ++id; waiting.set(i, r); ws.send(JSON.stringify({ id: i, method, params, sessionId })); });
    const cdp = {
        send, on: (l) => { listeners.add(l); return () => listeners.delete(l); }, close: () => ws.close(),
        targets: async () => (await send("Target.getTargets")).result.targetInfos,
        // Attaches to a target; returns helpers bound to its session.
        async attach(targetId) {
            const sessionId = (await send("Target.attachToTarget", { targetId, flatten: true })).result.sessionId;
            return {
                targetId, sessionId,
                send: (m, p) => send(m, p, sessionId),
                // Evaluates an expression (awaits promises); throws with the page's error text.
                async eval(expression, userGesture = false) {
                    const r = await send("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true, userGesture }, sessionId);
                    if (r.error) throw new Error(r.error.message);
                    if (r.result.exceptionDetails) throw new Error(r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text);
                    return r.result.result.value;
                },
                async shot(file, width = 520, height = 420) {
                    await send("Emulation.setDeviceMetricsOverride", { width, height, deviceScaleFactor: 1, mobile: false }, sessionId);
                    await sleep(300);
                    const r = await send("Page.captureScreenshot", { format: "png" }, sessionId);
                    writeFileSync(file, Buffer.from(r.result.data, "base64"));
                },
                async click(selector) {
                    const box = await this.eval(`JSON.stringify(document.querySelector(${JSON.stringify(selector)}).getBoundingClientRect())`);
                    const b = JSON.parse(box), x = b.x + b.width / 2, y = b.y + b.height / 2;
                    for (const type of ["mousePressed", "mouseReleased"]) await send("Input.dispatchMouseEvent", { type, x, y, button: "left", clickCount: 1 }, sessionId);
                },
                close: () => send("Target.closeTarget", { targetId }),
            };
        },
        // Opens a tab at url, waits for it to load, returns its session helpers.
        async open(url, wait = 1200) {
            const { result: { targetId } } = await send("Target.createTarget", { url });
            const page = await cdp.attach(targetId);
            await sleep(wait);
            return page;
        },
    };
    return cdp;
}
