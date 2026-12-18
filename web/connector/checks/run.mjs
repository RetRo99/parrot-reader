// All Parrot Connector checks, one command. Node 22+, Docker (OrbStack), Brave; nothing to install.
//   node web/connector/checks/run.mjs            build, start everything, run X1..X8, stop everything
//   node web/connector/checks/run.mjs up         only start (state in build/wcx/state.json)
//   node web/connector/checks/run.mjs X1 X3      run those checks against what "up" started
//   node web/connector/checks/run.mjs brave        restart only the browser (extension rebuilt)
//   node web/connector/checks/run.mjs down       stop what "up" started
// Prints one "PASS Xn ..." or "FAIL Xn ..." line per check; details go to build/wcx/<check>.log.
// Starts: serve.mjs (8788, 8789, 8797-8799), container wcx-storyteller (stock Storyteller on 8796,
// a throwaway admin, one test book) and headless Brave (DevTools 9353) with the dev build loaded.
// Passwords and tokens stay in build/wcx/st.
import { spawn, execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync, rmSync, appendFileSync, readdirSync } from "node:fs";
import { join, resolve } from "node:path";
import { connect, sleep } from "./cdp.mjs";
import { writeChecksBuild } from "../build.mjs";
import { startStoryteller } from "./storyteller.mjs";

