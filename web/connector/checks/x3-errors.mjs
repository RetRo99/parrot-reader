// X3: each failure reaches the page as its stable code (docs/web-connector-protocol.txt).
// The "server down" case is X3down (it stops Storyteller, so it runs near the end).
export default async ({ openTest, log, serveLog, cdp, sleep }) => {
    const page = await openTest();
    const probe = (url, init = {}) => page.eval(`connector.probe(${JSON.stringify(url)}, ${JSON.stringify(init)})`);
    const got = {}, tag = Date.now(); // the test server's log outlives one run
    const r1 = await probe(`http://127.0.0.1:8799/x3-unapproved-${tag}`);
    got["not-approved"] = r1.code === "not-approved" && r1.origin === "http://127.0.0.1:8799" && !serveLog().includes(`/x3-unapproved-${tag}`);
    log("unapproved", r1, "8799 received it:", serveLog().includes(`/x3-unapproved-${tag}`));
    const t0 = Date.now(), r2 = await probe("http://localhost:8797/late?seconds=8", { timeoutMs: 2000 });
    got.timeout = r2.code === "timeout";
    log("timeout (answer after 8 s, limit 2 s)", r2, `after ${Date.now() - t0} ms`);
    // Cancel: the page aborts a slow download after 3 s.
    const r3 = await page.eval(`(async () => { const c = new AbortController(); setTimeout(() => c.abort(), 3000);
        let r = null; try { r = await connector.fetch("http://localhost:8797/slow?seconds=60&kb=16&x3-cancel-${tag}", { signal: c.signal }); await r.arrayBuffer(); return { status: r.status }; }
        catch (e) { const f = r?.failure || e; return { code: f.code, message: f.message }; } })()`);
    await sleep(500);
    const cancelLine = serveLog().split("\n").find((l) => l.includes(`x3-cancel-${tag}`));
    const cancelId = cancelLine?.split(" ")[2];
    const closed = serveLog().split("\n").find((l) => cancelId && l.includes(`8797 ${cancelId} connection closed`));
    got.cancelled = r3.code === "cancelled" && /finished=false/.test(closed || "");
    log("cancel", r3, "server:", closed);
    // Worker restarted: stop the extension's service worker mid-download.
    const pending = page.eval(`connector.probe("http://localhost:8797/slow?seconds=60&kb=16&x3-restart-${tag}")`);
    await sleep(3000);
    const sw = (await cdp.targets()).find((t) => t.type === "service_worker" && t.url.includes("chrome-extension://"));
    const opts = await cdp.open("chrome-extension://epmokadgabaicjcelbbmhohndpjfecgk/options.html", 800);
    await opts.send("ServiceWorker.enable");
    const stop = await opts.send("ServiceWorker.stopAllWorkers");
    log("ServiceWorker.stopAllWorkers:", stop.error ? stop.error.message : "ok", "worker target before:", sw?.url);
    const r4 = await pending;
    await opts.close();
    got["worker-restarted"] = r4.code === "worker-restarted";
    log("worker restarted", r4);
    // Body too large: 16 MiB + 1 byte refused, nothing sent; 15 MiB arrives intact.
    const big = await page.eval(`(async () => {
        const make = (n) => { const b = new Uint8Array(n); for (let i = 0; i < n; i++) b[i] = (i * 7) & 255; return b; };
        const hex = async (b) => [...new Uint8Array(await crypto.subtle.digest("SHA-256", b))].map((x) => x.toString(16).padStart(2, "0")).join("");
        let over; try { await connector.fetch("http://localhost:8797/echo?x3-over-${tag}", { method: "POST", body: make(16 * 1048576 + 1) }); over = "sent"; } catch (e) { over = { code: e.code, message: e.message }; }
        const ok = make(15 * 1048576), r = await connector.fetch("http://localhost:8797/echo?x3-under-${tag}", { method: "POST", body: ok });
        const e = await r.json();
        return { over, under: { length: e.length, same: e.sha256 === await hex(ok) } };
    })()`);
    got["body-too-large"] = big.over?.code === "body-too-large" && !serveLog().includes(`x3-over-${tag}`) && big.under.same && big.under.length === 15 * 1048576;
    log("body limit", big, "16 MiB+1 reached the server:", serveLog().includes(`x3-over-${tag}`));
    // Bad requests: a method outside the list, a body on GET, a malformed header, not a URL.
    const bad = [await probe("http://localhost:8797/echo", { method: "TRACE" }), await probe("http://localhost:8797/echo", { body: "x" }),
        await page.eval(`new Promise((done) => { const p = chrome.runtime.connect(connector.id); p.onMessage.addListener((m) => done(m)); setTimeout(() => done({ code: "no answer in 5 s" }), 5000);
            p.postMessage({ t: "req", url: "http://localhost:8797/echo", headers: [["bad header", "x"]] }); })`),
        await probe("not a url")];
    got["bad-request"] = bad.every((r) => r.code === "bad-request");
    log("bad requests", bad);
    await page.close();
    const missing = Object.keys(got).filter((k) => !got[k]);
    return { pass: missing.length === 0, summary: (missing.length ? "NOT as expected: " + missing.join(", ") + "; " : "") +
        `seen: not-approved=${r1.code}, timeout=${r2.code}, cancelled=${r3.code}, worker-restarted=${r4.code}, body-too-large=${big.over?.code}, bad-request=${bad.map((r) => r.code).join("/")}; 15 MiB body intact: ${big.under.same}` };
};
