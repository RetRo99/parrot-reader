// Offline: keeps the app's own files (not the books: those are read through bookFetch from their
// own caches) and answers for them when the network is gone. The rule, and why, is in
// docs/web-offline-plan.txt. Registered and removed ("?reset") by shell.js.
// Self-check of the routing rule: node web/tools/offline-check.mjs
//
// A build's files are in the cache parrot-app-<build>, listed by offline-files.json (written by
// web/app/build.gradle.kts). A cache is used only once it holds that list, which is stored last.
const APP = "parrot-app-", LIST = "offline-files.json", SHA = "X-Parrot-Sha256";

// Which request is answered from where: "ignore" (the browser does what it does with no worker),
// "kept-first" (a file named by its hash) or "network-first" (everything else of the app).
function route(method, address, scope, ranged) {
    if (method !== "GET" || ranged) return "ignore";
    const url = new URL(address), base = new URL(scope);
    if (url.origin !== base.origin || !url.pathname.startsWith(base.pathname)) return "ignore";
    if (url.pathname.startsWith("/books/")) return "ignore";
    const path = url.pathname.slice(base.pathname.length);
    if (/^(books|sample)\//.test(path) || path === LIST || path === "sw.js") return "ignore";
    // The host forwards these to the landing site (docs/web-before-release.txt, HOSTED ADDRESS).
    if (/^(privacy|terms)\/?$/.test(path)) return "ignore";
    return /^[0-9a-f]{20}\.wasm$/.test(path) ? "kept-first" : "network-first";
}

// The address a file is kept under: no "?..." part, and the folder itself is index.html.
function keyOf(address) {
    const url = new URL(address);
    // The standalone pages the host serves at their clean address (every .html next to index.html;
    // offline-check.mjs compares this list with the folder).
    const page = url.pathname.match(/^\/(ebook-to-audiobook|dropbox-callback)\/?$/);
    if (page) return url.origin + "/" + page[1] + ".html";
    return url.origin + url.pathname + (url.pathname.endsWith("/") ? "index.html" : "");
}

// The kept copy, from the newest complete set only, so one start never mixes two builds.
async function kept(address) {
    const scope = self.registration.scope;
    for (const name of (await caches.keys()).reverse()) {
        if (!name.startsWith(APP)) continue;
        const cache = await caches.open(name);
        if (await cache.match(scope + LIST)) return await cache.match(keyOf(address));
    }
}
const keptOrNothing = (address) => kept(address).catch(() => undefined);

async function answer(request, how) {
    if (how === "kept-first") return (await keptOrNothing(request.url)) || fetch(request);
    try {
        // "no-cache": checked with the server, so a reload always sees a new build.
        return await fetch(request, { cache: "no-cache" });
    } catch (error) {
        // A page's own address (/library, /book/...: SiteAddress.kt) is the app's index.html.
        // onnxruntime-web's files are kept with each voice pack (voice-pack.mjs), not with the app.
        const withVoice = (cacheName) => caches.match(keyOf(request.url), { cacheName }).catch(() => undefined);
        const hit = await keptOrNothing(request.url) ||
            await withVoice("parrot-voices") || await withVoice("parrot-voices-supertonic") ||
            (request.mode === "navigate" ? await keptOrNothing(self.registration.scope) : undefined);
        if (hit) return hit;
        throw error;
    }
}

async function sha256(buffer) {
    return [...new Uint8Array(await crypto.subtle.digest("SHA-256", buffer))].map((b) => b.toString(16).padStart(2, "0")).join("");
}

// Makes the kept set the build the server has now. A file is stored only after it was read to
// the end and its size and hash match the list; the list itself is stored last.
async function keepNow() {
    const scope = self.registration.scope, started = Date.now();
    const answerOfList = await fetch(scope + LIST, { cache: "no-store" });
    if (!answerOfList.ok) throw new Error(LIST + ": " + answerOfList.status);
    const text = await answerOfList.text(), list = JSON.parse(text);
    const name = APP + list.build;
    const cache = await caches.open(name);
    const done = { build: list.build, files: list.files.length, bytes: list.files.reduce((sum, file) => sum + file.size, 0), fetched: 0, reused: 0 };
    if (!(await cache.match(scope + LIST))) {
        // Copies with the right hash are taken from this cache (an attempt cut short) and older ones.
        const sources = [name, ...(await caches.keys()).filter((other) => other.startsWith(APP) && other !== name)];
        const waiting = [...list.files];
        const one = async (file) => {
            const url = new URL(scope);
            url.pathname += file.path;
            for (const source of sources) {
                const hit = await caches.match(url.href, { cacheName: source });
                if (hit?.headers.get(SHA) !== file.sha256) continue;
                if (source !== name) await cache.put(url.href, hit);
                done.reused++;
                return;
            }
            const got = await fetch(url.href, { cache: "no-cache" });
            if (!got.ok) throw new Error(file.path + ": " + got.status);
            const body = await got.arrayBuffer();
            if (body.byteLength !== file.size || await sha256(body) !== file.sha256) throw new Error(file.path + " is not the file in the list");
            await cache.put(url.href, new Response(body, { headers: { "Content-Type": got.headers.get("Content-Type") || "application/octet-stream", [SHA]: file.sha256 } }));
            done.fetched++;
        };
        await Promise.all(Array.from({ length: 4 }, async () => { for (let file; (file = waiting.shift());) await one(file); }));
        await cache.put(scope + LIST, new Response(text, { headers: { "Content-Type": "application/json" } }));
    }
    for (const other of await caches.keys()) if (other.startsWith(APP) && other !== name) await caches.delete(other);
    done.ms = Date.now() - started;
    return done;
}
let keeping = null;
const keep = () => keeping ||= keepNow().finally(() => { keeping = null; });

if (typeof module !== "undefined") module.exports = { route, keyOf };   // offline-check.mjs
else {
    // A new sw.js takes over at once: nothing that matters is held in memory.
    self.addEventListener("install", () => self.skipWaiting());
    self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));
    self.addEventListener("fetch", (event) => {
        const request = event.request;
        const how = route(request.method, request.url, self.registration.scope, request.headers.has("range"));
        if (how !== "ignore") event.respondWith(answer(request, how));
    });
    self.addEventListener("message", (event) => {
        if (event.data !== "keep") return;
        event.waitUntil(keep().then(
            (done) => event.source.postMessage({ offline: done }),
            (error) => event.source.postMessage({ offline: { failed: String(error) } }),
        ));
    });
}
