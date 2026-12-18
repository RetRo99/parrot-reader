// X7: from the https test page made to count as public internet (run.mjs starts Brave with
// --ip-address-space-overrides=127.0.0.1:8789=public), the home-network address, loopback and a
// plain http name (nas.home -> this Mac's home-network address) work through the extension,
// with no local-network permission given. Control: the page's own fetch is refused.
import { calls, wrongCalls } from "./calls.mjs";

export default async ({ cdp, log, pw, book, state }) => {
    const page = await cdp.open("https://parrot.test:8789/wcx-test.html", 1500);
    const ctx = await page.eval("({ origin: location.origin, secure: isSecureContext })");
    const control = await page.eval(`fetch("http://127.0.0.1:8796/api/v2/books").then((r) => "readable " + r.status, (e) => "refused: " + e.message)`);
    log("page", ctx, "control, the page's own fetch to http://127.0.0.1:8796:", control);
    const results = {};
    for (const base of [`http://${state.lan}:8796`, "http://127.0.0.1:8796", "http://nas.home:8796"]) {
        const out = await page.eval(`(${calls})(${JSON.stringify(base)}, ${JSON.stringify(pw)}, ${JSON.stringify(book)})`);
        log(base, out);
        results[base] = wrongCalls(out);
    }
    await page.close();
    const pass = ctx.secure && control.startsWith("refused") && Object.values(results).every((w) => w.length === 0);
    return { pass, summary: `page ${ctx.origin} (secure ${ctx.secure}; its own fetch ${control.slice(0, 40)}); ` + Object.entries(results).map(([b, w]) => `${b}: ${w.length ? "wrong " + w.join(",") : "all 6 readable"}`).join("; ") };
};
