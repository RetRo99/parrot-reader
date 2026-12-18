// The six Storyteller calls Parrot makes (proof P1/P2), run inside the test page through
// connector.fetch. Passed to the page as source: page.eval(`(${calls})(base, password, bookId)`).
export const calls = async (T, PW, BOOK) => {
    const out = {}, F = connector.fetch;
    const text = (b) => new TextDecoder().decode(b);
    const go = async (name, url, init, read = () => "") => {
        try { const r = await F(url, init); const b = new Uint8Array(await r.arrayBuffer()); out[name] = `${r.status} ${read(r, b)}`.trim(); return r; }
        catch (e) { out[name] = "ERROR " + (e.code || e.name) + ": " + e.message; return null; }
    };
    let token = "";
    await go("login", T + "/api/v2/token", { method: "POST", body: new URLSearchParams({ usernameOrEmail: "tester", password: PW }) },
        (r, b) => { try { token = JSON.parse(text(b)).access_token || ""; } catch (_) {} return "token " + (token ? "present" : "absent"); });
    const auth = { Authorization: "Bearer " + token };
    let etag = null;
    await go("books", T + "/api/v2/books", { headers: auth }, (r, b) => { etag = r.headers.get("ETag"); try { return JSON.parse(text(b)).length + " books"; } catch (_) { return "not json"; } });
    await go("books+etag", T + "/api/v2/books", { headers: { ...auth, "If-None-Match": etag || '"x"' } });
    await go("ebook-file", T + `/api/v2/books/${BOOK}/files?format=ebook`, { headers: auth }, (r, b) => b.length + " bytes, starts " + text(b.slice(0, 2)));
    let coverTag = null;
    await go("cover", T + `/api/v2/books/${BOOK}/cover`, { headers: auth }, (r, b) => b.length + " bytes, ETag " + ((coverTag = r.headers.get("ETag")) ? "readable" : "missing"));
    await go("cover+etag", T + `/api/v2/books/${BOOK}/cover`, { headers: { ...auth, "If-None-Match": coverTag || '"x"' } });
    return out;
};

// The expected answers; returns the names of the calls that did not give them.
export function wrongCalls(out) {
    const want = { login: /^200 token present$/, books: /^200 1 books$/, "books+etag": /^(200|304)$/, "ebook-file": /^200 \d+ bytes, starts PK$/, cover: /^200 \d+ bytes, ETag readable$/, "cover+etag": /^304$/ };
    return Object.keys(want).filter((k) => !want[k].test(out[k] || ""));
}
