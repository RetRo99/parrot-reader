// X6: approval and management. The page asks to approve a server; the extension's own window
// names the server and the asking page; Allow is driven up to Chromium's own permission dialog
// (which headless Brave cannot show or answer); Don't allow and closing the window answer
// "denied"; the options page lists the approved servers and has Remove. The checks build has its
// test servers granted in the manifest (required permissions, which Chromium will not let
// chrome.permissions.remove take back), so the revocation is done through the browser's own site
// access setting (chrome://extensions, as the user's menu does) and X1's calls must then be refused.
import { calls } from "./calls.mjs";

export default async ({ cdp, openTest, log, shots, pw, book, ID, sleep }) => {
    const ok = {};
    const page = await openTest();
    const hello = await page.eval("connector.hello()");
    const before = { unapproved: await page.eval(`connector.approved("http://127.0.0.1:8799")`), approved: await page.eval(`connector.approved("http://localhost:8797")`) };
    ok.questions = hello.protocol === 1 && hello.version === "0.1.0" && before.unapproved.approved === false && before.approved.approved === true;
    log("hello", hello, "approved?", before);
    const already = await page.eval(`connector.approve("http://localhost:8797")`);
    ok.already = already.result === "granted";
    log("approve an already approved server ->", already);
    const windowOf = async () => { for (let i = 0; i < 20; i++) { const t = (await cdp.targets()).find((x) => x.type === "page" && x.url.includes("/approve.html")); if (t) return t; await sleep(250); } return null; };
    const ask = async (n) => { await page.eval(`window.ask${n} = connector.approve("http://127.0.0.1:8799").catch((e) => ({ code: e.code })); 0`); const t = await windowOf(); return t && { t, w: await cdp.attach(t.targetId) }; };
    const answer = (n) => page.eval(`Promise.race([window.ask${n}, new Promise((r) => setTimeout(() => r("still waiting"), 4000))])`);

    // 1. Allow, up to Chromium's dialog; then the window is closed.
    const a = await ask(1);
    ok.opened = !!a;
    if (a) {
        await sleep(500);
        const text = await a.w.eval(`({ title: document.querySelector("h1").textContent, server: document.getElementById("server").textContent, page: document.getElementById("page").textContent, url: location.href })`);
        log("approval window", a.t.url, text);
        ok.named = text.server === "http://127.0.0.1:8799" && text.page === "http://localhost:8788";
        await a.w.shot(`${shots}/x6-approval-page.png`, 460, 420);
        await a.w.click("#allow");
        await sleep(3000);
        const status = await a.w.eval(`document.getElementById("status").textContent`);
        const waiting = await answer(1);
        log("Allow clicked: window status", JSON.stringify(status), "page answer after 4 s:", waiting);
        ok.allowStops = waiting === "still waiting";
        await cdp.send("Target.closeTarget", { targetId: a.t.targetId });
        const closed = await answer(1);
        log("window closed while Chromium's dialog was pending -> page answer", closed);
        ok.closeAfterAllow = closed?.result === "denied";
    }
    // 2. Don't allow.
    const b = await ask(2);
    if (b) { await sleep(500); await b.w.click("#deny"); }
    const denied = await answer(2);
    log("Don't allow -> page answer", denied);
    ok.deny = denied?.result === "denied";
    // 3. The window closed without an answer.
    const c = await ask(3);
    if (c) { await sleep(500); await cdp.send("Target.closeTarget", { targetId: c.t.targetId }); }
    const closed = await answer(3);
    log("window closed -> page answer", closed);
    ok.close = closed?.result === "denied";
    ok.notApproved = (await page.eval(`connector.approved("http://127.0.0.1:8799")`)).approved === false;

    // Options page: list, Remove.
    const opts = await cdp.open(`chrome-extension://${ID}/options.html`, 1000);
    const listed = await opts.eval(`[...document.querySelectorAll("#list li")].map((li) => li.dataset.origin)`);
    log("options page lists", listed);
    ok.lists = ["http://localhost:8796", "http://localhost:8797", "http://127.0.0.1:8797", "http://nas.home:8796"].every((o) => listed.includes(o));
    await opts.shot(`${shots}/x6-options-page.png`, 520, 460);
    await opts.click(`#list li[data-origin="http://localhost:8796"] button`);
    await sleep(800);
    const afterRemove = { status: await opts.eval(`document.getElementById("status").textContent`), listed: await opts.eval(`[...document.querySelectorAll("#list li")].map((li) => li.dataset.origin)`) };
    log("Remove http://localhost:8796 on the options page ->", afterRemove);

    // Revoke through the browser's site access (as the extensions menu does), then X1's calls.
    const ext = await cdp.open("chrome://extensions/", 1500);
    const granted = (await ext.eval(`chrome.developerPrivate.getExtensionInfo(${JSON.stringify(ID)}).then((i) => i.permissions.runtimeHostPermissions.hosts.map((h) => h.host))`));
    await ext.eval(`chrome.developerPrivate.updateExtensionConfiguration({ extensionId: ${JSON.stringify(ID)}, hostAccess: "ON_CLICK" })`);
    for (const h of granted.filter((h) => h !== "http://localhost:8796/*")) await ext.eval(`chrome.developerPrivate.addHostPermission(${JSON.stringify(ID)}, ${JSON.stringify(h)})`);
    await opts.eval("location.reload()").catch(() => {});
    await sleep(800);
    const listedAfter = await opts.eval(`[...document.querySelectorAll("#list li")].map((li) => li.dataset.origin)`);
    const x1 = await page.eval(`(${calls})("http://localhost:8796", ${JSON.stringify(pw)}, ${JSON.stringify(book)})`);
    log("revoked http://localhost:8796 through site access; options page now lists", listedAfter, "X1 calls:", x1);
    ok.revokedListed = !listedAfter.includes("http://localhost:8796");
    ok.revokedRefused = Object.values(x1).every((v) => v.startsWith("ERROR not-approved"));
    await opts.shot(`${shots}/x6-options-after-revoke.png`, 520, 460);
    // Put it back for the checks that follow.
    await ext.eval(`chrome.developerPrivate.addHostPermission(${JSON.stringify(ID)}, "http://localhost:8796/*")`);
    for (const p of [ext, opts, page]) await p.close();
    const bad = Object.keys(ok).filter((k) => !ok[k]);
    return { pass: bad.length === 0, summary: (bad.length ? "NOT as expected: " + bad.join(", ") + "; " : "") +
        `window named server+page: ${ok.named}; Allow -> page still waiting (Chromium's dialog): ${ok.allowStops}; Don't allow -> ${denied?.result}; closed -> ${closed?.result}; ` +
        `options listed ${listed.length}; Remove on a manifest-granted server: "${afterRemove.status}"; after site-access revoke: listed without 8796 ${ok.revokedListed}, X1 calls ${ok.revokedRefused ? "all not-approved" : "NOT all refused"}` };
};
