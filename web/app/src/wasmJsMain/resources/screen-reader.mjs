// Screen-reader announcements. Compose draws on a canvas and its web semantics bridge (switched on
// in Main.kt) does not carry liveRegion, so the reader's events are spoken through two hidden
// live regions here: role=status (polite) for events, role=alert for errors.
// The events come from globalThis.parrotMedia (media-session.mjs), which reader-glue, speech-glue
// and narration-glue already report to; it is wrapped, not changed. Sync is reported from Kotlin
// (ScreenReader.kt). Plan: docs/web-screen-reader-plan.txt; check: web/tools/screen-reader-check.mjs.
// shortcut: the texts are English only; shared strings for them would be a shared change.

const text = (v) => !v ? "" : typeof v === "string" ? v : Array.isArray(v) ? text(v[0])
    : "name" in v ? text(v.name) : text(Object.values(v)[0]);

/**
 * Turns parrotMedia's calls into announcements. `say(text, urgent)` speaks; `pageLabel(locator)`
 * is the page as the reader shows it; `chapterTitle(file)` names a chapter the locator does not;
 * `later(fn)` runs fn once the reader has redrawn. Only the
 * last of a burst of page reports is spoken, and the same text not twice in a row. Wraps `media`
 * in place and returns it.
 */
export function wrapMedia(media, say, pageLabel, later, chapterTitle = () => "") {
    let chapter = null, pageGeneration = 0, lastPage = null, heading = "";
    const playing = { speech: false, narration: false };
    const NAME = { speech: "Read aloud", narration: "Narration" };
    const play = (kind, now, ended) => {
        if (playing[kind] === now && !ended) return;
        const was = playing[kind];
        playing[kind] = now;
        if (now) say(NAME[kind] + (kind === "speech" ? " started" : " playing"));
        else if (ended) { if (was) say("Listening stopped"); }
        else say(NAME[kind] + " paused");
    };
    const wrap = (name, before) => {
        const original = media[name];
        media[name] = function (...args) {
            try { before(...args); } catch (_) {} // an announcement must never break playback
            return original?.apply(this, args);
        };
    };
    wrap("book", (json) => { chapter = null; lastPage = null; const title = text(json?.metadata?.title); say(title ? "Opened " + title : "Book opened"); });
    wrap("page", (href, title, locator) => {
        const chapterKey = (href || "").split("#")[0];
        const changed = chapterKey !== chapter;
        chapter = chapterKey;
        const mine = ++pageGeneration;
        if (changed) heading = title || chapterTitle(chapterKey); // kept through a burst
        later(() => {
            if (mine !== pageGeneration) return;
            const said = [heading.replace(/[.\s]+$/, ""), pageLabel(locator)].filter(Boolean).join(". ");
            heading = "";
            if (said && said !== lastPage) say(said);
            lastPage = said;
        });
    });
    wrap("state", (kind, isPlaying) => { if (kind in playing) play(kind, !!isPlaying, false); });
    wrap("speech", (event) => {
        if (event === "start" || event === "sentence") play("speech", true, false);
        else if (event === "paused") play("speech", false, false);
        else if (event === "stopped") play("speech", false, true); // "chapterEnd": read-aloud goes on into the next chapter
        else if (event === "error") { playing.speech = false; say("Read aloud stopped: the browser's voice failed", true); }
    });
    wrap("clear", (kind) => { if (kind in playing) play(kind, false, true); });
    return media;
}

function region(role, live) {
    const el = document.createElement("div");
    el.setAttribute("role", role);
    el.setAttribute("aria-live", live);
    el.setAttribute("aria-atomic", "true");
    el.className = "parrot-announcer";
    // Visually hidden, still read (the usual "sr-only" rule).
    el.style.cssText = "position:absolute;width:1px;height:1px;margin:-1px;padding:0;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap;border:0";
    document.body.appendChild(el);
    return el;
}

let polite = null, urgent = null;

/**
 * Whether `text` is spoken now: not while the tab is hidden (nobody is looking, and a screen reader would read it
 * later out of turn), and not the same text again within a second (two paths announce one event).
 */
export function shouldAnnounce(text, now, last, visible) {
    if (!visible) return false;
    return !(last && last.text === text && now - last.at < 1000);
}
let lastSpoken = null;

