// F3: safety in Firefox. A frame on the Parrot page posting to the relay is ignored; a foreign page
// (8787) gets no relay; an unapproved origin is refused and never contacted; no cookies either way;
// file:, data:, javascript: and moz-extension: addresses are refused.
export default async ({ open, within, ev, log, serveLog, b, TEST, FOREIGN, PAGE }) => {
    const res = {};
    const page = await open();
    // A same-origin frame posts a hello and a fetch to an approved server, with the relay's own tag.
    const marker = "frame-" + Date.now();
    res.frame = await ev(page, `new Promise((done) => {
        const got = [];
        addEventListener("message", (e) => { if (e.data?.parrotConnector === "connector" && e.data.id >= 7000) got.push(e.data); });
        const f = document.createElement("iframe");
        f.srcdoc = '<script>parent.postMessage({ parrotConnector: "page", id: 7001, op: "ask", msg: { t: "hello" } }, "*");' +
            'parent.postMessage({ parrotConnector: "page", id: 7002, op: "connect" }, "*");' +
            'parent.postMessage({ parrotConnector: "page", id: 7002, op: "post", msg: { t: "req", url: "http://localhost:${TEST}/echo?${marker}", method: "GET", headers: [] } }, "*");' +
            'window.postMessage({ parrotConnector: "page", id: 7003, op: "ask", msg: { t: "hello" } }, "*");<\\/script>';
        document.body.append(f);
        setTimeout(() => done({ answers: got.length, frameOrigin: f.contentWindow.location.origin }), 2500);
    })`);
    res.frameRequestReachedServer = serveLog().includes(marker);
    // The page itself still gets answers (the relay is there).
    res.pageHello = await within(page, `connector.hello()`);

    // A foreign page: the relay is not injected (include_globs), so nothing answers.
    const foreign = await open(`http://localhost:${FOREIGN}/`);
    res.foreign = await ev(foreign, `new Promise((done) => {
        let answered = false;
        addEventListener("message", (e) => { if (e.data?.parrotConnector === "connector") answered = true; });
        postMessage({ parrotConnector: "page", id: 1, op: "ask", msg: { t: "hello" } }, location.origin);
        setTimeout(() => done({ answered }), 2000);
    })`);
    // Firefox's own view of where the content script runs.
    const chrome = (await b.send("browsingContext.getTree", { "moz:scope": "chrome" })).contexts[0].context;
    res.injects = await ev(chrome, `(() => { const cs = WebExtensionPolicy.getByID("parrot-connector@parrotapp.dev").contentScripts[0], u = (x) => Services.io.newURI(x);
        return { page: cs.matchesURI(u("http://localhost:${PAGE}/wcx-test.html")), foreign: cs.matchesURI(u("http://localhost:${FOREIGN}/")), owner: cs.matchesURI(u("http://localhost:8765/")) }; })()`);

    // Unapproved origin: the same test server under 127.0.0.1.
    const before = serveLog().split("\n").filter((l) => l.includes("127.0.0.1:" + TEST)).length;
    res.unapproved = await within(page, `connector.probe("http://127.0.0.1:${TEST}/echo?unapproved")`, 5000);
    res.unapprovedContacted = serveLog().split("\n").filter((l) => l.includes("127.0.0.1:" + TEST)).length - before;

    // Cookies: one set by the page for localhost (cookies ignore ports), a Cookie header from the
    // page, and the server's Set-Cookie: none crosses.
    await ev(page, `document.cookie = "pagecookie=visible; path=/"`);
    res.cookie1 = await within(page, `connector.probe("http://localhost:${TEST}/cookie").then((r) => ({ status: r.status, text: r.text, setCookie: r.headers?.filter(([k]) => /cookie/i.test(k)) }))`);
    res.cookie2 = await within(page, `connector.probe("http://localhost:${TEST}/cookie").then((r) => r.text)`);
    res.cookieHeader = await within(page, `connector.probe("http://localhost:${TEST}/echo", { method: "POST", headers: { Cookie: "forced=1" }, body: "x" }).then((r) => JSON.parse(r.text).headers.cookie ?? null)`);
    res.browserCookies = await ev(page, `document.cookie`);

    // Addresses that are not http or https.
    res.schemes = {};
    for (const url of ["file:///etc/hosts", "data:text/plain,hi", "javascript:alert(1)", "moz-extension://x/manifest.json"])
        res.schemes[url.split(":")[0]] = (await within(page, `connector.probe(${JSON.stringify(url)})`)).code;
    log(res);

    const ok = res.frame.answers === 0 && !res.frameRequestReachedServer && res.pageHello?.protocol === 1
        && !res.foreign.answered && res.injects.page && !res.injects.foreign
        && res.unapproved.code === "not-approved" && res.unapproved.origin === `http://127.0.0.1:${TEST}` && res.unapprovedContacted === 0
        && JSON.parse(res.cookie1.text).cookieReceived === null && res.cookie1.setCookie.length === 0 && JSON.parse(res.cookie2).cookieReceived === null
        && res.cookieHeader === null && !/wcx=/.test(res.browserCookies)
        && Object.values(res.schemes).every((c) => c === "bad-request");
    return { pass: ok, summary: `frame answers ${res.frame.answers}, frame request reached server ${res.frameRequestReachedServer}; foreign answered ${res.foreign.answered} (injects page ${res.injects.page}, foreign ${res.injects.foreign}); unapproved ${res.unapproved.code} ${res.unapproved.origin}, contacted ${res.unapprovedContacted}; cookie at server ${JSON.parse(res.cookie1.text).cookieReceived}/${JSON.parse(res.cookie2).cookieReceived}, Set-Cookie shown ${res.cookie1.setCookie.length}, Cookie header ${res.cookieHeader}, browser cookies "${res.browserCookies}"; schemes ${JSON.stringify(res.schemes)}` };
};
