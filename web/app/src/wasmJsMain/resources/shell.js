// The browser side of what the Android activity does around the app's screens: telling the app
// when it comes to the front and goes away, the Back button, sharing, keeping the screen awake and
// asking the browser to keep the app's data. Kotlin calls it through globalThis.parrotShell
// (WebShell.kt, PlatformBaseUiModule.wasmJs.kt, HideSystemBars.wasmJs.kt).
// Self-check: node web/tools/shell-check.mjs
(() => {
    const shell = globalThis.parrotShell = {};

    // --- Front, away, online (MainActivity's onResume, onStop and network callback) ---
    // "Away" is told once per time away: a closing tab gives both a hidden page and pagehide.
    shell.lifecycle = (onFront, onAway, onOnline) => {
        let away = document.visibilityState === "hidden";
        const leave = () => { if (!away) { away = true; onAway(); } };
        document.addEventListener("visibilitychange", () => {
            if (document.visibilityState === "hidden") leave();
            else if (away) { away = false; onFront(); }
        });
        addEventListener("pagehide", leave);
        addEventListener("online", onOnline);
    };

    // --- The newest reading places, as the page closes ---
    // WebShell.kt keeps closingPush ready (address, headers, body of the push the next sync would
    // make). keepalive lets the request outlive the page; the server answers a repeat of the same
    // mutation from its record, so the next sync sending it again changes nothing.
    shell.closingPush = null;
    addEventListener("pagehide", () => {
        const push = shell.closingPush;
        if (!push) return;
        fetch(push.address, { method: "POST", headers: push.headers, body: push.body, keepalive: true })
            .catch((error) => console.warn("PARROTWEB closing push failed: " + error));
    });

    // --- Back ---
    // While the app has somewhere to go back to, the page sits on one extra history entry. The
    // browser's Back leaves that entry; the app is then told to go back, and the page steps
    // forward onto the entry again if there is still somewhere to go. On the first screen there is
    // no extra entry, so Back leaves the page, as Android's Back leaves the app.
    // The entry is made once and stepped onto again, never made anew after a Back: Chrome's Back
    // button skips a page that adds history entries without a press on it.
    // Where the page is comes from history.state, never from counting steps: a step asked for while
    // another is on its way is dropped by the browser. The app's "can go back" flickers during a
    // screen change, so the page waits a moment before acting on it.
    let goBack = () => {}, canGoBack = false, timer = 0;
    let entryAhead = false;   // the extra entry exists, one step forward
    let ownBack = false;      // a step back made here is on its way: it is not the user's Back
    const onEntry = () => !!history.state?.parrotBack;
    function settle() {
        clearTimeout(timer);
        if (ownBack || route.on) return;   // settled again when it lands; pages have addresses now
        if (canGoBack && !onEntry()) {
            if (entryAhead) history.forward(); else history.pushState({ parrotBack: true }, "");
        } else if (!canGoBack && onEntry()) {
            ownBack = true;
            history.back();
        }
    }
    const settleSoon = () => { clearTimeout(timer); timer = setTimeout(settle, 50); };
    shell.onBack = (handler) => { goBack = handler; };
    shell.canGoBack = (can) => { canGoBack = can; settleSoon(); };
    addEventListener("popstate", () => {
        if (route.on) return;
        if (onEntry()) {             // the browser's Forward (the app has none), or the step forward made here
            entryAhead = false;
            settleSoon();
        } else {
            entryAhead = true;
            if (ownBack) { ownBack = false; settleSoon(); return; }
            goBack();                // the browser's Back
            settle();                // at once: a second quick Back must not find the page off the entry
            settleSoon();            // and again: that step can be dropped while this Back is landing,
                                     // and an app that can still go back says nothing new to settle on
        }
    });

    // --- Page addresses (SiteAddress.kt) ---
    // While the home tabs show, each page has its own address and the one-entry Back above is off.
    // The app says which address its page has (go); the address bar follows: one step back when the
    // app went back to the page before, so Forward still works, a new entry otherwise. The browser's
    // Back and Forward come to the app as the address to show (start's handler). A step back is on its
    // way until its popstate lands; the address asked for meanwhile is gone to then.
    const route = shell.route = { on: false };
    let stepping = false, wanted = null, onPop = () => {};
    route.start = (handler) => {
        onPop = handler;
        route.on = true;
        clearTimeout(timer);
    };
    route.stop = () => { route.on = false; settleSoon(); };
    route.path = () => location.pathname;
    const currentVisit = () => history.state?.visit || "";
    route.go = (path, visit = "") => {
        wanted = { path, visit };
        if (stepping || (path === location.pathname && visit === currentVisit())) return;
        if (history.state?.prev === path && (history.state.prevVisit || "") === visit) {
            stepping = true;
            history.back();
        } else {
            history.pushState({ prev: location.pathname, prevVisit: currentVisit(), visit }, "", path + location.hash);
        }
    };
    // Opaque visit ids exist only in this tab. The URL can still be shared or reloaded.
    route.replace = (path, visit = "") =>
        history.replaceState({ ...history.state, visit }, "", path + location.search + location.hash);
    route.title = (title) => { document.title = title; };
    addEventListener("popstate", () => {
        if (!route.on) return;
        if (stepping) {
            stepping = false;
            route.go(wanted.path, wanted.visit);
        } else onPop(location.pathname, currentVisit());
    });
    // The site's own keys ("/", Ctrl+K and the rest, SiteFrame.kt) from anywhere on the page: Compose
    // hears keys only where its focus is. The handler gets the key, Ctrl (or Cmd), Shift and whether a
    // text field has the key, and answers whether it took it.
    let keyHandler = null;
    shell.keys = (handler) => { keyHandler = handler; };
    addEventListener("keydown", (event) => {
        if (!keyHandler || event.isComposing) return;
        const typing = !!event.target?.closest?.("input, textarea, [contenteditable], [role=textbox], [role=searchbox], [role=combobox]");
        if (keyHandler(event.key, event.ctrlKey || event.metaKey, event.shiftKey, typing)) {
            event.preventDefault();
            event.stopPropagation();
        }
    }, true);
    shell.copyText = (text, done) => navigator.clipboard.writeText(text).then(() => say(done),
        (error) => console.warn("PARROTWEB copy failed: " + error));
    shell.openLink = (address) => { open(address, "_blank", "noopener"); };

    // --- Links (SiteLink.wasmJs.kt) ---
    // Compose says which link the pointer is over (innermost last). Its address shows at the
    // window's corner, as a browser shows a link's, and Ctrl/Cmd-click or middle-click opens it in a
    // new tab before Compose hears the press, so only a plain click moves this tab.
    const links = [];
    let linkTip = null, swallowing = false;
    function showLink() {
        const address = links[links.length - 1];
        if (!address) { linkTip?.remove(); linkTip = null; return; }
        if (!linkTip) {
            linkTip = document.createElement("div");
            linkTip.id = "parrot-link-tip";
            linkTip.setAttribute("aria-hidden", "true");
            linkTip.style.cssText = "position:fixed;left:0;bottom:0;z-index:2147483647;max-width:60vw;overflow:hidden;" +
                "text-overflow:ellipsis;white-space:nowrap;padding:3px 8px;font:12px system-ui,sans-serif;pointer-events:none;" +
                "background:#f1f3f4;color:#202124;border:1px solid #dadce0;border-left:0;border-bottom:0;border-radius:0 4px 0 0";
            document.body.append(linkTip);
        }
        linkTip.textContent = new URL(address, location.origin).href;
    }
    shell.link = (address) => { links.push(address); showLink(); };
    shell.unlink = (address) => {
        const at = links.lastIndexOf(address);
        if (at >= 0) links.splice(at, 1);
        showLink();
    };
    shell.newTabPress = (event) => links.length > 0 &&
        (event.button === 1 || (event.button === 0 && (event.ctrlKey || event.metaKey)));
    const swallow = (event) => { event.preventDefault(); event.stopImmediatePropagation(); };
    addEventListener("pointerdown", (event) => {
        swallowing = shell.newTabPress(event);
        if (!swallowing) return;
        swallow(event);
        shell.openLink(links[links.length - 1]);
    }, true);
    for (const type of ["mousedown", "pointerup", "mouseup", "click", "auxclick"]) {
        addEventListener(type, (event) => {
            if (!swallowing) return;
            swallow(event);
            if (type === "click" || type === "auxclick") swallowing = false;
        }, true);
    }

    // --- Sharing (AndroidFileSharer) ---
    // The browser's share sheet when it has one and takes this content; otherwise the text goes to
    // the clipboard and a file is downloaded.
    function say(text) {
        const line = document.createElement("div");
        line.textContent = text;
        line.setAttribute("role", "status");
        line.style.cssText = "position:fixed;left:50%;bottom:96px;transform:translateX(-50%);z-index:9;" +
            "padding:10px 16px;border-radius:8px;background:#2b2420;color:#f3ece4;font:14px sans-serif";
        document.body.append(line);
        setTimeout(() => line.remove(), 2500);
    }
    shell.say = say;
    function download(file) {
        const link = document.createElement("a");
        link.href = URL.createObjectURL(file);
        link.download = file.name;
        link.click();
        setTimeout(() => URL.revokeObjectURL(link.href), 60000);
    }
    async function offer(data, otherwise) {
        try {
            if (navigator.share && navigator.canShare?.(data)) return await navigator.share(data);
        } catch (error) {
            if (error.name === "AbortError") return;   // the user closed the sheet
        }
        await otherwise();
    }
    const quietly = (work) => work.catch((error) => console.warn("PARROTWEB share failed: " + error));
    const titled = (data, title) => title ? { ...data, title } : data;
    shell.shareText = (text, title) => quietly(offer(titled({ text }, title), async () => {
        await navigator.clipboard.writeText(text);
        say("Copied to clipboard");
    }));
    shell.shareTextAsFile = (name, text, type, title) => {
        const file = new File([text], name, { type });
        return quietly(offer(titled({ files: [file] }, title), () => download(file)));
    };
    shell.saveTextAsFile = (name, text, type) => download(new File([text], name, { type }));
    // Images come from Kotlin as base64 (a ByteArray cannot cross into JS as is).
    const pngFile = (name, base64) =>
        new File([Uint8Array.from(atob(base64), (c) => c.charCodeAt(0))], name, { type: "image/png" });
    shell.canShareFiles = () => !!navigator.canShare?.({ files: [new File([""], "card.png", { type: "image/png" })] });
    shell.saveImage = (name, base64) => download(pngFile(name, base64));
    shell.shareImage = (name, base64, text, title) => {
        const file = pngFile(name, base64);
        return quietly(offer(titled({ files: [file], text }, title), () => download(file)));
    };
    // The address is whatever stands for a file's path on web; the name comes after its last "/" or "#".
    shell.shareFile = (address, type, title) => quietly((async () => {
        const blob = await (await fetch(address)).blob();
        const file = new File([blob], address.split(/[/#]/).pop() || "file", { type });
        await offer(titled({ files: [file] }, title), () => download(file));
    })());

    // --- Screen awake (KeepScreenOn) ---
    // Held while anything asks for it. The browser drops the lock when the tab is hidden, so it is
    // taken again when the tab comes back.
    let holders = 0, lock = null, asking = false;
    async function hold() {
        if (!holders || lock || asking || document.visibilityState !== "visible") return;
        asking = true;
        try {
            const taken = await navigator.wakeLock.request("screen");
            taken.addEventListener("release", () => { if (lock === taken) lock = null; });
            lock = taken;
        } catch (_) {
            // No wake lock in this browser, or refused (low battery): the screen may sleep.
        }
        asking = false;
        if (!holders) lock?.release();
    }
    shell.keepAwake = (by) => {
        holders = Math.max(0, holders + by);
        if (holders) hold(); else lock?.release();
    };
    shell.isAwake = () => !!lock && !lock.released;
    document.addEventListener("visibilitychange", hold);

    // --- Translator (language mode; the browser's on-device Translator API, Chrome 138 and later) ---
    // Every call answers with a string, so Kotlin needs no JS types: "available" "downloadable" "downloading" "unavailable"
    // for state; "ok" "offline" "unsupported" "nospace" "failed" for download; the translated text for translate.
    const translators = new Map();
    const pair = (from, to) => ({ sourceLanguage: from, targetLanguage: to });
    const translatorFor = (from, to) => {
        const key = from + ">" + to;
        if (!translators.has(key)) {
            const made = globalThis.Translator.create(pair(from, to));
            made.catch(() => translators.delete(key));
            translators.set(key, made);
        }
        return translators.get(key);
    };
    shell.translator = {
        available: () => typeof globalThis.Translator?.create === "function" && typeof globalThis.Translator?.availability === "function",
        state: (from, to) => globalThis.Translator.availability(pair(from, to)).then(String, () => "unavailable"),
        // Needs the tap that asked for it still counting as the person's own (transient user activation).
        download: (from, to) => globalThis.Translator.availability(pair(from, to)).then((state) => {
            if (state === "unavailable") return "unsupported";
            return translatorFor(from, to).then(() => "ok");
        }).catch((error) => {
            if (error?.name === "QuotaExceededError") return "nospace";
            if (error?.name === "NotSupportedError") return "unsupported";
            return navigator.onLine === false ? "offline" : "failed";
        }),
        translate: (text, from, to) => translatorFor(from, to).then((translator) => translator.translate(text)),
    };

    // --- Keeping the data ---
    // Without this the browser may evict the books and the database when the disk is short.
    shell.persisted = null;
    Promise.resolve(navigator.storage?.persist?.()).then((kept) => {
        shell.persisted = !!kept;
        console.log("PARROTWEB storage kept by the browser: " + shell.persisted);
    }, () => { shell.persisted = false; });

    // --- Offline (sw.js; the rule is in docs/web-offline-plan.txt) ---
    // After each load the worker is asked to keep the build the server has now. "?reset" wipes
    // this browser's data: the worker and its kept files go too, and are not set up on that load.
    // shell.offline: null until known, then what the worker kept, or { failed } (no network).
    shell.offline = null;
    if ("serviceWorker" in navigator) {
        const workers = navigator.serviceWorker;
        const told = (state) => { shell.offline = state; console.log("PARROTWEB offline: " + JSON.stringify(state)); };
        if (new URLSearchParams(location.search).has("reset")) {
            Promise.all([
                workers.getRegistration().then((registration) => registration?.unregister()),
                caches.keys().then((names) => Promise.all(names.filter((name) => name.startsWith("parrot-app-")).map((name) => caches.delete(name)))),
            ]).then(() => told({ removed: true }), (error) => told({ failed: String(error) }));
        } else {
            workers.addEventListener("message", (event) => { if (event.data?.offline) told(event.data.offline); });
            const keep = () => workers.register("sw.js").then(() => workers.ready)
                .then((registration) => registration.active.postMessage("keep"))
                .catch((error) => told({ failed: String(error) }));
            if (document.readyState === "complete") keep(); else addEventListener("load", keep);
        }
    }
})();
