// F4: approval in Firefox. The extension's window names the server and the page; Allow (a real
// click) leads to Firefox's own permission prompt, which this check tries to answer from Firefox's
// own window (system access); "Don't allow" and closing the window answer "denied"; the options
// page lists the approved servers and removes one.
const WAIT = 15000;

export default async ({ b, open, within, ev, log, sleep, TEST, PAGE }) => {
    const res = {};
    const page = await open();
    const chromeCtx = async () => (await b.send("browsingContext.getTree", { "moz:scope": "chrome" })).contexts.map((c) => c.context);
    const firstChrome = (await chromeCtx())[0];
    const extHost = await ev(firstChrome, `WebExtensionPolicy.getByID("parrot-connector@parrotapp.dev").mozExtensionHostname`);

    // The approval window: a new top-level context on the extension's approve.html.
    async function approvalWindow(origin) {
        for (let i = 0; i < WAIT / 250; i++) {
            const all = await b.tops();
            const w = all.find((c) => c.url.startsWith(`moz-extension://${extHost}/approve.html`) && c.url.includes(encodeURIComponent(origin)));
            if (w) { await sleep(500); return w.context; }
            await sleep(250);
        }
        return null;
    }
    async function realClick(context, id) {
        const r = await ev(context, `(() => { const e = document.getElementById(${JSON.stringify(id)}).getBoundingClientRect(); return { x: Math.round(e.x + e.width / 2), y: Math.round(e.y + e.height / 2) }; })()`);
        await b.send("input.performActions", { context, actions: [{ type: "pointer", id: "mouse", parameters: { pointerType: "mouse" }, actions: [{ type: "pointerMove", x: r.x, y: r.y }, { type: "pointerDown", button: 0 }, { type: "pointerUp", button: 0 }] }] });
    }
    const ask = (origin) => ev(page, `(globalThis.asked ||= {})[${JSON.stringify(origin)}] = connector.approve(${JSON.stringify(origin)}).then((a) => a.result, (e) => "error " + e.code); "asked"`);
    const answer = (origin) => within(page, `globalThis.asked[${JSON.stringify(origin)}]`, WAIT);
    // Firefox's own permission prompt: any open notification in any of Firefox's windows.
    const promptState = async () => {
        for (const c of await chromeCtx()) {
            const s = await ev(c, `(() => { const n = globalThis.PopupNotifications?.panel?.querySelector("popupnotification"); return n ? { id: n.id, text: n.querySelector(".popup-notification-description")?.textContent || n.getAttribute("label"), window: document.title } : null; })()`).catch(() => null);
            if (s) return { context: c, ...s };
        }
        return null;
    };

    // 1. A server on a host the extension has no permission for: Allow -> Firefox's prompt.
    const A = `http://parrot.test:${TEST}`;
    await ask(A);
    const win = await approvalWindow(A);
    res.window = win ? await ev(win, `({ title: document.title, heading: document.querySelector("h1").textContent.trim(), server: document.getElementById("server").textContent, page: document.getElementById("page").textContent })`) : null;
    if (win) {
        await realClick(win, "allow");
        res.statusAfterAllow = await ev(win, `document.getElementById("status").textContent`).catch(() => "(window gone)");
        let prompt = null;
        for (let i = 0; i < 20 && !prompt; i++) { prompt = await promptState(); if (!prompt) await sleep(250); }
        res.firefoxPrompt = prompt ? { id: prompt.id, text: prompt.text, window: prompt.window } : null;
        if (prompt) {
            // Answer it from Firefox's own window: the notification's main button.
            res.promptAnswered = await ev(prompt.context, `(() => { const n = PopupNotifications.panel.querySelector("popupnotification"); n.button.click(); return true; })()`).catch((e) => "failed: " + e.message);
        }
    }
    res.allow = await answer(A);
    res.allowProbe = await within(page, `connector.probe(${JSON.stringify(A + "/echo?approved")}).then((r) => r.status ?? r.code)`, 8000);

    // 2. Another port on a host that is already granted (127.0.0.1): Allow needs no Firefox prompt.
    const B2 = `http://127.0.0.1:${TEST}`;
    await ask(B2);
    const win2 = await approvalWindow(B2);
    if (win2) { await realClick(win2, "allow"); await sleep(1500); res.secondPortPrompt = (await promptState())?.id ?? "none"; }
    res.secondPort = await answer(B2);

    // 3. Don't allow.
    const C = `http://nas.home:${TEST}`;
    await ask(C);
    const win3 = await approvalWindow(C);
    if (win3) await realClick(win3, "deny");
    res.deny = await answer(C);

    // 4. Closing the window.
    const D = `http://localhost:8787`;
    await ask(D);
    const win4 = await approvalWindow(D);
    if (win4) await b.send("browsingContext.close", { context: win4 });
    res.close = await answer(D);

    // 5. The options page lists, and removes one.
    const opts = await open(`moz-extension://${extHost}/options.html`);
    await sleep(800);
    res.optionsBefore = await ev(opts, `[...document.querySelectorAll("#list li")].map((li) => li.dataset.origin)`);
    await ev(opts, `document.querySelector('#list li[data-origin="${A}"] button').click()`);
    await sleep(1000);
    res.optionsStatus = await ev(opts, `document.getElementById("status").textContent`);
    res.optionsAfter = await ev(opts, `[...document.querySelectorAll("#list li")].map((li) => li.dataset.origin)`);
    res.afterRemove = await within(page, `connector.approved(${JSON.stringify(A)}).then((a) => a.approved)`);
    res.hostPermissionLeft = await ev(firstChrome, `WebExtensionPolicy.getByID("parrot-connector@parrotapp.dev").allowedOrigins.matches(Services.io.newURI("${A}/"))`);
    // Removing one port of a host that has another approved port keeps the host permission.
    await ev(opts, `document.querySelector('#list li[data-origin="${B2}"] button').click()`);
    await sleep(1000);
    res.afterRemoveSecond = await within(page, `connector.approved(${JSON.stringify(B2)}).then((a) => a.approved)`);
    res.otherPortStill = await within(page, `connector.approved("http://127.0.0.1:8786").then((a) => a.approved)`);
    log(res);

    const ok = res.window?.server === A && res.window?.page === `http://localhost:${PAGE}` && res.allow === "granted" && res.allowProbe === 200
        && res.secondPort === "granted" && res.deny === "denied" && res.close === "denied"
        && res.optionsBefore.includes(A) && !res.optionsAfter.includes(A) && res.afterRemove === false && res.hostPermissionLeft === false
        && res.afterRemoveSecond === false && res.otherPortStill === true;
    return { pass: ok, summary: `window ${JSON.stringify(res.window)}; after Allow "${res.statusAfterAllow}"; Firefox prompt ${JSON.stringify(res.firefoxPrompt)} answered ${res.promptAnswered}; allow -> ${res.allow}, probe ${res.allowProbe}; second port of a granted host: prompt ${res.secondPortPrompt}, ${res.secondPort}; don't allow -> ${res.deny}; close -> ${res.close}; options ${JSON.stringify(res.optionsBefore)} -> remove ${A}: "${res.optionsStatus}", now ${JSON.stringify(res.optionsAfter)}, approved ${res.afterRemove}, host permission ${res.hostPermissionLeft}; remove ${B2}: approved ${res.afterRemoveSecond}, 127.0.0.1:8786 still ${res.otherPortStill}` };
};
