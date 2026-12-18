// Parrot Connector service worker. The Parrot web page sends requests here; this worker fetches
// them with the extension's own host permission (no CORS, no cookies) for servers the user
// approved, and streams the answer back. Protocol: docs/web-connector-protocol.txt.
// Firefox loads common.js from the manifest (an event page has no importScripts); Firefox pages
// reach this background through the content script relay.js instead of externally_connectable.
if (typeof importScripts === "function") importScripts("common.js");

// The pages that may use the extension: the manifest's externally_connectable (Chromium) or the
// relay's content_scripts (Firefox), one list written by build.mjs. Checked again here on the exact origin.
const MANIFEST = chrome.runtime.getManifest();
const PAGES = new Set((MANIFEST.externally_connectable?.matches ?? MANIFEST.content_scripts.flatMap((c) => c.include_globs)).map((m) => m.replace(/\/\*$/, "")));
// Firefox: a message or Port from our own content script in a page's top frame; its page origin.
const relayedPage = (sender) => sender.id === chrome.runtime.id && sender.frameId === 0 && sender.tab ? originOf(sender.url || "") : null;
const VERSION = chrome.runtime.getManifest().version;
const CHUNK = 1 << 20;                    // 1 MiB, measured in the proof (P2)
const MAX_BODY = 16 << 20;                // request bodies
const HEAD_TIMEOUT = 60000, MAX_TIMEOUT = 300000, IDLE_TIMEOUT = 60000;
const METHODS = new Set(["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"]);
// Request headers a page may not set through us (the Fetch standard's forbidden names, and cookies).
const DROP = /^(cookie|cookie2|host|origin|referer|connection|content-length|keep-alive|te|trailer|transfer-encoding|upgrade|via|proxy-.*|sec-.*)$/i;

// Firefox (PER_HOST): the host permission and the exact origin in the approved list.
const approved = async (origin) => await chrome.permissions.contains({ origins: [patternOf(origin)] }) && (!PER_HOST || (await approvedList()).includes(origin));
const error = (code, message, origin) => ({ t: "error", code, message, ...(origin ? { origin } : {}) });
const exactOrigin = (s) => typeof s === "string" && originOf(s) === s ? s : null;

function b64(bytes) {
    if (bytes.toBase64) return bytes.toBase64();
    let s = "";
    for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
    return btoa(s);
}
const unb64 = (s) => Uint8Array.fromBase64 ? Uint8Array.fromBase64(s) : Uint8Array.from(atob(s), (c) => c.charCodeAt(0));

// ---- One-shot questions from the page ----
chrome.runtime.onMessageExternal.addListener((msg, sender, reply) => pageMessage(msg, sender.origin, reply, whoOf(sender)));

// Who asked: the tab and frame the message came from (a withdraw comes from the same one).
const whoOf = (sender) => `${sender?.tab?.id ?? ""}/${sender?.frameId ?? 0}`;

function pageMessage(msg, page, reply, who) {
    if (!PAGES.has(page)) return reply(error("page-not-allowed", "This page may not use Parrot Connector"));
    if (msg?.t === "hello") return reply({ t: "hello", protocol: PROTOCOL, version: VERSION });
    if (msg?.t === "approved" || msg?.t === "approve") {
        const origin = exactOrigin(msg.origin);
        if (!origin) return reply(error("bad-request", "Not an http or https origin: " + String(msg.origin).slice(0, 80)));
        if (msg.t === "approved") approved(origin).then((a) => reply({ t: "approved", origin, approved: a }));
        else askUser(origin, page, who).then((result) => reply({ t: "approve", origin, result }));
        return true;
    }
    if (msg?.t === "withdraw") {
        // The caller's request gave up (QA-BUG-0317): drop only its waiter. The window closes when nobody is left.
        const origin = exactOrigin(msg.origin);
        if (origin) dropWaiters((o, w) => o === origin && w.who === who);
        return reply({});
    }
    reply(error("bad-request", "Unknown message"));
}

// ---- Approval: the extension's own window; Allow there calls chrome.permissions.request ----
const asking = new Map(); // origin -> { windowId, waiters }

