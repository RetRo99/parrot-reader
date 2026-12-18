// F5: from the https test page (https://parrot.test:8785, trusted for this session only), stock
// Storyteller at this Mac's home-network address, at 127.0.0.1 and at the plain name nas.home
// (network.dns.localDomains: this Mac): through the extension, and the page's own fetch for
// comparison, with what Firefox logs.
export default async ({ b, open, within, ev, log, state, HTTPS, ST }) => {
    const logs = [];
    b.on("log.entryAdded", (e) => logs.push(`${e.level} ${e.source?.context ? "" : ""}${(e.text || "").slice(0, 300)}`));
    await b.subscribe(["log.entryAdded"]);
    const page = await open(`https://parrot.test:${HTTPS}/wcx-test.html`);
    const info = await ev(page, `({ origin: location.origin, secure: isSecureContext })`);
    const out = {};
    for (const host of [state.lan, "127.0.0.1", "nas.home"]) {
        const url = `http://${host}:${ST}/api/v2/books`;
        const via = await within(page, `connector.probe(${JSON.stringify(url)})`, 10000);
        const direct = await within(page, `fetch(${JSON.stringify(url)}).then((r) => "status " + r.status, (e) => e.name + ": " + e.message)`, 10000);
        out[host] = { extension: via.status ? `status ${via.status}` : `${via.code}: ${via.message}`, direct };
    }
    await new Promise((r) => setTimeout(r, 1000));
    log({ info, out, logs });
    const ok = info.secure && Object.values(out).every((o) => /^status (200|401|403)$/.test(o.extension));
    return { pass: ok, summary: `page ${info.origin} secure ${info.secure}; ` + Object.entries(out).map(([h, o]) => `${h}: extension ${o.extension}, page fetch ${o.direct}`).join("; ") + `; console: ${logs.filter((l) => /mixed|block|insecure|CORS|Cross-Origin/i.test(l)).join(" | ") || "(nothing logged)"}` };
};