/** Speaks `text` (urgent: an error, as an alert). Also kept in parrotScreenReader.log. */
export function announce(text, isUrgent = false) {
    if (!polite) return;
    const now = Date.now();
    if (!shouldAnnounce(text, now, lastSpoken, document.visibilityState !== "hidden")) return;
    lastSpoken = { text, at: now };
    const target = isUrgent ? urgent : polite;
    // The same text twice is a change a screen reader would miss: clear first, set on the next frame.
    target.textContent = "";
    setTimeout(() => { target.textContent = text; }, 50);
    globalThis.parrotScreenReader.log.push((isUrgent ? "! " : "") + text);
}

// The reader's footer as Compose's tree has it ("Page 3 of 12", the chapter's pages, as on the
// phones); without a footer, the place among the book's positions.
// shortcut: matches the English footer text; with translations, read it from Kotlin instead.
function shownPage(locator) {
    const footer = a11yRoot && [...a11yRoot.querySelectorAll("div")].map((el) => el.innerText?.trim())
        .find((t) => /^Page \d+ of \d+$/.test(t || ""));
    if (footer) return footer;
    const at = locator?.locations?.position, of = globalThis.parrotReader?.positions?.length ?? 0;
    return at > 0 && of > 0 ? `Position ${at} of ${of}` : "";
}

/** Wraps parrotMedia (installed by reader-glue.mjs before this runs). */
export function installParrotScreenReader() {
    globalThis.parrotScreenReader = { log: [], announce };
    // Made before anything is said: a screen reader may miss a region made and filled at once.
    polite = region("status", "polite"); urgent = region("alert", "assertive");
    installKeyboard();
    if (!globalThis.parrotMedia) { console.error("PARROTWEB screen reader: parrotMedia missing"); return; }
    wrapMedia(globalThis.parrotMedia, announce, shownPage, (fn) => setTimeout(fn, 600),
        (file) => (globalThis.parrotReader?.toc || []).find((e) => e.href.split("#")[0] === file)?.title || "");
}

// ---- Keyboard: focus on Compose's semantics elements --------------------------------------------
// Compose's bridge (cmp_a11y_root, in the viewport's shadow root) gives each node a role and a name
// and presses a node on a DOM click, but no element can take focus, so Tab moves only Compose's own
// focus, which a screen reader never hears. Here the pressable elements get tabindex: Tab, Shift+Tab
// and focus are the browser's (heard, and shown with an outline), Enter and Space click the element.
// Compose's own Tab handling is kept out so there is one focus, not two.

const PRESSABLE = new Set(["button", "tab", "checkbox", "switch", "radio", "menu"]);
let a11yRoot = null, shadow = null, lastFocused = null;
// Escape from a control or Compose's own text input, until the next key or click (refocus); the
// control pressed with Enter or Space and the tab stops then, and a panel it opened (enterPanel).
let escaped = false, pressed = null, intoPanel = null;
// The reader's panel (ReaderWindow.wasmJs.kt reports its place): { modal, box } in CSS px, and
// what had the keyboard when it opened, to go back to. keyed: the last input was a key.
let panel = null, opener = null, keyed = false;
// The panel header's pin (ReaderWindow.wasmJs.kt): its name and whether it is on; label "" when there is none.
let pin = { label: "", pressed: false }, pinMarked = null;

const inside = (el, box) => { const r = el.getBoundingClientRect(), x = r.x + r.width / 2, y = r.y + r.height / 2;
    return x >= box.left && x <= box.left + box.width && y >= box.top && y <= box.top + box.height; };