async function askUser(origin, page, who) {
    if (await approved(origin)) return "granted";
    return new Promise((resolve) => {
        const open = asking.get(origin);
        if (open) { open.waiters.push({ who, resolve }); if (open.windowId) chrome.windows.update(open.windowId, { focused: true }).catch(() => {}); return; }
        const entry = { windowId: null, waiters: [{ who, resolve }] };
        asking.set(origin, entry);
        chrome.windows.create({ url: `approve.html?origin=${encodeURIComponent(origin)}&page=${encodeURIComponent(page)}`, type: "popup", width: 460, height: 440 })
            .then((w) => { entry.windowId = w.id; if (entry.dead) chrome.windows.remove(w.id).catch(() => {}); }, () => decide(origin, "denied", entry));
    });
}

// Takes back every waiter that `match(origin, waiter)` selects; a question nobody waits on any more is closed.
function dropWaiters(match) {
    for (const [origin, entry] of [...asking]) {
        entry.waiters = entry.waiters.filter((w) => !match(origin, w));
        if (entry.waiters.length) continue;
        // Out of the map at once, so an approve arriving before windows.onRemoved opens its own window.
        asking.delete(origin);
        entry.dead = true;
        if (entry.windowId) chrome.windows.remove(entry.windowId).catch(() => {});
    }
}

// A tab that is closed, or loads another page, has no one left to answer (QA-BUG-0330); `who` starts with its id.
const leavesTab = (tabId) => dropWaiters((_, w) => w.who.startsWith(`${tabId}/`));
chrome.tabs.onRemoved.addListener(leavesTab);
chrome.tabs.onUpdated.addListener((tabId, info) => { if (leavesPage(info)) leavesTab(tabId); });

// Only the question's own window decides it: a late answer from a withdrawn window must not settle a newer one.
function decide(origin, result, from) {
    const entry = asking.get(origin);
    if (!entry || (from && entry !== from)) return;
    asking.delete(origin);
    for (const w of entry.waiters) w.resolve(result);
}

chrome.windows.onRemoved.addListener((id) => { for (const [origin, e] of asking) if (e.windowId === id) decide(origin, "denied", e); });

// From the extension's own pages (approve.html), and in Firefox from the relay on a Parrot page.
chrome.runtime.onMessage.addListener((msg, sender, reply) => {
    if (sender.id !== chrome.runtime.id) return;
    const page = relayedPage(sender);
    if (page) return pageMessage(msg, page, reply, whoOf(sender));
    if (msg?.t === "decided" && exactOrigin(msg.origin)) {
        // The permission itself is the answer, whatever the page says.
        const entry = asking.get(msg.origin), windowId = sender.tab?.windowId;
        const from = windowId != null && entry?.windowId != null && entry.windowId !== windowId ? {} : entry;
        approved(msg.origin).then((a) => { decide(msg.origin, a && msg.result !== "denied" ? "granted" : "denied", from); reply({}); });
        return true;
    }
    reply({}); // "ping": an open approval window keeps the worker awake
});

// ---- Fetch: one Port per request ----
chrome.runtime.onConnectExternal.addListener((port) => pagePort(port, port.sender.origin));
chrome.runtime.onConnect.addListener((port) => { const page = relayedPage(port.sender); if (page) pagePort(port, page); else port.disconnect(); });

