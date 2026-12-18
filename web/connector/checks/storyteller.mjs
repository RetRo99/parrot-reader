// Stock Storyteller in a container for the connector checks (run.mjs: Chromium, ff-run.mjs:
// Firefox): a throwaway admin "tester", one test book uploaded with tus. Passwords and the token
// stay in <B>/st.
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, writeFileSync, rmSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { join } from "node:path";

const IMAGE = "registry.gitlab.com/storyteller-platform/storyteller:latest";

export async function startStoryteller({ B, root, name, port, docker, waitFor }) {
    const st = join(B, "st");
    try { docker("rm", "-f", name); } catch (_) {}
    rmSync(st, { recursive: true, force: true });
    mkdirSync(join(st, "data"), { recursive: true }); mkdirSync(join(st, "config"), { recursive: true });
    const pw = randomBytes(12).toString("base64url");
    writeFileSync(join(st, "password.txt"), pw + "\n", { mode: 0o600 });
    writeFileSync(join(st, "config/STORYTELLER_ADMIN_CREDENTIALS.txt"), `username: tester\nemail: tester@example.test\nfull name: Throwaway Tester\npassword: ${pw}\n`, { mode: 0o600 });
    docker("run", "-d", "--name", name, "-p", `${port}:8001`, "-v", `${join(st, "data")}:/data`, "-e", "STORYTELLER_SECRET_KEY=" + randomBytes(32).toString("base64"), IMAGE);
    await waitFor("Storyteller", async () => (await fetch(`http://127.0.0.1:${port}/init`)).status < 500, 180);
    execFileSync("python3", ["-I", join(root, "scripts/storyteller/create-admin.py")], { env: { ...process.env, STORYTELLER_URL: `http://127.0.0.1:${port}`, STORYTELLER_CONFIG_DIR: join(st, "config") }, stdio: ["ignore", "pipe", "pipe"] });
    const tok = await (await fetch(`http://127.0.0.1:${port}/api/v2/token`, { method: "POST", body: new URLSearchParams({ usernameOrEmail: "tester", password: pw }) })).json();
    writeFileSync(join(st, "token.txt"), tok.access_token + "\n", { mode: 0o600 });
    const auth = { Authorization: "Bearer " + tok.access_token };
    // One plain book, uploaded with tus as Storyteller's own client does.
    execFileSync("python3", ["-I", join(root, "web/tools/make-test-books.py"), join(B, "books")], { stdio: "ignore" });
    const epub = readFileSync(join(B, "books/cover-red.epub"));
    const meta = (o) => Object.entries(o).map(([k, v]) => k + " " + Buffer.from(v).toString("base64")).join(",");
    const created = await fetch(`http://127.0.0.1:${port}/api/v2/books/upload`, { method: "POST", headers: { ...auth, "Tus-Resumable": "1.0.0", "Upload-Length": String(epub.length),
        "Upload-Metadata": meta({ bookUuid: crypto.randomUUID(), filename: "cover-red.epub", filetype: "application/epub+zip" }) } });
    const loc = new URL(created.headers.get("location"), `http://127.0.0.1:${port}`);
    const patched = await fetch(`http://127.0.0.1:${port}` + loc.pathname, { method: "PATCH", headers: { ...auth, "Tus-Resumable": "1.0.0", "Upload-Offset": "0", "Content-Type": "application/offset+octet-stream" }, body: epub });
    if (patched.status !== 204) throw new Error("book upload: " + patched.status + " " + await patched.text());
    let book = null;
    await waitFor("the book in Storyteller", async () => {
        const books = await (await fetch(`http://127.0.0.1:${port}/api/v2/books`, { headers: auth })).json();
        book = books[0]?.uuid || books[0]?.id; return book && (await fetch(`http://127.0.0.1:${port}/api/v2/books/${book}/cover`, { headers: auth })).status === 200;
    }, 120);
    writeFileSync(join(st, "book.txt"), book + "\n");
}