// Under 600 the panel is a modal drawer: Tab stays inside it (the page's bar is under it, and by place partly in it).
const stops = () => withCredentials(treeStops());
const treeStops = () => {
    const all = [...a11yRoot.querySelectorAll("[tabindex='0'], [contenteditable='true']")];
    if (!panel?.modal) return inLayer(all);
    const { el } = panelParts();
    return all.filter((stop) => el ? el.contains(stop) : inside(stop, panel.box));
};
// The sign-in forms' real inputs (credential-form.js) are outside the tree, under the canvas: each
// goes in by place, before the first stop below it or right of it on its row.
const isCredential = (el) => !!el?.matches?.("form.parrot-credentials input");
// A popup (inLayer below) or an inert page covers a page's inputs: they are no stops then, as the
// tree's stops under it are none (Tab stays in the popup, and cannot land under its scrim). A form in the
// popup itself (the app says so: credential-form.js popup) is its own, and stays.
const credentialsCovered = (input) => {
    const el = deepActive(), own = !!input.form?.dataset.popup;
    if (el && [...a11yRoot.children].slice(1).some((layer) => layer.contains(el))) return !own;
    return !own && !el?.closest("[inert]") && [...a11yRoot.querySelectorAll("[inert]")].some((page) => {
        const r = page.getBoundingClientRect();
        return inside(input, { left: r.left, top: r.top, width: r.width, height: r.height });
    });
};
function withCredentials(all) {
    const inputs = [...document.querySelectorAll("form.parrot-credentials input.placed:not(:disabled)")]
        .filter((input) => input.getBoundingClientRect().width > 0 && (!panel?.modal || inside(input, panel.box)) && !credentialsCovered(input));
    for (const input of inputs) {
        const r = input.getBoundingClientRect();
        const after = (stop) => { const q = stop.getBoundingClientRect(); return q.top > r.top + 4 || (Math.abs(q.top - r.top) <= 4 && q.left > r.left); };
        const i = all.findIndex((stop) => !isCredential(stop) && after(stop));
        all.splice(i < 0 ? all.length : i, 0, input);
    }
    return all;
}
// A popup (a popover, menu or dialog) is its own child of the tree's root, after the page: with the
// focus in one, Tab stays in it, as in a dialog. A popup the focus is not in (a tooltip) traps nothing.
// Under a modal one (a bottom sheet) Compose makes the page inert: its stops cannot take focus. The
// page stays inert a moment after a menu closes, with the focus given back to it: then all stops count.
const inLayer = (found) => {
    const el = deepActive(), layers = [...a11yRoot.children];
    const all = el?.closest("[inert]") ? found : found.filter((stop) => !stop.closest("[inert]"));
    // The focus in a popup's own sign-in input (outside the tree) is in the popup too: the last layer.
    const top = layers.length > 1 && el ? (el.form?.dataset?.popup ? layers[layers.length - 1] : layers.slice(1).find((layer) => layer.contains(el))) : null;
    return top ? all.filter((stop) => top.contains(stop)) : all;
};
/** The tree's element that is the panel (the one with its box), and its title. */
function panelParts() {
    if (!panel || !a11yRoot) return {};
    const b = panel.box, near = (r) => Math.abs(r.x - b.left) < 2 && Math.abs(r.y - b.top) < 2 && Math.abs(r.width - b.width) < 2 && Math.abs(r.height - b.height) < 2;
    const el = [...a11yRoot.querySelectorAll("div")].find((d) => near(d.getBoundingClientRect())) ?? null;
    // By place alone a title could be the page bar's, under the phone drawer: only the panel's own.
    const title = el?.querySelector("[role='heading']") ?? null;
    return { el, title };
}
/** The panel is complementary, the phone drawer a modal dialog, named by its title. */
let marked = null; // the element named as the panel, unnamed again when the panel goes (Compose reuses elements)
function markPanel() {
    const { el, title } = panelParts();
    if (el !== marked) unmarkPanel();
    if (!el) return;
    marked = el;
    // Only changes are written: each write is a change the tree's observer reacts to.
    const set = (name, value) => { if (value == null) el.removeAttribute(name); else if (el.getAttribute(name) !== value) el.setAttribute(name, value); };
    set("role", panel.modal ? "dialog" : "complementary");
    set("aria-modal", panel.modal ? "true" : null);
    const name = title?.textContent?.trim();
    if (name) set("aria-label", name);
    // The pin is a toggle button: aria-pressed, on the panel's own button of the pin's name only.
    const button = pin.label ? [...el.querySelectorAll("[role='button']")].find((b) => (b.getAttribute("aria-label") || b.textContent || "").trim() === pin.label) ?? null : null;
    if (button !== pinMarked) pinMarked?.removeAttribute("aria-pressed");
    pinMarked = button;
    if (button && button.getAttribute("aria-pressed") !== String(pin.pressed)) button.setAttribute("aria-pressed", String(pin.pressed));
}
function unmarkPanel() {
    for (const name of ["role", "aria-modal", "aria-label"]) marked?.removeAttribute(name);
    pinMarked?.removeAttribute("aria-pressed");
    marked = pinMarked = null;
}
function panelPlace(modal, left, top, width, height) {
    const was = panel;
    panel = width > 0 ? { modal, box: { left, top, width, height } } : null;
    if (panel) {
        if (!was) {
            const active = deepActive();
            opener = inTree(active) ? where(active) : document.activeElement;
        }
        markPanel();
    } else unmarkPanel();
    if (!panel && was && opener && keyed) {
        // Closing gives the keyboard back to what opened the panel.
        const back = opener;
        opener = null;
        requestAnimationFrame(() => {
            const el = back instanceof Element ? back : at(stops(), back);
            el?.focus?.();
        });
    } else if (!panel) opener = null;
}
const describe = (el) => el && (el.getAttribute("role") || "") + "|" + (el.getAttribute("aria-label") || el.textContent || "").trim();
// A sign-in form's input has the page's focus outside the viewport's shadow root.
const deepActive = () => shadow?.activeElement ?? (isCredential(document.activeElement) ? document.activeElement : null);
const inTree = (el) => !!el && !!a11yRoot && a11yRoot.contains(el);