function pagePort(port, page) {
    if (!PAGES.has(page)) { port.postMessage(error("page-not-allowed", "This page may not use Parrot Connector")); return port.disconnect(); }
    const abort = new AbortController();
    let reader = null, started = false, done = false, reading = false, timer = null, target = "";
    // An extension API call resets the idle timer; covers a server that sends nothing for 30 s (P2).
    const keepAlive = setInterval(() => chrome.runtime.getPlatformInfo(), 20000);
    const finish = () => { done = true; clearInterval(keepAlive); clearTimeout(timer); };
    const fail = (code, message, origin) => {
        if (done) return;
        finish(); abort.abort(); reader?.cancel().catch(() => {});
        port.postMessage(error(code, message, origin)); port.disconnect();
    };
    const arm = (ms, message) => { clearTimeout(timer); timer = setTimeout(() => fail("timeout", message), ms); };
    port.onDisconnect.addListener(() => { finish(); abort.abort(); reader?.cancel().catch(() => {}); });

    port.onMessage.addListener(async (msg) => {
        if (done) return;
        if (msg?.t === "cancel") return fail("cancelled", "Cancelled by the page");
        if (msg?.t === "req" && !started) {
            started = true;
            const origin = originOf(msg.url);
            if (!origin) return fail("bad-request", "Only http and https addresses: " + String(msg.url).slice(0, 80));
            target = origin;
            const method = String(msg.method || "GET").toUpperCase();
            if (!METHODS.has(method)) return fail("bad-request", "Method not allowed: " + method.slice(0, 20));
            if (msg.body != null && typeof msg.body !== "string") return fail("bad-request", "The body must be base64 text");
            if (msg.body && (method === "GET" || method === "HEAD")) return fail("bad-request", method + " cannot have a body");
            if (msg.body && msg.body.length > Math.ceil(MAX_BODY / 3) * 4) return fail("body-too-large", "Request bodies are limited to 16 MiB");
            const headers = new Headers();
            let body;
            try {
                for (const [k, v] of msg.headers || []) if (!DROP.test(k)) headers.append(k, v);
                body = msg.body ? unb64(msg.body) : undefined;
            } catch (e) { return fail("bad-request", String(e.message || e).slice(0, 200)); }
            if (body && body.length > MAX_BODY) return fail("body-too-large", "Request bodies are limited to 16 MiB");
            if (!(await approved(origin))) return fail("not-approved", origin + " is not approved in Parrot Connector", origin);
            const limit = Math.min(Math.max(Number(msg.timeoutMs) || HEAD_TIMEOUT, 1000), MAX_TIMEOUT);
            arm(limit, `${origin} did not answer within ${limit / 1000} s`);
            let res;
            try {
                // shortcut: fetch in a service worker cannot read a redirect's Location (redirect
                // "manual" gives an opaque answer, measured), so a redirect is checked after it was
                // followed: a hop to an unapproved address is sent (no cookies, no Authorization,
                // Origin "null") but its answer never reaches the page. Upgrade: the webRequest
                // permission (onBeforeRedirect) to check each hop before it is sent.
                res = await fetch(msg.url, { method, headers, body, credentials: "omit", cache: "no-store", redirect: "follow", signal: abort.signal });
            } catch (e) { return fail("server-unreachable", `${origin} could not be reached: ${e.message || e}`); }
            if (done) return;
            if (res.redirected) {
                const to = originOf(res.url);
                if (!to || !(await approved(to))) return fail("not-approved", `${origin} redirected to ${to || "an address that is not http or https"}, which is not approved in Parrot Connector`, to || undefined);
            }
            clearTimeout(timer);
            reader = res.body?.getReader();
            port.postMessage({ t: "head", status: res.status, statusText: res.statusText, headers: [...res.headers], url: res.url, redirected: res.redirected });
            if (!reader) { finish(); port.postMessage({ t: "end" }); port.disconnect(); }
        } else if (msg?.t === "more" && reader && !reading) {
            reading = true;
            const parts = [], begun = Date.now();
            let size = 0, ended = false;
            arm(IDLE_TIMEOUT, `${target} sent nothing for ${IDLE_TIMEOUT / 1000} s`);
            try {
                // A chunk goes out when full or after one second with something in it: a slow
                // server must not leave the Port silent (the worker is stopped after 30 s idle).
                while (size < CHUNK && !(size && Date.now() - begun > 1000)) {
                    const { value, done: last } = await reader.read();
                    if (last) { ended = true; break; }
                    parts.push(value); size += value.length;
                    arm(IDLE_TIMEOUT, `${target} sent nothing for ${IDLE_TIMEOUT / 1000} s`);
                }
            } catch (e) { return fail("interrupted", `${target} stopped in the middle of its answer: ${e.message || e}`); }
            clearTimeout(timer);
            reading = false;
            if (done) return;
            if (size) {
                const all = parts.length === 1 ? parts[0] : new Uint8Array(size);
                if (parts.length > 1) { let at = 0; for (const p of parts) { all.set(p, at); at += p.length; } }
                port.postMessage({ t: "chunk", b64: b64(all) });
            }
            if (ended) { finish(); port.postMessage({ t: "end" }); port.disconnect(); }
        } else if (msg?.t !== "more") fail("bad-request", "Unknown message");
    });
}
