// F2: 150 MB through the relay (bytes and SHA-256 at both ends, time, Firefox's memory), the
// background's lifetime (idle, a 90 s silent server, a 400 s slow download), and cancel.
// WCF_SHORT=1 skips the 400 s download.
import { execFileSync } from "node:child_process";

// Resident memory of this Firefox and its child processes, in MB.
function firefoxMB(pid) {
    const rows = execFileSync("ps", ["-axo", "pid=,ppid=,rss="], { encoding: "utf8" }).trim().split("\n").map((l) => l.trim().split(/\s+/).map(Number));
    const tree = new Set([pid]);
    for (let grew = true; grew;) { grew = false; for (const [p, pp] of rows) if (tree.has(pp) && !tree.has(p)) { tree.add(p); grew = true; } }
    return rows.filter(([p]) => tree.has(p)).reduce((s, [, , rss]) => s + rss, 0) / 1024;
}

export default async ({ open, within, ev, debug, log, serveLog, state, sleep, TEST }) => {
    const res = {};
    const page = await open();
    const T = `http://localhost:${TEST}`;
    const life0 = await debug(page);

    // 150 MB, hashed in the page.
    const base = firefoxMB(state.firefoxPid);
    let peak = base, sampling = true;
    (async () => { while (sampling) { peak = Math.max(peak, firefoxMB(state.firefoxPid)); await sleep(300); } })();
    res.big = await ev(page, `(async () => {
        const t0 = performance.now();
        const r = await connector.fetch("${T}/big?mb=150");
        const b = new Uint8Array(await r.arrayBuffer());
        const t1 = performance.now();
        const h = [...new Uint8Array(await crypto.subtle.digest("SHA-256", b))].map((x) => x.toString(16).padStart(2, "0")).join("");
        return { status: r.status, bytes: b.length, sha256: h, ms: Math.round(t1 - t0) };
    })()`);
    sampling = false;
    const sent = serveLog().match(/big sent (\d+) bytes sha256 ([0-9a-f]+)\n(?![\s\S]*big sent)/);
    res.server = sent ? { bytes: Number(sent[1]), sha256: sent[2] } : null;
    res.memoryMB = { before: Math.round(base), peak: Math.round(peak) };

    // Idle: does the background page stop after Firefox's 30 s idle time, and start again?
    const lifeA = await debug(page);
    await sleep(75000);
    const lifeB = await debug(page);
    res.idle = { startedBefore: lifeA.startedAt, startedAfter75sIdle: lifeB.startedAt, restarted: lifeB.startedAt !== lifeA.startedAt };

    // A server silent for 90 s before its headers (the Port is open, no message flows).
    const lateStart = await debug(page);
    res.late = await within(page, `connector.probe("${T}/late?seconds=90", { timeoutMs: 120000 }).then((r) => r.text ?? (r.code + ": " + r.message))`, 130000);
    res.lateLife = { before: lateStart.startedAt, after: (await debug(page)).startedAt };

    // A 400 s slow download (16 KB every 2 s).
    if (!process.env.WCF_SHORT) {
        const s0 = await debug(page), t0 = Date.now();
        res.slow = await within(page, `connector.probe("${T}/slow?seconds=400&kb=16", { timeoutMs: 60000 }).then((r) => r.bytes ? r.bytes + " bytes" : (r.code + ": " + r.message))`, 460000);
        res.slowSeconds = Math.round((Date.now() - t0) / 1000);
        res.slowLife = { before: s0.startedAt, after: (await debug(page)).startedAt };
    }

    // Cancel in the middle of 150 MB: the server's connection must close early.
    const mark = "cancel" + Date.now();
    res.cancel = await ev(page, `(async () => {
        const c = new AbortController();
        const r = await connector.fetch("${T}/big?mb=150&${mark}", { signal: c.signal });
        const reader = r.body.getReader(); let got = 0;
        while (got < 5 * 1024 * 1024) { const { value, done } = await reader.read(); if (done) break; got += value.length; }
        c.abort();
        try { await reader.read(); } catch (_) {}
        return { readBeforeCancel: got };
    })()`);
    await sleep(2000);
    const id = serveLog().split("\n").find((l) => l.includes(mark))?.split(" ")[2];
    res.cancelServer = serveLog().split("\n").find((l) => id && l.includes(` ${id} connection closed`))?.replace(/^\S+ /, "") || "no close logged";
    res.lifeEnd = (await debug(page)).startedAt;
    log({ life0, ...res });

    const ok = res.big.bytes === 157286400 && res.server && res.big.sha256 === res.server.sha256 && res.server.bytes === res.big.bytes
        && res.late === "late answer" && (process.env.WCF_SHORT || res.slow === `${200 * 16 * 1024} bytes`)
        && /finished=false/.test(res.cancelServer) && !/after 157286400 bytes/.test(res.cancelServer);
    return { pass: !!ok, summary: `150 MB: ${res.big.bytes} bytes in ${res.big.ms} ms, page sha256 ${res.big.sha256.slice(0, 16)}..., server ${res.server?.bytes} ${res.server?.sha256.slice(0, 16)}...; Firefox RSS ${res.memoryMB.before} -> peak ${res.memoryMB.peak} MB; idle 75 s restarted ${res.idle.restarted}; late 90 s: ${res.late} (background ${res.lateLife.before === res.lateLife.after ? "same" : "restarted"}); slow 400 s: ${res.slow ?? "skipped"} in ${res.slowSeconds ?? "-"} s (background ${res.slowLife ? (res.slowLife.before === res.slowLife.after ? "same" : "restarted") : "-"}); cancel after ${res.cancel.readBeforeCancel} bytes read: server ${res.cancelServer}` };
};
