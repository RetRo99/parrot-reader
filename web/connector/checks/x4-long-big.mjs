// X4: the 400 s slow download finishes (the worker is kept alive), and 150 MB arrives with the
// right byte count and the same SHA-256 as the test server computed while sending.
export default async ({ openTest, log, serveLog, sleep }) => {
    const slowPage = await openTest();
    await slowPage.eval(`window.slow = (async () => { const t0 = performance.now(); let r = null; try { r = await connector.fetch("http://localhost:8797/slow?seconds=400&kb=16&x4-slow");
        const reader = r.body.getReader(); let bytes = 0; for (;;) { const { value, done } = await reader.read(); if (done) break; bytes += value.length; }
        return { bytes, seconds: ((performance.now() - t0) / 1000).toFixed(1) }; } catch (e) { const f = r?.failure || e; return { code: f.code, message: f.message, seconds: ((performance.now() - t0) / 1000).toFixed(1) }; } })(); "started"`);
    const page = await openTest();
    const big = await page.eval(`(async () => { const t0 = performance.now(); const r = await connector.fetch("http://localhost:8797/big?mb=150&x4-big");
        const buf = new Uint8Array(150 * 1048576 + 16); let n = 0; const reader = r.body.getReader();
        for (;;) { const { value, done } = await reader.read(); if (done) break; buf.set(value, n); n += value.length; }
        const sha = [...new Uint8Array(await crypto.subtle.digest("SHA-256", buf.subarray(0, n)))].map((x) => x.toString(16).padStart(2, "0")).join("");
        return { bytes: n, sha256: sha, seconds: ((performance.now() - t0) / 1000).toFixed(2) }; })()`);
    await page.close();
    await sleep(300);
    const sent = serveLog().split("\n").find((l) => l.includes("big sent") && serveLog().split("\n").some((m) => m.includes("x4-big") && m.split(" ")[2] === l.split(" ")[2]));
    const serverSha = sent?.match(/sha256 (\w+)/)?.[1];
    log("150 MB: page", big, "server:", sent);
    const bigOk = big.bytes === 150 * 1048576 && big.sha256 === serverSha;
    const slow = await slowPage.eval("window.slow");
    await slowPage.close();
    const id = serveLog().split("\n").find((l) => l.includes("x4-slow"))?.split(" ")[2];
    const server = serveLog().split("\n").filter((l) => id && l.includes(`8797 ${id} `) && !l.includes(" GET "));
    log("400 s slow download: page", slow, "server:", ...server.map((l) => "\n  " + l));
    const slowOk = slow.bytes === 3276800 && server.some((l) => /finished=true/.test(l));
    return { pass: bigOk && slowOk, summary: `slow: ${slow.bytes ?? slow.code} bytes in ${slow.seconds} s (${slowOk ? "complete" : "NOT complete"}); 150 MB: ${big.bytes} bytes in ${big.seconds} s, sha256 page ${big.sha256.slice(0, 16)}… server ${serverSha?.slice(0, 16)}… ${bigOk ? "match" : "DIFFER"}` };
};
