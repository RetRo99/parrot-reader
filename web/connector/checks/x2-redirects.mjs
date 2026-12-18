// X2: redirects. An approved server redirecting to another approved address works; to an
// unapproved one it is refused with that address named. Also records what the unapproved
// server received (fetch in a service worker cannot show the Location of a "manual" redirect,
// so the hop is checked after it was followed).
export default async ({ openTest, log, serveLog, cdp }) => {
    const page = await openTest();
    const via = (to, code = 302) => `http://localhost:8797/redirect?code=${code}&to=${encodeURIComponent(to)}`;
    const probe = (url, init = {}) => page.eval(`connector.probe(${JSON.stringify(url)}, ${JSON.stringify(init)})`);
    const ok = await probe(via("http://127.0.0.1:8797/echo"), { headers: { Authorization: "Bearer x2-token", "X-Test": "x2" } });
    const echoed = ok.text ? JSON.parse(ok.text).headers : {};
    log("approved -> approved", { status: ok.status, url: ok.url, redirected: ok.redirected, authorizationArrived: !!echoed.authorization, xTest: echoed["x-test"] || null, code: ok.code });
    const post = await probe(via("http://127.0.0.1:8797/echo", 307), { method: "POST", body: "x2-body" });
    const posted = post.text ? JSON.parse(post.text) : {};
    log("307 POST approved -> approved", { status: post.status, method: posted.method, length: posted.length, code: post.code });
    const before = serveLog().length;
    const withAuth = await probe(via("http://127.0.0.1:8799/x2-with-auth"), { headers: { Authorization: "Bearer x2-token" } });
    const plain = await probe(via("http://127.0.0.1:8799/x2-plain"));
    log("approved -> unapproved, with Authorization", withAuth);
    log("approved -> unapproved, plain GET", plain);
    await new Promise((r) => setTimeout(r, 300));
    const seen = serveLog().slice(before).split("\n").filter((l) => l.includes("8799 GOT"));
    log("what the unapproved server 127.0.0.1:8799 received:", ...seen.map((l) => "\n  " + l));
    // Opaque check: does the service worker see the Location of a manual redirect?
    const sw = (await cdp.targets()).find((t) => t.type === "service_worker" && t.url.includes("chrome-extension://"));
    const s = await cdp.attach(sw.targetId);
    const manual = await s.eval(`fetch(${JSON.stringify(via("http://127.0.0.1:8797/echo"))}, { redirect: "manual", credentials: "omit" }).then((r) => ({ type: r.type, status: r.status, location: r.headers.get("location") }))`);
    log("redirect manual in the service worker:", manual);
    await page.close();
    const refused = (r) => r.code === "not-approved" && r.origin === "http://127.0.0.1:8799" && !r.text;
    const pass = ok.status === 200 && ok.redirected && ok.url === "http://127.0.0.1:8797/echo" && post.status === 200 && posted.method === "POST" && refused(withAuth) && refused(plain);
    return { pass, summary: `approved->approved ${ok.status ?? ok.code} (${ok.url}, Authorization ${echoed.authorization ? "kept" : "dropped"}); 307 POST ${post.status ?? post.code} ${posted.method}; ` +
        `->unapproved with auth: ${withAuth.code} ${withAuth.origin}; plain: ${plain.code} ${plain.origin}; 8799 received ${seen.length} request(s): ${seen.map((l) => l.split(" GOT ")[1].split(" headers=")[0]).join(", ")}; manual redirect: ${manual.type}, Location ${manual.location ?? "unreadable"}` };
};