const here = new URL(".", import.meta.url).pathname;
const root = resolve(here, "../../..");
const B = join(root, "build/wcx");
const STATE = join(B, "state.json");
const DT = 9353;
const BRAVE = "/Applications/Brave Browser.app/Contents/MacOS/Brave Browser";
const DOCKER_ENV = { ...process.env, PATH: "/Applications/OrbStack.app/Contents/MacOS/xbin:/opt/homebrew/bin:" + process.env.PATH, DOCKER_HOST: `unix://${process.env.HOME}/.orbstack/run/docker.sock` };
const docker = (...a) => execFileSync("docker", a, { env: DOCKER_ENV, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
const ORDER = ["X5", "X1", "X2", "X3", "X7", "X4", "X6", "X3down", "X8"];

async function waitFor(what, test, seconds) {
    for (let i = 0; i < seconds * 2; i++) { try { if (await test()) return; } catch (_) {} await sleep(500); }
    throw new Error("timed out waiting for " + what);
}

const storyteller = () => startStoryteller({ B, root, name: "wcx-storyteller", port: 8796, docker, waitFor });

function certs() {
    const c = join(B, "certs");
    if (!existsSync(join(c, "cert.pem"))) {
        mkdirSync(c, { recursive: true });
        execFileSync("openssl", ["req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", join(c, "key.pem"), "-out", join(c, "cert.pem"), "-days", "30", "-subj", "/CN=parrot.test", "-addext", "subjectAltName=DNS:parrot.test"], { stdio: "ignore" });
    }
    return execFileSync("sh", ["-c", `openssl x509 -in "${join(c, "cert.pem")}" -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64`], { encoding: "utf8" }).trim();
}

const lanAddress = () => { for (const i of ["en0", "en1"]) { try { const a = execFileSync("ipconfig", ["getifaddr", i], { encoding: "utf8" }).trim(); if (a) return a; } catch (_) {} } return null; };

async function up() {
    mkdirSync(B, { recursive: true });
    execFileSync("node", [join(here, "../build.mjs")], { stdio: "ignore" });
    const spki = certs();
    const state = { lan: lanAddress() };
    writeFileSync(join(B, "serve.log"), "");
    const serve = spawn("node", [join(here, "serve.mjs"), join(B, "certs"), join(B, "serve.log")], { detached: true, stdio: "ignore" });
    serve.unref(); state.servePid = serve.pid;
    writeFileSync(STATE, JSON.stringify(state));
    await waitFor("the test servers", async () => readFileSync(join(B, "serve.log"), "utf8").includes("listening"), 10);
    if (!process.env.WCX_REUSE_ST || !existsSync(join(B, "st/book.txt"))) await storyteller();
    await brave(state, spki);
    writeFileSync(STATE, JSON.stringify(state));
    return state;
}

async function brave(state, spki) {
    // The test servers the checks treat as approved. 127.0.0.1:8799 stays unapproved.
    const ext = writeChecksBuild(["http://localhost:8796", "http://127.0.0.1:8796", `http://${state.lan}:8796`, "http://nas.home:8796", "http://localhost:8797", "http://127.0.0.1:8797"]);
    const profile = join(B, "profile-" + Date.now());
    const netlog = join(B, "netlog.json");
    const p = spawn(BRAVE, ["--headless=new", `--remote-debugging-port=${DT}`, `--user-data-dir=${profile}`, `--log-net-log=${netlog}`,
        `--load-extension=${ext}`, `--disable-extensions-except=${ext}`, `--ignore-certificate-errors-spki-list=${spki}`,
        "--host-resolver-rules=" + ["supabase.co", "google.com", "googleapis.com", "gstatic.com", "googleusercontent.com"].map((n) => `MAP *.${n} ~NOTFOUND`).concat([`MAP parrot.test 127.0.0.1`, `MAP nas.home ${state.lan}`]).join(", "),
        // The https test page counts as public internet, as a hosted Parrot would.
        "--ip-address-space-overrides=127.0.0.1:8789=public",
        "--window-size=1024,768", "--no-first-run", "--disable-brave-update", "about:blank"], { detached: true, stdio: "ignore" });
    p.unref(); state.bravePid = p.pid; state.profile = profile; state.netlog = netlog;
    await waitFor("Brave DevTools", async () => (await fetch(`http://127.0.0.1:${DT}/json/version`)).ok, 20);
    const cdp = await connect(DT);
    await waitFor("the extension's service worker", async () => (await cdp.targets()).some((t) => t.type === "service_worker" && t.url.startsWith("chrome-extension://epmokadgabaicjcelbbmhohndpjfecgk/")), 20);
    cdp.close();
}

async function down() {
    const state = existsSync(STATE) ? JSON.parse(readFileSync(STATE, "utf8")) : {};
    try { const cdp = await connect(DT); await cdp.send("Browser.close"); cdp.close(); } catch (_) {}
    await sleep(1500);
    for (const pid of [state.bravePid, state.servePid]) if (pid) { try { process.kill(pid); } catch (_) {} }
    try { docker("rm", "-f", "wcx-storyteller"); } catch (_) {}
    rmSync(STATE, { force: true });
    for (const d of readdirSync(B)) if (d.startsWith("profile-")) rmSync(join(B, d), { recursive: true, force: true });
    await sleep(1000);
    const left = [];
    for (const port of [8788, 8789, 8796, 8797, 8798, 8799, DT]) for (const h of ["127.0.0.1", "[::1]"]) {
        try { await fetch(`http://${h}:${port}/json`, { signal: AbortSignal.timeout(1500) }); left.push(`${h}:${port}`); } catch (e) { if (e.cause?.code !== "ECONNREFUSED" && e.name !== "TimeoutError") left.push(`${h}:${port} (${e.cause?.code || e.name})`); }
    }
    console.log(left.length ? "STILL ANSWERING: " + left.join(" ") : "down: ports 8788 8789 8796-8799 9353 silent on 127.0.0.1 and [::1]");
}

async function check(name, state) {
    const file = join(B, name + ".log");
    writeFileSync(file, "");
    const cdp = await connect(DT);
    const ctx = {
        cdp, state, B, root, docker, sleep,
        log: (...a) => appendFileSync(file, a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ") + "\n"),
        pw: readFileSync(join(B, "st/password.txt"), "utf8").trim(),
        book: readFileSync(join(B, "st/book.txt"), "utf8").trim(),
        serveLog: () => readFileSync(join(B, "serve.log"), "utf8"),
        ID: "epmokadgabaicjcelbbmhohndpjfecgk",
        shots: join(root, "docs/manual-qa-evidence/2026-10-14/web-connector-chromium"),
        openTest: (url = "http://localhost:8788/wcx-test.html") => cdp.open(url),
    };
    const mod = await import(join(here, readdirSync(here).find((f) => f.startsWith(name.toLowerCase() + "-"))));
    let result;
    try { result = await mod.default(ctx); } catch (e) { result = { pass: false, summary: "threw: " + (e.stack || e).toString().split("\n").slice(0, 3).join(" | ") }; }
    cdp.close();
    // Passwords and tokens never reach a log or the screen.
    const hide = (s) => s.replaceAll(ctx.pw, "<pw>");
    writeFileSync(file, hide(readFileSync(file, "utf8")));
    console.log(`${result.pass ? "PASS" : "FAIL"} ${name.padEnd(6)} ${hide(result.summary)}`);
    return result.pass;
}

const args = process.argv.slice(2);
if (args[0] === "up") { console.log(JSON.stringify(await up())); process.exit(0); }
if (args[0] === "brave") { // a fresh browser with the extension rebuilt, the rest left running
    const st = JSON.parse(readFileSync(STATE, "utf8"));
    try { process.kill(st.bravePid); } catch (_) {}
    await sleep(2000);
    await brave(st, certs()); writeFileSync(STATE, JSON.stringify(st)); console.log("brave restarted"); process.exit(0);
}
if (args[0] === "down") { await down(); process.exit(0); }
const all = args.length === 0;
let state;
try {
    state = all ? await up() : JSON.parse(readFileSync(STATE, "utf8"));
    let failed = 0;
    for (const name of all ? ORDER : args) if (!(await check(name, state))) failed++;
    console.log(failed ? `${failed} check(s) FAILED` : "all checks passed");
    process.exitCode = failed ? 1 : 0;
} finally { if (all) await down(); }
process.exit();
