// The web's own notice for a user's server or catalogue the browser could not get an answer from
// (see docs/web-server-downloads-plan.txt). The shared screens keep their own texts; this one
// says why, in the owner's words. Ktor's engine on the web reports every failed request here
// (Platform.wasmJs.kt in lib/network). Which words depends on Parrot Connector (connector.mjs).
import { installConnector, STORES } from "./connector.mjs";

export const MESSAGE = "Parrot could not reach this server from your browser. It may be off, or it may not allow web pages from other addresses. The Parrot app on Android and iPhone does not have this limit. If you run the server yourself, a proxy in front of it can give this page permission.";

// What fetch says when it gets no answer the page may read (a refused permission looks the same as
// a server that is off): Chromium, Firefox, Safari. Ktor wraps Chromium's as "Fail to fetch".
// The texts for Parrot Connector (docs/web-connector-app-plan.txt), by connector.mjs noticeKind.
export const GET_CONNECTOR = "Parrot could not reach this server from your browser. It may be off, or it may not allow web pages from other addresses. Parrot Connector, a small browser extension, lets Parrot reach your own servers. The Parrot app on Android and iPhone does not need it.";
export const DENIED = "Parrot Connector was not allowed to reach this server. Parrot will ask again the next time you open it.";
export const APPROVED_UNREACHABLE = "Parrot could not reach this server. Check that it is on and that the address is right.";
export const CONNECTOR_LINK = "Get Parrot Connector";
export const CLOSE = "Close";
// A Google sign-in that did not complete (web/app Main.kt).
export const GOOGLE_RETURN_FAILED = "Sign-in with Google did not complete. Please try again.";
// A Google sign-in for a new account that the server refused because sign-up is closed (parrot_cloud_signup_closed).
export const SIGN_UP_CLOSED = "Parrot Cloud is not taking new accounts right now. Please try again later.";

// The words above are the English ones; the app hands its own, from the shared strings
// (web_server_notice_* in strings.xml, Main.kt), so they are translated with the rest.
export const SAVE_FAILED = "Couldn't save securely. Your last change may be lost when you close Parrot.";
const ENGLISH = { saveFailed: SAVE_FAILED, unreachable: MESSAGE, getConnector: GET_CONNECTOR, denied: DENIED,
    approved: APPROVED_UNREACHABLE, link: CONNECTOR_LINK, close: CLOSE,
    googleFailed: GOOGLE_RETURN_FAILED, signUpClosed: SIGN_UP_CLOSED };
let words = ENGLISH;

/** The notice's words (and link) for a connector.mjs noticeKind. */
export function noticeFor(kind, texts = words) {
    // The listing addresses are in connector.mjs STORES.
    const store = { "get-connector": "chrome", "get-connector-edge": "edge", "get-connector-firefox": "firefox" }[kind];
    if (store) return { text: texts.getConnector, link: { text: texts.link, href: STORES[store].url } };
    if (kind === "denied") return { text: texts.denied };
    if (kind === "approved") return { text: texts.approved };
    return { text: texts.unreachable };
}

// The shared Kotlin classifier keeps the same list (base NetworkFailureClassifier.kt, BROWSER_FETCH_FAILURES).
export const NO_ANSWER = ["failed to fetch", "fail to fetch", "networkerror when attempting to fetch resource", "load failed"];
const SHOWN_MS = 15000;

/** True when a failed request should show the notice. */
export function isNoAnswer({ failure = "", url = "", accept = "", cloud = false } = {}) {
    const text = String(failure).toLowerCase();
    if (!NO_ANSWER.some((words) => text.includes(words))) return false;
    // Covers: every Gutenberg cover fails this way, a notice per cover would be noise.
    if (String(accept).toLowerCase().startsWith("image/")) return false;
    // KOReader sync (QA-BUG-0318): its screen and its sync status say it in their own words.
    if (String(accept).toLowerCase().includes("vnd.koreader")) return false;
    // Parrot Cloud is not the user's server (its requests carry an apikey header).
    if (cloud) return false;
    try {
        const host = new URL(url).hostname;
        // Readwise's own screen says "No internet connection" (feature/saved readwise).
        if (host.endsWith(".supabase.co") || host === "readwise.io") return false;
    } catch {}
    return true;
}

// A browser sends a request without a preflight only when Accept is at most 128 bytes; Parrot's OPDS
// client sends about 225 (shared OPDS_ACCEPT_MEDIA_TYPES), which servers like Gutenberg refuse. Keep
// the leading media types, in order, until the value fits; "" when not even the first one does.
const ACCEPT_MAX = 128;
export function shortAccept(accept = "") {
    if (accept.length <= ACCEPT_MAX) return accept;
    let kept = "";
    for (const type of accept.split(",").map((t) => t.trim()).filter(Boolean)) {
        const next = kept ? `${kept}, ${type}` : type;
        if (next.length > ACCEPT_MAX) break;
        kept = next;
    }
    return kept;
}

