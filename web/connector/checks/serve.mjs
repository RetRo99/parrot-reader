// Test servers for the Parrot Connector checks. Node 22+, nothing to install.
//   node web/connector/checks/serve.mjs <cert-folder> <log-file>
// 8788 http   test page (test-page.html + client.js)
// 8789 https  the same, cert.pem/key.pem from <cert-folder> (made for parrot.test)
// 8797 http   test server: /big?mb=N  /slow?seconds=N&kb=K  /late?seconds=N  /cookie
//             /echo (method, headers, body length and sha256)  /redirect?to=<url>&code=302
// 8798 http   a "foreign" page that is not Parrot
// 8799 http   an unapproved server: logs every request, answers with Access-Control-Allow-Origin *
//             and lets every preflight through
// Every server listens on 127.0.0.1 and ::1 only. Each connection's close is logged.
// The Firefox checks (ff-run.mjs) move the ports with WCX_PAGE, WCX_HTTPS, WCX_TEST, WCX_FOREIGN and
// WCX_OPEN (0 = not started), and WCX_SITE=<folder> serves that folder's files (the built web app)
// on the page port besides the test page; /connector.mjs is the web app's own.
import http from "node:http"; import https from "node:https";
import { readFileSync, appendFileSync, existsSync, statSync } from "node:fs";
import { createHash } from "node:crypto";
import { join, resolve, extname } from "node:path";

const [certs, logFile] = process.argv.slice(2).map((p) => resolve(p));
const log = (s) => appendFileSync(logFile, new Date().toISOString() + " " + s + "\n");
const here = new URL(".", import.meta.url).pathname;
const listen = (make, port, hosts = ["127.0.0.1", "::1"]) => { if (port) for (const h of hosts) make().listen(port, h); };
const P = (name, port) => Number(process.env["WCX_" + name] ?? port);
const [PAGE, HTTPS, TEST, FOREIGN, OPEN] = [P("PAGE", 8788), P("HTTPS", 8789), P("TEST", 8797), P("FOREIGN", 8798), P("OPEN", 8799)];
const SITE = process.env.WCX_SITE ? resolve(process.env.WCX_SITE) : null;
const TYPES = { ".js": "text/javascript", ".mjs": "text/javascript", ".html": "text/html", ".wasm": "application/wasm", ".css": "text/css", ".json": "application/json", ".webmanifest": "application/manifest+json", ".png": "image/png", ".svg": "image/svg+xml", ".ttf": "font/ttf" };

function page(q, r) {
    const path = new URL(q.url, "http://x").pathname;
    const file = { "/wcx-test.html": "test-page.html", "/client.js": "client.js", "/connector.mjs": "../../app/src/wasmJsMain/resources/connector.mjs" }[path];
    let full = file ? join(here, file) : null;
    if (!full && SITE) { const f = resolve(SITE, "." + (path === "/" ? "/index.html" : decodeURIComponent(path))); if (f.startsWith(SITE + "/") && existsSync(f) && statSync(f).isFile()) full = f; }
    if (!full) { r.writeHead(404); return r.end("not found"); }
    r.writeHead(200, { "content-type": TYPES[extname(full)] || "application/octet-stream", "cache-control": "no-store" });
    r.end(readFileSync(full));
}
listen(() => http.createServer(page), PAGE);
const tls = { key: readFileSync(join(certs, "key.pem")), cert: readFileSync(join(certs, "cert.pem")) };
listen(() => https.createServer(tls, page), HTTPS, ["127.0.0.1"]);

// The bytes of /big: deterministic, not constant, so a hash catches a misplaced chunk.
const BLOCK = Buffer.from(Array.from({ length: 65536 }, (_, i) => (i * 31 + (i >> 8)) & 255));

