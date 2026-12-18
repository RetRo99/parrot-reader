// The Parrot Connector checks in Firefox, one command. Node 22+, Docker (OrbStack), release
// Firefox in /Applications; nothing to install. The extension is loaded as a temporary add-on
// (WebDriver BiDi webExtension.install) into a scratch profile under build/wcf.
//   node web/connector/checks/ff-run.mjs            build, start everything, run F1..F5, stop everything
//   node web/connector/checks/ff-run.mjs up         only start (state in build/wcf/state.json)
//   node web/connector/checks/ff-run.mjs F1 F3      run those checks against what "up" started
//   node web/connector/checks/ff-run.mjs firefox    restart only Firefox (extension rebuilt)
//   node web/connector/checks/ff-run.mjs down       stop what "up" started
// Prints one "PASS Fn ..." or "FAIL Fn ..." line per check; details go to build/wcf/<check>.log.
// Starts: serve.mjs (page 8783, test server 8784, https page 8785, foreign page 8787), container
// wcf-storyteller (stock Storyteller on 8786) and headless Firefox (BiDi on 9352).
// WCF_SITE=<folder> also serves the built web app on 8783 (F6). Passwords stay in build/wcf/st.
import { spawn, execFileSync } from "node:child_process";
import { openSync, existsSync, mkdirSync, readFileSync, writeFileSync, rmSync, appendFileSync, readdirSync } from "node:fs";
import { join, resolve } from "node:path";
import { bidi, sleep } from "./bidi.mjs";
import { writeFirefoxChecksBuild } from "../build.mjs";
import { startStoryteller } from "./storyteller.mjs";