// The pressable item of [from]'s list nearest the arrow's way, by where the items sit on screen;
// buttons inside an item (a cover's favourite) are skipped, so arrows go cover to cover.
function nextInList(from, key) {
    const list = from.closest("[role='list']"), a = from.getBoundingClientRect();
    const horizontal = key === "ArrowLeft" || key === "ArrowRight", sign = key === "ArrowLeft" || key === "ArrowUp" ? -1 : 1;
    let best = null, bestScore = Infinity;
    for (const el of stops()) {
        if (el === from || el.closest("[role='list']") !== list || el.getAttribute("role") === "textbox" || el.parentElement.closest("[role='button']")) continue;
        const b = el.getBoundingClientRect();
        const dx = b.x + b.width / 2 - (a.x + a.width / 2), dy = b.y + b.height / 2 - (a.y + a.height / 2);
        const along = sign * (horizontal ? dx : dy), across = Math.abs(horizontal ? dy : dx);
        if (along < 1) continue;
        const score = along + 2 * across;
        if (score < bestScore) { bestScore = score; best = el; }
    }
    return best;
}

function markPressable(root) {
    for (const el of root.querySelectorAll("[role]")) {
        if (PRESSABLE.has(el.getAttribute("role"))) { if (!el.hasAttribute("tabindex")) el.tabIndex = 0; }
        else if (el.getAttribute("tabindex") === "0" && el.getAttribute("role") !== "textbox") el.removeAttribute("tabindex");
    }
}

const where = (el) => { const r = el.getBoundingClientRect(); return { key: describe(el), x: r.x + r.width / 2, y: r.y + r.height / 2 }; };
const at = (all, place) => place && (all.find((el) => describe(el) === place.key)
    ?? all.find((el) => { const p = where(el); return Math.abs(p.x - place.x) < 4 && Math.abs(p.y - place.y) < 4; }));

/**
 * The tree's textbox Compose's own text input stands in for: the one holding it, else the nearest.
 * The input sits at the caret, so by centres alone a short field's start can be nearer the field
 * beside or below it (Edit details: Author's caret is nearer Series, ux-p1-fix).
 */
function textboxOf(input, all) {
    const p = where(input), dist = (el) => { const q = where(el); return Math.hypot(q.x - p.x, q.y - p.y); };
    const holds = (el) => { const r = el.getBoundingClientRect(); return p.x >= r.left && p.x <= r.right && p.y >= r.top && p.y <= r.bottom; };
    const boxes = all.filter((el) => el.getAttribute("role") === "textbox");
    return boxes.find(holds) ?? boxes.sort((a, b) => dist(a) - dist(b))[0] ?? null;
}

/**
 * Focus lost because its element went (a dialog opened or closed, a row was rebuilt), or left on the
 * canvas by Escape (given to it below, or by Compose's own text input as its search closes): the same
 * element again, else the one that opened the dialog (by name, else by place: a name can change,
 * "Sort, currently Author"), else the first one (into a dialog that just opened).
 */
function refocus() {
    const active = deepActive(), afterEscape = escaped && active?.tagName === "CANVAS";
    if (!lastFocused || (!afterEscape && (active || (document.activeElement && document.activeElement !== document.body)))) return;
    escaped = false;
    const all = stops();
    const again = at(all, lastFocused) ?? at(all, lastFocused.opener) ?? (lastFocused.pressed ? all[0] : null);
    if (again) again.focus();
}

/**
 * The wide reader's side panel takes no focus by itself (ReaderWindow.wasmJs.kt says when one
 * opens): one opened with Enter or Space gets it, on its first new stop (not one there at the
 * press, the same element or name and place: the page's buttons move aside, and the panel it
 * replaces had a Close too), unless something else took the focus meanwhile (Search's field).
 */
