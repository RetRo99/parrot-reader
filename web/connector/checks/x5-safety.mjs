// X5: a foreign page cannot reach the extension; the release manifest allows no local page; no
// cookie is ever sent (the page's own nor a forged one); only http and https.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { releaseOriginProblem } from "../build.mjs";

export default async ({ cdp, openTest, log, serveLog, root, ID }) => {
    const ok = {};
    // (a) foreign page http://localhost:8798
    const foreign = await cdp.open("http://localhost:8798/");
    const f = await foreign.eval(`(async () => { const out = { runtime: typeof globalThis.chrome?.runtime, connect: typeof globalThis.chrome?.runtime?.connect };
        if (globalThis.chrome?.runtime?.connect) out.answer = await new Promise((done) => { const p = chrome.runtime.connect(${JSON.stringify(ID)}); p.onMessage.addListener((m) => done(m)); p.onDisconnect.addListener(() => done("disconnected")); p.postMessage({ t: "req", url: "http://localhost:8797/cookie?from-foreign" }); });
        return out; })()`);
    await foreign.close();
    ok.foreign = f.connect === "undefined" && !serveLog().includes("from-foreign");
    log("(a) foreign page http://localhost:8798:", f, "test server got from-foreign:", serveLog().includes("from-foreign"));
    // (b) the release manifest
    const m = JSON.parse(readFileSync(join(root, "build/connector/release/manifest.json"), "utf8"));
    const pages = m.externally_connectable.matches;
    const local = pages.filter((p) => /localhost|127\.|\[::1\]|0\.0\.0\.0/.test(p));
    const guard = ["http://localhost:8765", "https://localhost", "https://127.0.0.1:8443", "https://[::1]", "https://x.localhost", "http://app.example.com"].map((o) => [o, releaseOriginProblem(o)]);
    ok.release = local.length === 0 && pages.every((p) => p.startsWith("https://")) && !m.key && m.host_permissions.length === 0 && guard.every(([, p]) => p);
    log("(b) release manifest: externally_connectable", pages, "host_permissions", m.host_permissions, "key present:", !!m.key, "\n    build guard refuses:", guard);
    // (c) cookies
    const page = await openTest();
    const c = await page.eval(`(async () => { document.cookie = "pagecookie=from-the-page; path=/";
        const one = await connector.fetch("http://localhost:8797/cookie?x5-first"); const first = await one.json();
        const two = await connector.fetch("http://localhost:8797/cookie?x5-forged", { headers: { Cookie: "forged=1" } }); const second = await two.json();
        await fetch("http://localhost:8797/cookie?x5-page-own", { mode: "no-cors", credentials: "include" });
        return { pageCookie: document.cookie, first, setCookieReadable: one.headers.has("set-cookie"), second }; })()`);
    await new Promise((r) => setTimeout(r, 300));
    const own = serveLog().split("\n").find((l) => l.includes("x5-page-own"));
    ok.cookies = c.first.cookieReceived === null && c.second.cookieReceived === null && !c.setCookieReadable && /cookie=pagecookie/.test(own || "");
    log("(c) cookies:", c, "\n    control, the page's own fetch arrived with:", own);
    // (d) schemes
    const d = {};
    for (const u of ["file:///etc/hosts", "chrome://version/", "data:text/plain,hi", `chrome-extension://${ID}/manifest.json`, "javascript:1", "ftp://localhost/x"]) d[u] = await page.eval(`connector.probe(${JSON.stringify(u)})`);
    await page.close();
    ok.schemes = Object.values(d).every((r) => r.code === "bad-request");
    log("(d) schemes:", d);
    const bad = Object.keys(ok).filter((k) => !ok[k]);
    return { pass: bad.length === 0, summary: (bad.length ? "NOT as expected: " + bad.join(", ") + "; " : "") +
        `foreign: chrome.runtime.connect ${f.connect}; release pages ${pages.join(" ")}; cookies first=${c.first.cookieReceived} forged=${c.second.cookieReceived} (page's own fetch sent one: ${/cookie=pagecookie/.test(own || "")}); schemes ${Object.values(d).map((r) => r.code).join("/")}` };
};