const here = new URL(".", import.meta.url).pathname;
const root = resolve(here, "../../..");
const B = join(root, "build/wcf");
const STATE = join(B, "state.json");
const BIDI = 9352, PAGE = 8783, TEST = 8784, HTTPS = 8785, ST = 8786, FOREIGN = 8787;
const PORTS = [PAGE, TEST, HTTPS, ST, FOREIGN, BIDI];
const FIREFOX = "/Applications/Firefox.app/Contents/MacOS/firefox";
const DOCKER_ENV = { ...process.env, PATH: "/Applications/OrbStack.app/Contents/MacOS/xbin:/opt/homebrew/bin:" + process.env.PATH, DOCKER_HOST: `unix://${process.env.HOME}/.orbstack/run/docker.sock` };
const docker = (...a) => execFileSync("docker", a, { env: DOCKER_ENV, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
const ORDER = ["F1", "F3", "F5", "F2", "F4"];

async function waitFor(what, test, seconds) {
    for (let i = 0; i < seconds * 2; i++) { try { if (await test()) return; } catch (_) {} await sleep(500); }
    throw new Error("timed out waiting for " + what);
}

function certs() {
    const c = join(B, "certs");
    if (!existsSync(join(c, "cert.pem"))) {
        mkdirSync(c, { recursive: true });
        execFileSync("openssl", ["req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", join(c, "key.pem"), "-out", join(c, "cert.pem"), "-days", "30", "-subj", "/CN=parrot.test", "-addext", "subjectAltName=DNS:parrot.test"], { stdio: "ignore" });
    }
    return c;
}

const lanAddress = () => { for (const i of ["en0", "en1"]) { try { const a = execFileSync("ipconfig", ["getifaddr", i], { encoding: "utf8" }).trim(); if (a) return a; } catch (_) {} } return null; };

async function up() {
    mkdirSync(B, { recursive: true });
    execFileSync("node", [join(here, "../build.mjs")], { stdio: "ignore" });
    const state = { lan: lanAddress() };
    writeFileSync(join(B, "serve.log"), "");
    const env = { ...process.env, WCX_PAGE: PAGE, WCX_HTTPS: HTTPS, WCX_TEST: TEST, WCX_FOREIGN: FOREIGN, WCX_OPEN: 0, ...(process.env.WCF_SITE ? { WCX_SITE: process.env.WCF_SITE } : {}) };
    const serve = spawn("node", [join(here, "serve.mjs"), certs(), join(B, "serve.log")], { detached: true, stdio: "ignore", env });
    serve.unref(); state.servePid = serve.pid;
    writeFileSync(STATE, JSON.stringify(state));
    await waitFor("the test servers", async () => readFileSync(join(B, "serve.log"), "utf8").includes("listening"), 10);
    if (!process.env.WCF_REUSE_ST || !existsSync(join(B, "st/book.txt"))) await startStoryteller({ B, root, name: "wcf-storyteller", port: ST, docker, waitFor });
    await firefox(state);
    writeFileSync(STATE, JSON.stringify(state));
    return state;
}

// The servers the checks treat as approved, granted in the checks build. http://127.0.0.1:8784
// (the same test server under another origin) stays unapproved.
export const approvedHosts = (lan) => [`http://localhost:${TEST}`, `http://localhost:${ST}`, `http://127.0.0.1:${ST}`, `http://${lan}:${ST}`, `http://nas.home:${ST}`];

async function firefox(state) {
    const ext = writeFirefoxChecksBuild(approvedHosts(state.lan));
    const profile = join(B, "profile-" + Date.now());
    mkdirSync(profile, { recursive: true });
    // *.supabase.co goes to the foreign page server, which logs it as PROXY and refuses (F8).
    const pac = `function FindProxyForURL(u, h) { return h == "supabase.co" || dnsDomainIs(h, ".supabase.co") ? "PROXY 127.0.0.1:${FOREIGN}" : "DIRECT"; }`;
    writeFileSync(join(profile, "user.js"), [
        `user_pref("media.volume_scale", "0.0");`,
        `user_pref("network.dns.localDomains", "parrot.test,nas.home");`,
        `user_pref("network.proxy.type", 2);`,
        `user_pref("network.proxy.autoconfig_url", ${JSON.stringify("data:text/plain," + encodeURIComponent(pac))});`,
        `user_pref("devtools.console.stdout.content", true);`,
        `user_pref("devtools.console.stdout.chrome", true);`,
        ...(process.env.WCF_PREFS ? process.env.WCF_PREFS.split(";").filter(Boolean).map((p) => `user_pref(${p});`) : []),
    ].join("\n") + "\n");
    const out = join(B, "firefox.log");
    const p = spawn(FIREFOX, ["--headless", "--no-remote", "--profile", profile, "--remote-debugging-port", String(BIDI), "--remote-allow-system-access", "about:blank"],
        { detached: true, stdio: ["ignore", openSync(out, "a"), openSync(out, "a")], env: { ...process.env, MOZ_HEADLESS_WIDTH: "1024", MOZ_HEADLESS_HEIGHT: "768" } });
    p.unref(); state.firefoxPid = p.pid; state.profile = profile;
    await waitFor("Firefox's BiDi port", async () => { const b = await bidi(BIDI); await b.close(); return true; }, 30);
    const b = await bidi(BIDI);
    state.extension = (await b.send("webExtension.install", { extensionData: { type: "path", path: ext } })).extension;
    await b.close();
    appendFileSync(out, `${new Date().toISOString()} started pid ${p.pid}, extension ${state.extension}\n`);
}

async function down() {
    const state = existsSync(STATE) ? JSON.parse(readFileSync(STATE, "utf8")) : {};
    try { const b = await bidi(BIDI); await b.send("browser.close"); } catch (_) {}
    await sleep(2000);
    for (const pid of [state.firefoxPid, state.servePid]) if (pid) { try { process.kill(pid); } catch (_) {} }
    try { docker("rm", "-f", "wcf-storyteller"); } catch (_) {}
    rmSync(STATE, { force: true });
    for (const d of readdirSync(B)) if (d.startsWith("profile-")) rmSync(join(B, d), { recursive: true, force: true });
    await sleep(1000);
    const left = await portsAnswering();
    console.log(left.length ? "STILL ANSWERING: " + left.join(" ") : `down: ports ${PORTS.join(" ")} silent on 127.0.0.1 and [::1]`);
}

export async function portsAnswering(ports = PORTS) {
    const net = await import("node:net");
    const left = [];
    for (const port of ports) for (const host of ["127.0.0.1", "::1"]) {
        const open = await new Promise((done) => { const s = net.connect({ port, host }); s.setTimeout(1500); s.on("connect", () => { s.destroy(); done(true); }); s.on("error", () => done(false)); s.on("timeout", () => { s.destroy(); done(false); }); });
        if (open) left.push(`${host}:${port}`);
    }
    return left;
}

async function check(name, state) {
    const file = join(B, name + ".log");
    writeFileSync(file, "");
    const b = await bidi(BIDI, { acceptInsecureCerts: true });
    const opened = [];
    const ctx = {
        b, state, B, root, docker, sleep, PAGE, TEST, HTTPS, ST, FOREIGN,
        log: (...a) => appendFileSync(file, a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ") + "\n"),
        pw: readFileSync(join(B, "st/password.txt"), "utf8").trim(),
        book: readFileSync(join(B, "st/book.txt"), "utf8").trim(),
        serveLog: () => readFileSync(join(B, "serve.log"), "utf8"),
        shots: join(root, "docs/manual-qa-evidence/2026-10-14/web-connector-firefox"),
        async open(url = `http://localhost:${PAGE}/wcx-test.html`) { const c = await b.open(url); opened.push(c); return c; },
        ev: (context, expr) => b.eval(context, expr),
        // The page's expression, or "TIMEOUT" after ms (a relay that does not answer never resolves).
        within: (context, expr, ms = 3000) => b.eval(context, `Promise.race([(async () => (${expr}))().catch((e) => ({ code: e.code, message: e.message })), new Promise((r) => setTimeout(() => r("TIMEOUT"), ${ms}))])`),
        // The checks build's background: when it started, and every fetch Port's address.
        debug: (context) => b.eval(context, `new Promise((done) => relayRuntime.sendMessage("", { t: "x-debug" }, done))`),
    };
    const mod = await import(join(here, readdirSync(here).find((f) => f.startsWith(name.toLowerCase() + "-"))));
    let result;
    try { result = await mod.default(ctx); } catch (e) { result = { pass: false, summary: "threw: " + (e.stack || e).toString().split("\n").slice(0, 3).join(" | ") }; }
    for (const c of opened) { try { await b.send("browsingContext.close", { context: c }); } catch (_) {} }
    await b.close();
    const hide = (s) => s.replaceAll(ctx.pw, "<pw>");
    writeFileSync(file, hide(readFileSync(file, "utf8")));
    console.log(`${result.pass ? "PASS" : "FAIL"} ${name.padEnd(4)} ${hide(result.summary)}`);
    return result.pass;
}

if (import.meta.url === `file://${process.argv[1]}`) {
    const args = process.argv.slice(2);
    if (args[0] === "up") { console.log(JSON.stringify(await up())); process.exit(0); }
    if (args[0] === "firefox") {
        const st = JSON.parse(readFileSync(STATE, "utf8"));
        try { const b = await bidi(BIDI); await b.send("browser.close"); } catch (_) {}
        await sleep(2000);
        try { process.kill(st.firefoxPid); } catch (_) {}
        if (st.profile) rmSync(st.profile, { recursive: true, force: true });
        await firefox(st); writeFileSync(STATE, JSON.stringify(st)); console.log("firefox restarted"); process.exit(0);
    }
    if (args[0] === "down") { await down(); process.exit(0); }
    const all = args.length === 0;
    try {
        const state = all ? await up() : JSON.parse(readFileSync(STATE, "utf8"));
        let failed = 0;
        for (const name of all ? ORDER : args) if (!(await check(name, state))) failed++;
        console.log(failed ? `${failed} check(s) FAILED` : "all checks passed");
        process.exitCode = failed ? 1 : 0;
    } finally { if (all) await down(); }
    process.exit();
}