function enterPanel() {
    if (!intoPanel) return;
    const { el, title } = panelParts();
    if (!el || !title) return; // not in the tree yet: the next change tries again
    const active = deepActive();
    if (active && el.contains(active)) { intoPanel = null; return; } // Search's field took it
    intoPanel = null;
    title.tabIndex = -1; // the title takes focus so it is heard; Tab then goes on into the panel
    title.focus();
}

/**
 * The ring's shape from the element's height, since nothing else here tells the control's shape.
 * Up to 52px Ember's controls are pills or circles (buttons, chips, segments, icon buttons): round,
 * 2px outside, as natively, so an accent fill does not hide it. Under 64px (a filled square button,
 * "Add"): outside with 8px corners, which stay inside any rounder control's corners. From 64px (rows,
 * tabs, cards, none accent-filled, some at the window's edge): 2px inside, 2px in from the edge.
 * shortcut: a button grown to 64px by very large text gets the inside ring, on its fill; a shape
 * from Compose's bridge would fix that, if it ever gives one.
 */
const ringShape = (el) => { const h = el.getBoundingClientRect().height; return rowsOf(el) || h >= 64 ? "inset" : h <= 52 ? "round" : "outside"; };

/**
 * [el] with its sibling Tab stops when it is one of a stack of rows as wide as their parent (a
 * menu's rows, the library's filter column), else null. Such rows ring inside, so a menu's ring
 * stays within the menu, and ArrowUp/ArrowDown move between them (Compose never sees the keys).
 */
function rowsOf(el) {
    const parent = el.parentElement, w = el.getBoundingClientRect().width;
    if (!parent || Math.abs(parent.getBoundingClientRect().width - w) > 1) return null;
    const rows = [...parent.children].filter((c) => c.getAttribute("tabindex") === "0" && Math.abs(c.getBoundingClientRect().width - w) <= 1);
    return rows.length > 1 ? rows : null;
}

function attach(root, shadowRoot) {
    a11yRoot = root; shadow = shadowRoot;
    // The canvas is a Tab stop of its own that says nothing; a click still focuses it.
    shadowRoot.querySelector("canvas")?.setAttribute("tabindex", "-1");
    const style = document.createElement("style");
    // The bridge's tree is see-through (opacity 0); its text stays invisible, only the outline shows.
    // The outline is Ember's focus ring: 2px of the mode's accent (ParrotTheme sets --parrot-focus-ring).
    // An element here knows nothing of its control's shape, so its height stands in (ringShape).
    style.textContent = "#cmp_a11y_root { opacity: 1 !important; } #cmp_a11y_root * { color: transparent !important; } "
        + "#cmp_a11y_root :focus-visible { outline: 2px solid var(--parrot-focus-ring, #D98A4E); outline-offset: -4px; border-radius: 8px; } "
        + "#cmp_a11y_root [data-ring='outside']:focus-visible { outline-offset: 2px; } "
        + "#cmp_a11y_root [data-ring='round']:focus-visible { outline-offset: 2px; border-radius: 9999px; }";
    shadowRoot.appendChild(style);
    markPressable(root);
    let pending = false;
    new MutationObserver(() => {
        if (pending) return;
        pending = true;
        requestAnimationFrame(() => { pending = false; markPressable(root); markPanel(); enterPanel(); refocus(); });
    }).observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ["role"] });
    // Compose's own text input (an input, a textarea, or the span.compose-backing-field a text field moves the
    // focus to) has no name: it gets its textbox's, and the role (QA-BUG-0155: Tab read the search field as "generic").
    shadowRoot.addEventListener("focusin", (event) => {
        const el = event.target;
        const own = el.tagName === "INPUT" || el.tagName === "TEXTAREA" || el.classList?.contains("compose-backing-field");
        if (own && !inTree(el) && !el.getAttribute("aria-label")) {
            const box = textboxOf(el, stops());
            if (box?.getAttribute("aria-label")) el.setAttribute("aria-label", box.getAttribute("aria-label"));
            if (el.tagName === "SPAN" && !el.getAttribute("role")) el.setAttribute("role", "textbox");
        }
    });
    root.addEventListener("focusin", (event) => {
        event.target.dataset.ring = ringShape(event.target);
        const was = lastFocused;
        lastFocused = { ...where(event.target), opener: was?.pressed ? { key: was.key, x: was.x, y: was.y } : was?.opener ?? null, pressed: false };
    });
}