// A sign-in's failure is shown by the sign-in screen itself, in these words (the engine's failure
// carries them): no notice for it as well. Storyteller POST /api/v2/token[/app], Audiobookshelf POST /login.
export function isSignIn({ method = "", url = "" } = {}) {
    if (String(method).toUpperCase() !== "POST") return false;
    try {
        return /\/(api\/v2\/token(\/app)?|login)\/?$/.test(new URL(url).pathname);
    } catch {
        return false;
    }
}

const WAIT_MS = 1000; // a sign-in sends other requests first; its own failure follows within this
let shownAt = -Infinity;
let pending = null;
let latest = null;

// A bar at the top of the page, in the page's flow (index.html: body is a column), so the app
// below it gets smaller instead of being covered. Compose sizes its canvas on the window's resize
// event only, so one is sent whenever the bar comes or goes.
const relayout = () => globalThis.dispatchEvent(new Event("resize"));
function remove(box) {
    if (!box.isConnected) return;
    box.remove();
    relayout();
}

function show(doc, notice) {
    const now = Date.now();
    const shown = doc.getElementById("parrot-server-notice");
    if (now - shownAt < SHOWN_MS && shown?.dataset.text === notice.text) return;
    shownAt = now;
    const old = doc.getElementById("parrot-server-notice");
    if (old) old.remove();
    const box = doc.createElement("div");
    box.id = "parrot-server-notice";
    box.setAttribute("role", "alert");
    box.dataset.text = notice.text;
    box.style.cssText = "flex:none;box-sizing:border-box;width:100%;max-width:100vw;padding:12px 16px;" +
        "background:#2b2b2f;color:#fff;font:15px/1.45 system-ui,sans-serif;" +
        "display:flex;gap:12px;align-items:flex-start";
    const text = doc.createElement("div");
    text.textContent = notice.text;
    text.style.cssText = "flex:1;min-width:0"; // min-width 0: a long word wraps instead of pushing Close out of the window
    if (notice.link) {
        const a = doc.createElement("a");
        a.href = notice.link.href;
        a.target = "_blank";
        a.rel = "noopener";
        a.textContent = notice.link.text;
        a.style.cssText = "color:#9fd0ff;margin-left:6px;white-space:nowrap";
        text.append(" ", a);
    }
    const close = doc.createElement("button");
    close.type = "button";
    close.textContent = words.close;
    close.style.cssText = "flex:none;background:none;border:1px solid #fff8;border-radius:8px;color:#fff;font:inherit;padding:4px 10px;cursor:pointer";
    close.onclick = () => remove(box);
    box.append(text, close);
    doc.body.prepend(box);
    relayout();
    setTimeout(() => remove(box), SHOWN_MS);
}

/** The same notice bar, for the failed Google return. */
export function showGoogleReturnFailed() {
    show(document, { text: words.googleFailed });
}

/** The notice bar for a Google return the server refused because sign-up is closed. */
export function showGoogleSignUpClosed() {
    show(document, { text: words.signUpClosed });
}

/** texts: the app's words for the notice, as in ENGLISH; a missing one stays English. */
export function installServerNotice(texts = {}) {
    words = { ...ENGLISH, ...Object.fromEntries(Object.entries(texts).filter(([, text]) => text)) };
    // sealed-settings.js: a credential write that failed after the screen reported success.
    globalThis.addEventListener("parrot-sealed-save-failed", () => show(document, { text: words.saveFailed }));
    const connector = installConnector();
    globalThis.parrotShortAccept = shortAccept;
    globalThis.parrotServerNotice = (failure, url, accept, cloud, method) => {
        if (!isNoAnswer({ failure, url, accept, cloud })) return null;
        const notice = noticeFor(connector.noticeKind(url));
        const log = (globalThis.parrotServerNotice.log ||= []); // for the checks
        if (isSignIn({ method, url })) {
            clearTimeout(pending);
            pending = null;
            const shown = document.getElementById("parrot-server-notice");
            if (shown) remove(shown); // the screen now shows the same words
            log.push({ url, at: Date.now(), shown: false });
        } else {
            log.push({ url, at: Date.now(), shown: true, text: notice.text });
            latest = notice; // the newest failure's words
            if (pending === null) pending = setTimeout(() => { pending = null; show(document, latest); }, WAIT_MS);
        }
        return notice.text; // the failure carries the same words, for a screen that shows its message
    };
}
