// Builds Parrot Connector for Chromium browsers (Chrome, Edge, Brave) and Firefox. Node 22+, nothing to install.
//   node web/connector/build.mjs            -> build/connector/dev, build/connector/release and
//                                              build/connector/parrot-connector-<version>.zip;
//                                              build/connector/firefox-dev, firefox-release and
//                                              build/connector/parrot-connector-firefox-<version>.zip
// checks/run.mjs also calls writeChecksBuild: the dev build plus its test servers granted up front,
// because Chromium's own permission dialog cannot be answered in a headless browser.
// The manifests are written here and nowhere else.
import { appendFileSync, cpSync, mkdirSync, rmSync, writeFileSync, statSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { join, resolve } from "node:path";

// The hosted Parrot web app: the only page a release build lets use the extension.
// The owner's decision of 2026-10-14 (the apex only; no www or subdomain).
export const PARROT_WEB_ORIGIN = "https://parrotapp.dev";
export const VERSION = "0.1.0";
// Development only: fixes the extension id (epmokadgabaicjcelbbmhohndpjfecgk) for unpacked loads.
// The store assigns its own id; the private half of this key is not kept anywhere.
const DEV_KEY = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAgf4SDdYcmGutRAkASPx+iW5o2lu8wQAhycsWzTaXJ2mv+kBA0QmQl+rNZyVh4SzREsN/+vwkPLk3P1hBe0rC6y2sM5h5guWR8Mc3+f0OtC1xWI7DM7Wk7YCFGhkjoLkZBLCeWDFqho6P4A5YwhPqJjbOvbWxgsrCrd/bPQX5XPdlLE08yUnWAPP9lRRCWyHbBOHca1hoaxKoNJ3mvQ5LnoL0gLdPE2FRlp8jTPVe3oxdxGoB4/p2wC625alXbYEXMNQxXyQm49A77/1jz0vOytCUWH91uM83hu/UlgjIUGnSmgZkysHE0qsoQcieg/Pd+GQ7rpvNJLDbEJszzsAVvQIDAQAB";
// The owner's local web app (8765, and 8767 since 2026-10-19), then the test pages of web/connector/checks.
const DEV_PAGES = ["http://localhost:8765", "http://127.0.0.1:8765", "http://localhost:8767", "http://127.0.0.1:8767", "http://localhost:8788", "https://parrot.test:8789"];
// Firefox development builds also allow the test pages of the Firefox checks (ff-run.mjs).
const FIREFOX_DEV_PAGES = [...DEV_PAGES, "http://localhost:8783", "https://parrot.test:8785"];
// The add-on id AMO will know it by (the owner's domain).
export const FIREFOX_ID = "parrot-connector@parrotapp.dev";
const FILES = ["background.js", "common.js", "style.css", "approve.html", "approve.js", "options.html", "options.js", "icons"];
const FIREFOX_FILES = [...FILES, "relay.js"];

const here = new URL(".", import.meta.url).pathname;
const out = resolve(here, "../../build/connector");

function manifest(pages, dev, granted = []) {
    return {
        manifest_version: 3,
        name: dev ? "Parrot Connector (dev)" : "Parrot Connector",
        version: VERSION,
        description: "Lets the Parrot web app reach the book servers you approve, such as your own Storyteller.",
        ...(dev ? { key: DEV_KEY } : {}),
        icons: { 16: "icons/icon-16.png", 32: "icons/icon-32.png", 48: "icons/icon-48.png", 128: "icons/icon-128.png" },
        background: { service_worker: "background.js" },
        options_page: "options.html",
        permissions: [],
        host_permissions: granted,
        optional_host_permissions: ["http://*/*", "https://*/*"],
        externally_connectable: { matches: pages.map((p) => p + "/*") },
    };
}

// Firefox (Manifest V3): an event page instead of a service worker, and a content script (relay.js)
// on the Parrot pages instead of externally_connectable. optional_host_permissions needs Firefox 128.
// Firefox match patterns never match when they name a port (measured, Firefox 158): the content
// script matches the page's host and its include_globs name the exact pages. The approved origins
// are kept in storage (common.js PER_HOST).
function firefoxManifest(pages, dev, granted = [], scripts = ["common.js", "background.js"]) {
    const m = manifest(pages, dev, granted);
    delete m.key; delete m.externally_connectable; delete m.options_page;
    return {
        ...m,
        background: { scripts },
        host_permissions: [...new Set(granted.map((g) => { const u = new URL(g.replace(/\/\*$/, "/")); return `${u.protocol}//${u.hostname}/*`; }))],
        // AMO requires new add-ons to state their data collection: none.
        browser_specific_settings: { gecko: { id: FIREFOX_ID, strict_min_version: "128.0", data_collection_permissions: { required: ["none"] } } },
        options_ui: { page: "options.html", open_in_tab: true },
        permissions: ["storage"],
        // Firefox's default extension CSP adds upgrade-insecure-requests, which turned every fetch
        // to http://<home address> into https (measured, F5); localhost alone was spared.
        content_security_policy: { extension_pages: "script-src 'self'" },
        content_scripts: [{ matches: [...new Set(pages.map((p) => { const u = new URL(p); return `${u.protocol}//${u.hostname}/*`; }))], include_globs: pages.map((p) => p + "/*"),
            js: ["relay.js"], run_at: "document_start", all_frames: false }],
    };
}

// A release page must be https and never local: any local page could then reach the user's servers.
export function releaseOriginProblem(origin) {
    const u = new URL(origin);
    if (u.origin !== origin) return "not a bare origin: " + origin;
    if (u.protocol !== "https:") return "not https: " + origin;
    if (/^(localhost|.*\.localhost|127\.\d+\.\d+\.\d+|\[::1\]|0\.0\.0\.0)$/i.test(u.hostname)) return "local address: " + origin;
    return null;
}

function write(dir, m, files = FILES) {
    rmSync(dir, { recursive: true, force: true });
    mkdirSync(dir, { recursive: true });
    for (const f of files) cpSync(join(here, f), join(dir, f), { recursive: true });
    writeFileSync(join(dir, "manifest.json"), JSON.stringify(m, null, 2) + "\n");
}

// Checks build only: the address of every fetch Port's request, in the worker's globalThis.portLog
// (read over DevTools; lost when the worker restarts). The web app's routing check counts them (E7).
const PORT_LOG = `
globalThis.portLog = [];
chrome.runtime.onConnectExternal.addListener((port) => port.onMessage.addListener((m) => { if (m?.t === "req") globalThis.portLog.push(m.url); }));
`;

// pages: further page origins the checks build allows (a check on drive.mjs's 8766); the dev and release builds never get them.
export function writeChecksBuild(hosts, pages = []) {
    const dir = join(out, "checks");
    write(dir, manifest([...DEV_PAGES, ...pages], true, hosts.map((h) => h + "/*")));
    appendFileSync(join(dir, "background.js"), PORT_LOG);
    return dir;
}

// The Firefox checks build (ff-run.mjs): its test servers granted up front, and checks.js loaded
// first, which keeps every fetch Port's address and answers {t: "x-debug"} from a Parrot page with
// {startedAt, portLog} (when this background page started: a restart shows as a new time).
const FIREFOX_CHECKS = `globalThis.portLog = [];
const startedAt = Date.now();
chrome.runtime.onConnect.addListener((port) => port.onMessage.addListener((m) => { if (m?.t === "req") globalThis.portLog.push(m.url); }));
chrome.runtime.onMessage.addListener((m, sender, reply) => { if (m?.t === "x-debug" && sender.tab) { reply({ t: "x-debug", startedAt, portLog: globalThis.portLog }); return false; } });
`;

export function writeFirefoxChecksBuild(hosts) {
    const dir = join(out, "firefox-checks");
    write(dir, firefoxManifest(FIREFOX_DEV_PAGES, true, hosts.map((h) => h + "/*"), ["checks.js", "common.js", "background.js"]), FIREFOX_FILES);
    // The granted hosts' exact origins start out approved (stored once, at install).
    writeFileSync(join(dir, "checks.js"), FIREFOX_CHECKS + `chrome.runtime.onInstalled.addListener(() => chrome.storage.local.set({ approved: ${JSON.stringify(hosts)} }));\n`);
    return dir;
}

function zipOf(dir, name) {
    const zip = join(out, name);
    rmSync(zip, { force: true });
    execFileSync("zip", ["-q", "-r", "-X", zip, "."], { cwd: dir });
    return zip;
}

if (import.meta.url === `file://${process.argv[1]}`) {
    const problem = releaseOriginProblem(PARROT_WEB_ORIGIN);
    if (problem) { console.error("Release refused: " + problem); process.exit(1); }
    write(join(out, "dev"), manifest(DEV_PAGES, true));
    write(join(out, "release"), manifest([PARROT_WEB_ORIGIN], false));
    const zip = zipOf(join(out, "release"), `parrot-connector-${VERSION}.zip`);
    console.log(`dev     ${join(out, "dev")}\nrelease ${join(out, "release")}\nzip     ${zip} (${statSync(zip).size} bytes)`);
    write(join(out, "firefox-dev"), firefoxManifest(FIREFOX_DEV_PAGES, true), FIREFOX_FILES);
    write(join(out, "firefox-release"), firefoxManifest([PARROT_WEB_ORIGIN], false), FIREFOX_FILES);
    const xpi = zipOf(join(out, "firefox-release"), `parrot-connector-firefox-${VERSION}.zip`);
    console.log(`firefox dev     ${join(out, "firefox-dev")}\nfirefox release ${join(out, "firefox-release")}\nfirefox zip     ${xpi} (${statSync(xpi).size} bytes)`);
    if (PARROT_WEB_ORIGIN.endsWith(".invalid")) console.log("NOTE: PARROT_WEB_ORIGIN is still the placeholder " + PARROT_WEB_ORIGIN);
}