function installKeyboard() {
    // A panel opened from the keyboard (a button, or T and Ctrl+F on the page) takes the focus on its title.
    globalThis.parrotScreenReader.panelOpened = () => { intoPanel = keyed || null; enterPanel(); };
    globalThis.parrotScreenReader.panelPlace = panelPlace;
    globalThis.parrotScreenReader.panelPin = (label, pressed) => { pin = { label, pressed }; markPanel(); };
    window.addEventListener("pointerdown", () => { escaped = false; keyed = false; pressed = intoPanel = null; }, { capture: true });
    // The viewport and its tree come after Compose starts: look until they are there.
    const find = () => {
        for (const host of document.querySelectorAll("#root div")) {
            const root = host.shadowRoot?.getElementById("cmp_a11y_root");
            if (root) return attach(root, host.shadowRoot);
        }
        setTimeout(find, 250);
    };
    find();
    window.addEventListener("keydown", (event) => {
        keyed = true;
        if (!a11yRoot || event.ctrlKey || event.metaKey || event.altKey) return;
        const el = deepActive();
        if (event.isTrusted) escaped = event.key === "Escape" && !!el && el.tagName !== "CANVAS"; // not its copy, below
        pressed = intoPanel = null;
        if (event.key === "Tab" && globalThis.parrotMenuTab && inTree(el)) {
            // An open menu (SiteFrame.kt's account menu) closes on Tab, and the focus goes on from its
            // button once AriaStates.kt has given it back.
            event.preventDefault();
            event.stopPropagation();
            globalThis.parrotMenuTab();
            const back = event.shiftKey ? -1 : 1;
            // shortcut: 200 ms is a guess at when AriaStates.kt has given focus back (if later, focus stays on
            // the button); upgrade to a callback from AriaStates.kt if Tab ever lands nowhere.
            setTimeout(() => {
                const all = stops(), i = all.indexOf(deepActive());
                if (i >= 0) all[(i + back + all.length) % all.length].focus();
            }, 200);
        } else if (event.key === "Tab") {
            // In the tree's order (the semantics order), round from the last to the first: past the
            // end the browser would go to Compose's own text input, which takes the focus back.
            // From Compose's own text input (it takes focus from its textbox): on from that textbox,
            // and Compose sees this Tab, or its field keeps the focus and takes it back.
            const all = stops(), own = inTree(el) || isCredential(el), input = !!el && !own && el.tagName !== "CANVAS";
            if (!input) event.stopPropagation(); // else Compose's own focus would move too
            const from = own ? el : input ? textboxOf(el, all) : null;
            const i = all.indexOf(from);
            const n = all.length, next = all[i < 0 ? (event.shiftKey ? n - 1 : 0) : (i + (event.shiftKey ? -1 : 1) + n) % n];
            if (next) { event.preventDefault(); setTimeout(() => next.focus(), input ? 100 : 0); }
        } else if (event.key === "Escape" && inTree(el) && event.isTrusted) {
            // Compose does not read keys from the tree's elements: Escape (close a menu or sheet) is
            // given again on the canvas, where it does; refocus then takes the focus off the canvas.
            event.stopPropagation();
            const canvas = shadow.querySelector("canvas");
            canvas.focus();
            for (const type of ["keydown", "keyup"]) canvas.dispatchEvent(new KeyboardEvent(type,
                { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true, composed: true, cancelable: true }));
        } else if (event.key.startsWith("Arrow") && inTree(el) && el.getAttribute("role") !== "textbox" && el.closest("[role='list']")) {
            // In a list or grid (the library's cover wall), arrows move to the nearest item that way.
            const next = nextInList(el, event.key);
            if (next) { event.preventDefault(); event.stopPropagation(); next.focus(); }
        } else if ((event.key === "ArrowDown" || event.key === "ArrowUp") && inTree(el) && el.getAttribute("role") !== "textbox" && rowsOf(el)) {
            // A stack of rows (a menu): the next or previous row, stopping at the ends.
            const rows = rowsOf(el), next = rows[rows.indexOf(el) + (event.key === "ArrowDown" ? 1 : -1)];
            event.preventDefault();
            event.stopPropagation();
            next?.focus();
        } else if ((event.key === "Enter" || event.key === " ") && inTree(el) && el.getAttribute("role") !== "textbox") {
            event.preventDefault();
            event.stopPropagation();
            if (event.repeat) return;
            if (lastFocused) lastFocused.pressed = true;
            pressed = { el, was: stops().map((stop) => ({ el: stop, ...where(stop) })) };
            el.click();
        }
    }, { capture: true });
}