function testServer(q, r) {
    const u = new URL(q.url, "http://x"), id = Math.random().toString(36).slice(2, 7);
    log(`${TEST} ${id} ${q.method} ${q.headers.host}${u.pathname}${u.search} origin=${q.headers.origin || "-"} cookie=${q.headers.cookie || "-"} auth=${q.headers.authorization ? "yes" : "-"}`);
    let sent = 0;
    q.socket.once("close", () => log(`${TEST} ${id} connection closed after ${sent} bytes, response finished=${r.writableFinished}`));
    if (u.pathname === "/cookie") {
        r.writeHead(200, { "content-type": "application/json", "set-cookie": "wcx=secret-cookie; Path=/; SameSite=None" });
        return r.end(JSON.stringify({ cookieReceived: q.headers.cookie || null }));
    }
    if (u.pathname === "/echo") {
        const hash = createHash("sha256"); let length = 0;
        q.on("data", (d) => { hash.update(d); length += d.length; });
        return q.on("end", () => { r.writeHead(200, { "content-type": "application/json" }); r.end(JSON.stringify({ method: q.method, headers: q.headers, length, sha256: hash.digest("hex") })); });
    }
    if (u.pathname === "/redirect") {
        r.writeHead(Number(u.searchParams.get("code") || 302), { location: u.searchParams.get("to") });
        return r.end();
    }
    if (u.pathname === "/big") {
        const total = Number(u.searchParams.get("mb") || 5) * 1024 * 1024, hash = createHash("sha256");
        r.writeHead(200, { "content-type": "application/octet-stream", "content-length": total });
        const pump = () => {
            while (sent < total) { const n = Math.min(BLOCK.length, total - sent), b = n === BLOCK.length ? BLOCK : BLOCK.subarray(0, n); sent += n; hash.update(b); if (!r.write(b)) return r.once("drain", pump); }
            r.end(); log(`${TEST} ${id} big sent ${sent} bytes sha256 ${hash.digest("hex")}`);
        };
        return pump();
    }
    if (u.pathname === "/slow") {
        const seconds = Number(u.searchParams.get("seconds") || 10), kb = Number(u.searchParams.get("kb") || 16), started = Date.now();
        r.writeHead(200, { "content-type": "application/octet-stream" });
        const t = setInterval(() => {
            if (r.destroyed) return clearInterval(t);
            r.write(Buffer.alloc(kb * 1024, 1)); sent += kb * 1024;
            if (Date.now() - started >= seconds * 1000) { clearInterval(t); r.end(); log(`${TEST} ${id} slow done ${sent} bytes`); }
        }, 2000);
        return;
    }
    if (u.pathname === "/late") { // answers only after N seconds: nothing on the wire meanwhile
        const t = setTimeout(() => { r.writeHead(200, { "content-type": "text/plain" }); r.end("late answer"); sent = 11; }, Number(u.searchParams.get("seconds") || 45) * 1000);
        return q.socket.once("close", () => clearTimeout(t));
    }
    r.writeHead(404); r.end();
}
listen(() => http.createServer(testServer), TEST);
// It also stands in as the proxy the Firefox profile sends *.supabase.co to: such a request is
// logged as "PROXY ..." (counted by F8) and refused.
listen(() => http.createServer((q, r) => {
    if (/^https?:/.test(q.url)) { log(`PROXY ${q.method} ${q.url}`); r.writeHead(403); return r.end(); }
    r.writeHead(200, { "content-type": "text/html" }); r.end("<!doctype html><meta charset=utf-8><title>foreign</title><p>foreign page");
}).on("connect", (q, socket) => { log(`PROXY CONNECT ${q.url}`); socket.destroy(); }), FOREIGN);
listen(() => http.createServer((q, r) => {
    if (q.method === "OPTIONS") { // lets any preflight through, to see what the real request would carry
        log(`8799 GOT OPTIONS ${q.url} asks for headers: ${q.headers["access-control-request-headers"] || "-"}`);
        r.writeHead(204, { "access-control-allow-origin": "*", "access-control-allow-methods": "*", "access-control-allow-headers": q.headers["access-control-request-headers"] || "*" });
        return r.end();
    }
    log(`8799 GOT ${q.method} ${q.url} headers=${JSON.stringify(Object.keys(q.headers))} origin=${q.headers.origin || "-"} auth=${q.headers.authorization ? "yes" : "-"} cookie=${q.headers.cookie || "-"}`);
    r.writeHead(200, { "access-control-allow-origin": "*", "content-type": "text/plain" }); r.end("8799 secret answer");
}), OPEN);
log("listening");
