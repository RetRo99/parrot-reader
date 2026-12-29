// Spike glue: Readium's web navigator behind a few plain functions, so the Kotlin side of the
// reader bridge needs no knowledge of Readium's JavaScript types.
import { Layout, Link, Locator, Manifest, MediaType, Publication, HttpFetcher, getHtmlId } from "@readium/shared";
import { EpubNavigator, EpubPreferences } from "@readium/navigator";
import { ModuleLibrary, Peripherals } from "@readium/navigator-html-injectables";
import { bookFetch, bookFile, canonical, releaseBookBlobs, pageScriptNonce, POLICY, pictureFor } from "./book-files.mjs";
import { findMatches, context } from "./book-search.mjs";
import { fileRange } from "./reader-progress.mjs";
import { settleWait, sizeChanged, turnEndsHold } from "./reader-turn.mjs";
import { installParrotSpeech } from "./speech-glue.mjs";
import { installParrotVoices } from "./voice-pack.mjs";
import "./reader-fit.mjs"; // fonts, keys, a share of the book: installs globalThis.parrotReaderFit
import "./device-name.mjs"; // the name this browser gives in Parrot Cloud: installs globalThis.parrotDeviceName
import "./narration-glue.mjs"; // books with their own audio: installs globalThis.parrotNarration
import { installParrotMedia } from "./media-session.mjs";
import { pageStart, quoteSide } from "./reader-anchor.mjs";
import { snapToWords } from "./selection-words.mjs";
import { isPageTouch } from "./page-touch.mjs";
import "./reader-preview.mjs"; // the Display preview: installs globalThis.parrotPreview

let publication = null;
let positions = [];
let navigator = null;
let onPosition = null;
let host = null;
let lastLocator = null; // where the open book is, so a rebuilt view resumes there
let lastTop = null; // the text at the start of that page: a size change goes back to the page holding it
// The start of the page a re-flow (the pin, a window resize, the text size) put back. A pin or the text size goes back to
// lastTop, the reader's own page, so a round trip never creeps back a page; a window resize goes back to this one, the
// page the reader sees, except back at the window size the reader paged at (lastTopAt), where lastTop wins.
let flowTop = null;
// The window's size when the reader last moved (lastTop): back at that size, lastTop wins over flowTop.
let lastTopAt = "";
// The window's size at the last place (kept across a rebuilt view), and whether the hold under way began with
// a window resize: a re-flow without one is the page frame's alone (the pin).
let windowAt = "", byWindow = false;
// Every end of a hold, a reader's move too: the next re-flow is a window resize only if the window changes from here.
function endHold() { held = false; byWindow = false; windowAt = innerWidth + "x" + innerHeight; }
let givenLocator = null; // the place the app last asked a view to start at
let onTap = null;
let onLinkJump = null; // report the origin of a link jump before reporting the new position
let linkNavigation = null;
let readerMove = null;
let onTouch = null; // a press, a wheel turn or a key on the page: the reader's own hand
let onRecordedPageTurn = null;
let recordedTurnPress = null;

function recordPageTurnInput(event, composeTookIt = false) {
    if (!event.isTrusted) return;
    const wheelTurn = event.type === "wheel" && !event.ctrlKey && (event.deltaX !== 0 || event.deltaY !== 0);
    if (!composeTookIt && (wheelTurn || event.type === "keydown") && isPageTouch(event)) {
        onRecordedPageTurn?.();
    }
    if (event.type === "pointerdown") {
        recordedTurnPress = !composeTookIt && event.pointerType === "touch" && event.isPrimary ? event : null;
    } else if (recordedTurnPress?.pointerId === event.pointerId) {
        if (event.type === "pointermove" && Math.hypot(event.clientX - recordedTurnPress.clientX, event.clientY - recordedTurnPress.clientY) >= 24) {
            recordedTurnPress = composeTookIt ? null : event;
            if (!composeTookIt) onRecordedPageTurn?.();
        } else if (event.type === "pointerup" || event.type === "pointercancel") {
            recordedTurnPress = null;
        }
    }
}
let onNativeScroll = null; // wheel or finger movement of the reader's Scroll-mode page
let held = false; // the size is changing: what the navigator reports is layout, not reading
let onSelection = null;
let onSavedTap = null;
let marks = []; // the saved highlights as the app gave them (decorate)
let saved = []; // and as Readium decorations, kept so a rebuilt view gets them again
const SAVED = "saved";
let loadedAt = 0, settleReport = 0; // when the first page was drawn, and the report waiting for its layout to settle
let loaded = false;   // the navigator has drawn its first page and can be told to move
let wanted = null;    // a place asked for before that (a saved item opened from a list)
let manifestAddress = null;
let found = []; // the search marks, kept like the saved ones
const FOUND = "search";
const searches = new Set(); // tokens of the searches that are running
let noText = false; // a search found that no file of the open book has any text
let align = null; // "center" or "end" when asked for (splitPreferences); null: Readium's own
let pagesAsked = null; // 1 or 2 pages on screen, from the settings; null: by the width (fitSpread)
let onSentenceTap = null;
let pdf = null; // the open book is a PDF: pdf-glue.mjs shows it, and the Readium parts stay idle
let spokenElement = null; // the sentence element read-aloud has marked

// ---- Who gets a press: the page or Compose -------------------------------------------------
// The page sits under the Compose canvas (so bars, sheets and dialogs draw over it) and the
// canvas is switched to let presses fall through, so the page receives real ones: text can be
// selected, links followed. Every press is first copied to Compose. Compose's reader view marks
// `pageSaw` when the copy reaches it, which means no Compose control is under the pointer. If it
// does not, a control took the press, and the page is made to ignore that gesture.
let canvas = null;
let inputOn = false;
let ignoreClicksUntil = 0;
const taken = new Set();        // pointers whose current gesture belongs to Compose
const copies = new WeakSet();   // events made here, so the page-wide listener skips them
const wired = new WeakSet();    // page documents that already have listeners
// Readium starts link navigation on pointerup and cancels click at the document. Leave just
// link activation to the frame's click handler so keyboard clicks and document cancellation work.
ModuleLibrary.set(Peripherals.moduleName, class extends Peripherals {
    onPointUp(event) {
        if (!wired.has(this.wnd.document) || !event.target?.closest?.("a[href]") ||
            this.wnd.getSelection()?.isCollapsed === false) super.onPointUp(event);
    }
    onClick(event) {
        if (!wired.has(this.wnd.document) || !event.target?.closest?.("a[href]")) super.onClick(event);
    }
});
// Readium's column snapper uses an authored dir attribute. An untagged horizontal page can
// also lay its columns right to left through CSS, in which case its scroll offsets are negative.
const ColumnSnapper = ModuleLibrary.get("column_snapper");
ModuleLibrary.set(ColumnSnapper.moduleName, class extends ColumnSnapper {
    set rtl(value) { this.attributeRtl = value; }
    get rtl() {
        const page = this.wnd;
        const doc = page?.document;
        const root = doc?.scrollingElement;
        if (!root || doc.documentElement.dir || doc.body?.dir) return this.attributeRtl;
        const layout = page.getComputedStyle(root);
        return layout.writingMode === "horizontal-tb" && layout.direction === "rtl";
    }
});
const downAt = new Map();       // where each finger went down, to tell a tap from a press that moved
let lastPagePress = null; // a page touch that can become the first half of a sentence double-tap
let fingerDown = false;         // the last press was by finger: its long press is not a right click
let mouseClicks = 0;          // counts a mouse's clicks on the page, so a click followed by another is not a tap
let secondClick = false;        // the last click was a mouse's second of a double-click: it selects a word, it is not a tap
let skipLabel = "Reader controls"; // the skip button's text, in the app's language (setSkipLabel)
let selectedAt = null;          // where the last press went down while words were selected
let menuRefused = false;        // that press was held until the browser wanted to show its menu
const POINTER = ["pointerdown", "pointermove", "pointerup", "pointercancel"];
const FOLLOWERS = ["mousedown", "mouseup", "click", "dblclick", "contextmenu", "touchstart", "touchmove", "touchend"];

function setInput(on) {
    inputOn = on && !!canvas;
    if (canvas) {
        // The canvas and the container Compose keeps around it; the setting is inherited inside.
        const around = canvas.getRootNode().host;
        canvas.style.pointerEvents = inputOn ? "none" : "";
        if (around) around.style.pointerEvents = inputOn ? "none" : "";
    }
    if (!inputOn) {
        taken.clear();
        lastPagePress = null;
    }
}

// Sends Compose a copy of the event at page coordinates. True when a Compose control took it.
// `scale`: a fixed-layout page is drawn at its own size and scaled to fit (1 otherwise).
function offerToCompose(event, dx, dy, scale = 1) {
    const at = {
        bubbles: true, cancelable: true, composed: true,
        clientX: event.clientX * scale + dx, clientY: event.clientY * scale + dy,
        screenX: event.screenX, screenY: event.screenY,
        button: event.button, buttons: event.buttons,
        ctrlKey: event.ctrlKey, shiftKey: event.shiftKey, altKey: event.altKey, metaKey: event.metaKey,
    };
    const copy = event.type === "wheel"
        ? new WheelEvent("wheel", { ...at, deltaX: event.deltaX, deltaY: event.deltaY, deltaZ: event.deltaZ, deltaMode: event.deltaMode })
        // A pointer id of its own, so Compose's pointer capture does not grab the real pointer.
        : new PointerEvent(event.type, { ...at, pointerId: event.pointerId + 1000, pointerType: event.pointerType,
            isPrimary: event.isPrimary, pressure: event.pressure, width: event.width, height: event.height });
    // Compose reads a mouse event's position inside the canvas (offsetX/offsetY). For an event
    // made in script the browser fills those in wrongly (half the real value on a 2x screen was
    // seen), so state them.
    const box = canvas.getBoundingClientRect();
    Object.defineProperty(copy, "offsetX", { value: at.clientX - box.left });
    Object.defineProperty(copy, "offsetY", { value: at.clientY - box.top });
    copies.add(copy);
    globalThis.parrotReader.pageSaw = false;
    canvas.dispatchEvent(copy);
    return !globalThis.parrotReader.pageSaw;
}

// Spike aid: the last few decisions, readable from the browser console as parrotReader.notes.
function note(text) {
    const notes = (globalThis.parrotReader.notes = globalThis.parrotReader.notes || []);
    notes.push(text);
    if (notes.length > 30) notes.shift();
}

function drop(event) {
    event.preventDefault();
    event.stopImmediatePropagation();
}

function scrollMode(doc) {
    const style = doc.documentElement.style;
    return [style.getPropertyValue("--USER__view"), style.getPropertyValue("--USER__scroll")].some((value) => value.trim() === "readium-scroll-on");
}

// Scroll mode with a wheel or trackpad. The page frame lies under Compose's canvas, and a
// browser does not scroll a frame under another layer (even one with pointer-events: none), so
// the page is scrolled here. Small steps (a trackpad, its momentum included) move at once; a
// mouse wheel's notches glide to a target that adds up. Pushing on past the chapter's end (or
// start) by a third of a screen opens the next (or previous) one, once per push.
let wheelTarget = null, wheelAt = 0, pushed = 0, turnedAt = 0;
function wheelScroll(frameWindow, event) {
    stopGlide();
    const root = frameWindow.document.scrollingElement, now = performance.now();
    const dy = event.deltaY * (event.deltaMode === 1 ? 40 : event.deltaMode === 2 ? frameWindow.innerHeight : 1);
    const max = root.scrollHeight - root.clientHeight;
    if (now - wheelAt > 600) { wheelTarget = null; pushed = 0; }
    wheelAt = now;
    if ((dy > 0 && root.scrollTop >= max - 1) || (dy < 0 && root.scrollTop <= 0)) {
        if (now - turnedAt < 1000) return; // momentum after a turn does not turn again
        pushed += dy;
        if (Math.abs(pushed) < frameWindow.innerHeight / 3) return;
        pushed = 0; turnedAt = now; wheelTarget = null;
        onNativeScroll?.();
        if (dy > 0) globalThis.parrotReader.next(); else globalThis.parrotReader.previous();
        return;
    }
    pushed = 0;
    if (Math.abs(dy) < 50) {
        wheelTarget = null;
        const before = root.scrollTop;
        root.scrollTop += dy;
        if (root.scrollTop !== before) onNativeScroll?.();
        return;
    }
    wheelTarget = Math.max(0, Math.min(max, (wheelTarget ?? root.scrollTop) + dy));
    if (wheelTarget !== root.scrollTop) onNativeScroll?.();
    root.scrollTo({ top: wheelTarget, behavior: "smooth" });
}

// Scroll mode with a finger, for the same reason: the browser takes a moving finger for its own
// scrolling (the pointer is called off) but scrolls nothing under the canvas, so the page follows
// the finger here and glides on after it lets go. Pulling on past the chapter's end (or start) by
// a third of a screen opens the next (or previous) one. Should a browser scroll the frame itself,
// that gesture is left to it.
let drag = null, glide = 0;
function stopGlide() { cancelAnimationFrame(glide); glide = 0; }
function dragStart(event) {
    stopGlide();
    drag = null;
    const page = pageWindow();
    if (!page || event.touches.length !== 1 || !scrollMode(page.document)) return;
    const root = page.document.scrollingElement, y = event.touches[0].clientY;
    drag = { page, root, y, top: root.scrollTop, set: root.scrollTop, over: 0, moves: [[performance.now(), y]] };
}
function dragMove(event) {
    if (!drag) return;
    const { page, root } = drag;
    // A second finger (a pinch), the browser scrolling the frame itself, or words being selected.
    if (event.touches.length !== 1 || Math.abs(root.scrollTop - drag.set) > 1 || !page.getSelection().isCollapsed) { drag = null; return; }
    const y = event.touches[0].clientY, want = drag.top + drag.y - y;
    const before = root.scrollTop;
    root.scrollTop = Math.max(0, Math.min(root.scrollHeight - root.clientHeight, want));
    drag.set = root.scrollTop;
    if (drag.set !== before) onNativeScroll?.();
    drag.over = want - drag.set;
    drag.moves.push([performance.now(), y]);
    if (drag.moves.length > 6) drag.moves.shift();
}
function dragEnd() {
    if (!drag) return;
    const { page, root, moves, over } = drag, now = performance.now();
    drag = null;
    if (Math.abs(over) >= page.innerHeight / 3 && now - turnedAt > 1000) {
        turnedAt = now;
        onNativeScroll?.();
        if (over > 0) globalThis.parrotReader.next(); else globalThis.parrotReader.previous();
        return;
    }
    // The finger's speed over its last moves, in px per ms; a finger held still before lifting does not glide.
    const [t0, y0] = moves[0], [t1, y1] = moves[moves.length - 1];
    let speed = now - t1 < 80 && t1 > t0 ? (y0 - y1) / (t1 - t0) : 0;
    let at = now, top = root.scrollTop;
    const step = (time) => {
        const dt = Math.min(time - at, 50);
        at = time;
        top += speed * dt;
        speed *= Math.pow(0.95, dt / 16);
        const max = root.scrollHeight - root.clientHeight;
        root.scrollTop = Math.max(0, Math.min(max, top));
        glide = Math.abs(speed) > 0.02 && top > 0 && top < max ? requestAnimationFrame(step) : 0;
    };
    if (Math.abs(speed) > 0.1) glide = requestAnimationFrame(step);
}

// Scroll mode: an edge tap, a key or the < > buttons move one screen less a line (ScrollPageStep
// on Android and iPhone), where Readium would open the next file. False at the file's end (or
// start): then the file changes.
function scrollPage(page, direction) {
    const root = page.document.scrollingElement, style = page.getComputedStyle(page.document.body);
    const line = parseFloat(style.lineHeight) || parseFloat(style.fontSize) * 1.5 || 24;
    const step = Math.max(page.innerHeight - line, page.innerHeight / 2);
    const to = Math.max(0, Math.min(root.scrollHeight - root.clientHeight, root.scrollTop + direction * step));
    if (Math.abs(to - root.scrollTop) < 1) return false;
    root.scrollTop = to;
    return true;
}

// Listeners inside one page frame.
// Keyed by document: a frame keeps its window object when another chapter loads into it, but the
// listeners go with the old document.
function wireFrame(frameWindow) {
    let page = null;
    try { page = frameWindow && frameWindow.document; } catch (_) {}
    if (!page || wired.has(page)) return;
    wired.add(page);
    const cursorStyle = page.createElement("style"); // the cursor over the controls (offer, below)
    page.head?.appendChild(cursorStyle);
    // Two pages side by side get a thin rule between them (design 02-full-window-reader), in the
    // text's own colour, faint, so it suits every reading theme. Drawn fixed in the frame's middle:
    // a column rule would also show at the edge shared with the page before.
    // shortcut: two pages by the frame's width (TWO_PAGES_FROM) unless the settings say how many;
    // Readium's fallback to one column for very large text would still show the rule.
    if (publication?.metadata.layout !== "fixed") {
        const rule = page.createElement("style");
        rule.dataset.parrotSpread = "";
        rule.textContent = spreadRule();
        page.head?.appendChild(rule);
    }
    let repeatPointer = null;
    const offer = (event) => {
        if (!inputOn || !frameWindow.frameElement) return;
        const frame = frameWindow.frameElement.getBoundingClientRect();
        const scale = publication?.metadata.layout === "fixed" ? frame.width / (frameWindow.innerWidth || frame.width || 1) : 1;
        const x = event.clientX * scale + frame.left, y = event.clientY * scale + frame.top;
        const fingerTap = event.pointerType === "touch" && event.isPrimary && event.button === 0 &&
            !event.target?.closest?.("a[href], img, svg, picture, video, audio, canvas, button, input, select, textarea");
        if (event.type === "pointerdown") {
            const first = lastPagePress;
            lastPagePress = null;
            repeatPointer = null;
            // The opening bars can cover the sentence that already received the first touch.
            if (fingerTap && first?.fragment && first.page === page && performance.now() < first.keepUntil &&
                frameWindow.__parrotTapFragmentAt?.(event) === first.fragment) repeatPointer = event.pointerId;
        }
        const composeTookIt = event.pointerId !== repeatPointer && offerToCompose(event, frame.left, frame.top, scale);
        if ((event.type === "pointerup" || event.type === "pointercancel") && event.pointerId === repeatPointer) {
            repeatPointer = null;
        }
        if (isPageTouch(event, composeTookIt)) onTouch?.();
        recordPageTurnInput(event, composeTookIt);
        // The page lies under the controls and shows its own cursor (a text cursor over words):
        // over a control show the one Compose asked for, else the arrow.
        // A style element of its own: a change to the root's style attribute makes Readium lay the
        // page out again, which drops the selection panel.
        if (event.type === "pointermove" && event.pointerType === "mouse") {
            const cursor = composeTookIt ? "* { cursor: " + (canvas.style.cursor || "default") + " !important; }" : "";
            if (cursorStyle.textContent !== cursor) cursorStyle.textContent = cursor;
        }
        if (event.type !== "pointermove") note(event.type + " @" + Math.round(event.clientX * scale + frame.left) + "," + Math.round(event.clientY * scale + frame.top) + (composeTookIt ? " compose" : " page"));
        if (event.type === "wheel") { if (composeTookIt) drop(event); else if (scrollMode(page)) { drop(event); wheelScroll(frameWindow, event); } return; }
        if (event.type === "pointerdown") {
            if (composeTookIt) taken.add(event.pointerId); else taken.delete(event.pointerId);
            fingerDown = event.pointerType === "touch";
            globalThis.parrotReader.fingerPress = fingerDown; // read-aloud holds a finger's tap for a second one, not a mouse click
            menuRefused = false;
            if (fingerDown) downAt.set(event.pointerId, [event.clientX, event.clientY]);
            selectedAt = frameWindow.getSelection().isCollapsed ? null : [event.clientX, event.clientY];
        }
        const mine = taken.has(event.pointerId);
        // A finger that comes up away from where it went down did not tap, also when no movement
        // was reported in between (Readium would turn the page for the place it came up at). Nor
        // did one that was held on a link or a picture until the browser's menu was refused.
        const down = downAt.get(event.pointerId);
        if (event.type === "pointerup" || event.type === "pointercancel") downAt.delete(event.pointerId);
        const moved = down && Math.hypot(event.clientX - down[0], event.clientY - down[1]) > 10;
        if (event.type === "pointerup" && fingerTap && down && !composeTookIt && !mine && !moved && !menuRefused) {
            lastPagePress = { page, event, x, y, fragment: "", keepUntil: 0 };
        }
        // Nor is a right click: its menu is Parrot's panel (the contextmenu listener below).
        if (!mine && event.type === "pointerup" && (moved || menuRefused || event.button === 2)) {
            note("not a tap: " + (moved ? "the finger moved" : menuRefused ? "a long press" : "a right click"));
            event.stopImmediatePropagation();
        }
        // A press that stays put while words are selected drops the selection and is a tap, as on
        // Android (Readium reports no tap while text is selected).
        if (!mine && event.type === "pointerup" && event.button === 0 && selectedAt
            && Math.hypot(event.clientX - selectedAt[0], event.clientY - selectedAt[1]) <= 10) {
            note("tap clears the selection");
            frameWindow.getSelection().removeAllRanges();
        }
        if ((event.type === "pointerup" || event.type === "pointercancel") && taken.delete(event.pointerId)) {
            ignoreClicksUntil = performance.now() + 400;
        }
        if (mine) drop(event);
    };
    for (const type of [...POINTER, "wheel"]) frameWindow.addEventListener(type, offer, { capture: true, passive: false });
    const follow = (event) => { if (inputOn && (taken.size || performance.now() < ignoreClicksUntil)) drop(event); };
    for (const type of FOLLOWERS) frameWindow.addEventListener(type, follow, { capture: true, passive: false });
    // A finger in scroll mode (dragStart); one whose press Compose took never gets here (follow).
    frameWindow.addEventListener("touchstart", (event) => { if (inputOn) dragStart(event); }, { capture: true, passive: true });
    frameWindow.addEventListener("touchmove", dragMove, { capture: true, passive: true });
    frameWindow.addEventListener("touchend", dragEnd, { capture: true, passive: true });
    frameWindow.addEventListener("keydown", (event) => {
        if (isPageTouch(event)) onTouch?.();
        if (inputOn) recordPageTurnInput(event);
    }, { capture: true, passive: true });
    frameWindow.addEventListener("touchcancel", () => { drag = null; }, { capture: true, passive: true });
    frameWindow.addEventListener("click", (event) => {
        const anchor = event.target?.closest?.("a[href]");
        if (!anchor) return;
        // Register after the frame's existing bubble listeners so they can cancel this activation.
        const afterPage = (click) => { if (click === event) followLink(frameWindow, anchor, click); };
        frameWindow.addEventListener("click", afterPage);
        setTimeout(() => frameWindow.removeEventListener("click", afterPage), 0);
    }, { capture: true });
    frameWindow.addEventListener("click", (event) => { secondClick = event.pointerType !== "touch" && event.detail >= 2; if (secondClick) mouseClicks++; }, { capture: true });
    // A finger's long press selects text with the pointer called off (pointercancel), and handles
    // are dragged the same way, so Readium, which reports a selection when the pointer comes up,
    // never does: report it here, as Android reports every change of a selection.
    page.addEventListener("selectionchange", () => {
        if (inputOn && fingerDown && onSelection && !frameWindow.getSelection().isCollapsed) onSelection(true);
    });
    // A long press by finger on a link or a picture brings the browser's own menu ("Open in new
    // tab", "Download image") for the book's internal file: refused. A right click (or a
    // two-finger click) is Parrot's: its selection panel for the word under the mouse, or for the
    // selection it lands in. Shift keeps the browser's menu (Look Up, Translate, Inspect), and so
    // does a link to another website (Open in new tab, Copy link address).
    frameWindow.addEventListener("contextmenu", (event) => {
        if (!inputOn || !event.target.closest) return;
        const finger = event.pointerType ? event.pointerType === "touch" : fingerDown;
        const link = event.target.closest("a[href]");
        const linkOrPicture = link || event.target.closest("img, svg");
        if (finger) {
            if (!linkOrPicture) return;
            event.preventDefault();
            menuRefused = true;
            return;
        }
        if (event.shiftKey || (link && leavesBook(link))) return;
        event.preventDefault();
        if (linkOrPicture) return note("right click on a link or picture");
        const selected = selectWordAt(frameWindow, event.clientX, event.clientY);
        note("right click: " + (selected ? "\"" + String(frameWindow.getSelection()).slice(0, 40) + "\"" : "no text"));
        if (selected && onSelection) onSelection(true);
    }, { capture: true });
}

function followLink(frameWindow, anchor, event) {
    if (event.defaultPrevented) return;
    event.preventDefault(); // Never replace the EPUB frame with the browser's destination.
    const nav = navigator;
    if (!nav || !loaded || !lastLocator || event.button !== 0 || menuRefused || secondClick ||
        frameWindow.getSelection()?.isCollapsed === false) return;
    const raw = anchor.getAttribute("href")?.trim();
    if (!raw || raw === "#") return;
    if (/^(https?:|mailto:)/i.test(raw)) {
        nav.listeners.handleLocator(new Link({ href: raw }).locator);
        return;
    }
    if (/^(?:[a-z][a-z\d+.-]*:|[/\\]{2})/i.test(raw)) return;

    const frames = nav._cframes.filter(Boolean);
    const index = frames.findIndex((frame) => frame.iframe.contentWindow === frameWindow);
    const from = nav.viewport.readingOrder[index];
    if (!from) return;
    const base = new URL(".", manifestAddress);
    let target, fragment;
    try {
        target = new URL(raw, new URL(from, base));
        fragment = decodeURIComponent(target.hash.slice(1));
    } catch (_) { return; }
    if (!target.href.startsWith(base.href) || target.search) return;
    const link = publication.readingOrder.findWithHref(canonical(target.pathname.slice(base.pathname.length)));
    if (!link) return;
    const locator = Locator.deserialize({
        href: link.href, type: link.type, locations: fragment ? { fragments: [fragment] } : {},
    });
    const id = getHtmlId(locator.locations);
    if (link.href === from && (!id || !frameWindow.document.getElementById(id))) return;

    // A fixed-layout jump can target the facing resource without changing the spread.
    if (publication.metadata.layout === "fixed") {
        const oldSpread = [...nav.viewport.readingOrder];
        jumpFromLink(nav, locator, () => {
            const shown = nav.viewport.readingOrder;
            return shown.includes(link.href) &&
                (shown.length !== oldSpread.length || shown.some((href, index) => href !== oldSpread[index]));
        });
        return;
    }

    // Readium can decline a move, or snap a link to the page already shown.
    const root = frameWindow.document.scrollingElement;
    const { scrollLeft, scrollTop } = root;
    const sameResource = link.href === lastLocator.href;
    jumpFromLink(nav, locator, () => !sameResource || scrollLeft !== root.scrollLeft || scrollTop !== root.scrollTop);
}

// Keep the bridge on the origin until Readium confirms the link changed the view.
function jumpFromLink(nav, location, moved) {
    if (linkNavigation) return;
    let timeout;
    // Readium's anchor acknowledgement waits for a frame, which a hidden tab cannot draw.
    const waitWhileVisible = () => {
        clearTimeout(timeout);
        if (!document.hidden) timeout = setTimeout(() => finish(false), 10000);
    };
    const cancelTimeout = () => {
        clearTimeout(timeout);
        document.removeEventListener("visibilitychange", waitWhileVisible);
    };
    const jump = { nav, position: null, cancelTimeout };
    linkNavigation = jump;
    const finish = (ok) => {
        cancelTimeout();
        if (linkNavigation !== jump) return;
        linkNavigation = null;
        if (ok && moved()) {
            endHold();
            onLinkJump?.();
        }
        if (jump.position) nav.listeners.positionChanged(jump.position);
    };
    document.addEventListener("visibilitychange", waitWhileVisible);
    waitWhileVisible();
    nav.go(location, false, finish);
}

// The rule book-files.mjs keeps links by: another website, or a mail address.
function leavesBook(link) {
    try {
        const to = new URL(link.getAttribute("href"), location.href);
        return (/^https?:$/.test(to.protocol) && to.origin !== location.origin) || to.protocol === "mailto:";
    } catch (_) { return false; }
}

// The caret nearest a point as a collapsed range: Chrome and Safari have caretRangeFromPoint, Firefox only the standard
// caretPositionFromPoint.
function caretAt(doc, x, y) {
    if (doc.caretRangeFromPoint) return doc.caretRangeFromPoint(x, y);
    const position = doc.caretPositionFromPoint && doc.caretPositionFromPoint(x, y);
    if (!position || !position.offsetNode) return null;
    const range = doc.createRange();
    range.setStart(position.offsetNode, position.offset);
    range.collapse(true);
    return range;
}

// Selects the word under a point of a page frame, as macOS does on a right click, unless the
// point is in the selection already. False when the point is on no text.
function selectWordAt(frameWindow, x, y) {
    const doc = frameWindow.document, selection = frameWindow.getSelection();
    const caret = caretAt(doc, x, y);
    const node = caret && caret.startContainer;
    if (!node) return false;
    if (!selection.isCollapsed && selection.rangeCount && selection.getRangeAt(0).isPointInRange(node, caret.startOffset)) return true;
    if (node.nodeType !== Node.TEXT_NODE) return false;
    for (const { segment, index, isWordLike } of new Intl.Segmenter(undefined, { granularity: "word" }).segment(node.nodeValue)) {
        if (!isWordLike || caret.startOffset < index || caret.startOffset > index + segment.length) continue;
        const word = doc.createRange();
        word.setStart(node, index);
        word.setEnd(node, index + segment.length);
        // The nearest caret answers over blank space too: the point must be on the word itself.
        if (![...word.getClientRects()].some((r) => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom)) return false;
        selection.removeAllRanges();
        selection.addRange(word);
        return true;
    }
    return false;
}

// Presses that land outside the page frames (the strips around the page) go to Compose; one that
// no control took is a tap on the page (see the reader area's click listener).
let stripTaken = false; // Compose took the last press outside the frames
let wheelTaken = false; // and the last turn of the wheel (a PDF's pages scroll themselves otherwise)
function offerFromWindow(event) {
    if (!inputOn || copies.has(event)) return;
    const composeTookIt = offerToCompose(event, 0, 0);
    if (isPageTouch(event, composeTookIt)) onTouch?.();
    recordPageTurnInput(event, composeTookIt);
    if (event.type === "wheel") wheelTaken = composeTookIt;
    if (event.type === "pointerdown") {
        lastPagePress = null;
        stripTaken = composeTookIt;
        globalThis.parrotReader.fingerPress = event.pointerType === "touch";
    }
    if (event.type !== "pointermove") note(event.type + " outside the page @" + Math.round(event.clientX) + "," + Math.round(event.clientY) + " on " + (event.target && event.target.tagName) + (composeTookIt ? " compose" : ""));
    // Scroll mode: the wheel beside the page scrolls it too. Safari gives the page's own wheel
    // turns to the window, not to the frame under the canvas (the frame's listener, wireFrame).
    if (event.type === "wheel" && !composeTookIt && !pdf) {
        const page = pageWindow();
        if (page && scrollMode(page.document)) wheelScroll(page, event);
    }
}
for (const type of [...POINTER, "wheel"]) window.addEventListener(type, offerFromWindow, { capture: true, passive: true });
// Arrow, page and space keys turn pages too (Readium's own listener, in the window and in the page frame).
window.addEventListener("keydown", (event) => {
        if (isPageTouch(event)) onTouch?.();
        if (inputOn) recordPageTurnInput(event);
    }, { capture: true, passive: true });
// A finger out there in scroll mode moves the page as one on it does (dragStart).
window.addEventListener("touchstart", (event) => { if (inputOn && !stripTaken && !pdf) dragStart(event); else drag = null; }, { capture: true, passive: true });
window.addEventListener("touchmove", dragMove, { capture: true, passive: true });
window.addEventListener("touchend", dragEnd, { capture: true, passive: true });
window.addEventListener("touchcancel", () => { drag = null; }, { capture: true, passive: true });
// Nothing scrolls out there, but a browser still takes a moving finger for its own scrolling and
// calls the pointer off, which ends a drag on a Compose sheet that reaches over the strips.
window.addEventListener("touchmove", (event) => { if (inputOn && event.cancelable) event.preventDefault(); }, { capture: true, passive: false });

function flatToc(links, level, out) {
    const items = !links ? [] : Array.isArray(links) ? links : links.items || [];
    for (const link of items) {
        out.push({ href: link.href, title: link.title || "", level });
        flatToc(link.children, level + 1, out);
    }
    return out;
}

const reader = {
    files: {}, // library path -> manifest address, filled by the web book file store
    toc: [],
    readingOrder: [],

    async open(manifestUrl) {
        lastLocator = null;
        lastTop = null;
        flowTop = null;
        windowAt = innerWidth + "x" + innerHeight;
        givenLocator = null;
        const response = await bookFetch(manifestUrl);
        if (!response.ok) throw new Error("Book manifest not found (" + response.status + ")");
        const json = await response.json();
        globalThis.parrotMedia?.book(json, manifestUrl); // lock-screen title, author, cover
        pdf?.close();
        pdf = null;
        globalThis.parrotReader.pdfPages = 0;
        if (json.readingOrder?.[0]?.type === "application/pdf") return openPdf(json, manifestUrl);
        const manifest = Manifest.deserialize(json);
        manifestAddress = manifestUrl;
        noText = false;
        found = [];
        manifest.setSelfLink(manifestUrl);
        // Each file is asked for with the type Readium reads it as, so a file it frames as a page
        // is cleaned as that page whatever type the book stored it with (book-files.mjs).
        const fetcher = new HttpFetcher(bookFetch, manifestUrl);
        fetcher.get = (link) => {
            const resource = new HttpFetcher((input, init) => bookFetch(input, init, link.mediaType.string), manifestUrl).get(link);
            const read = resource.readAsXML.bind(resource);
            // What Readium frames comes from here. In case a change ever lets a page past the
            // cleaning: a page without the policy chapter() puts in it is not shown.
            resource.readAsXML = async () => {
                const doc = await read();
                if (link.mediaType.isHTML && doc.querySelector("meta[http-equiv]")?.getAttribute("content") !== POLICY) throw new Error("Page not cleaned: " + link.href);
                return doc;
            };
            // A picture in the reading order: Readium shows it as an <img> of the link's address.
            if (link.mediaType.isBitmap || link.mediaType.equals(MediaType.SVG)) {
                const own = resource.link.bind(resource);
                resource.link = async () => {
                    const it = await own();
                    const shown = await pictureFor(it.toURL(manifestUrl));
                    return shown ? Object.assign(Object.create(Object.getPrototypeOf(it)), it, { href: shown }) : it;
                };
            }
            return resource;
        };
        publication = new Publication({ manifest, fetcher });
        positions = await publication.positionsFromManifest();
        // Set on the installed object: the functions were copied onto it, so `reader.toc` is not what callers read.
        globalThis.parrotReader.toc = flatToc(publication.toc ?? manifest.toc, 0, []);
        // The shared reader checks a saved item's file against these before going to it.
        globalThis.parrotReader.readingOrder = publication.readingOrder.items.map((link) => link.href);
        // The dictionary offers "No definition for ..." only for a book it knows is English.
        globalThis.parrotReader.language = manifest.metadata.languages?.[0] ?? null;
        globalThis.parrotReader.positions = positions; // read by reader-fit.mjs
    },

    close() {
        setInput(false);
        pdf?.close();
        pdf = null;
        globalThis.parrotReader.pdfPages = 0;
        wanted = null;
        searches.clear();
        dropNavigator();
        host = null;
        publication = null;
        releaseBookBlobs(); // the frames that showed them went with the navigator
    },

    createView(initialLocatorJson, preferencesJson, background) {
        if (pdf) return createPdfView(initialLocatorJson, background);
        if (!publication) return null;
        // The reader view leaves the screen while Display is open and is built again afterwards.
        // The same element cannot be put back (a browser reloads frames that are re-added), so
        // start a fresh navigator where the last one was.
        dropNavigator();
        held = false;
        loaded = false; loadedAt = 0; clearTimeout(settleReport);
        // Readium sizes its own container to a comfortable line length; the host centres it and
        // fills the reader area in the page colour.
        host = document.createElement("div");
        host.style.cssText = "width:100%;height:100%;display:flex;justify-content:center;";
        host.style.background = background || "transparent";
        const container = document.createElement("div");
        // ph-no-capture: posthog-js session replay shows a blank box for the book's text.
        container.className = "parrot-reader-page ph-no-capture";
        container.style.cssText = "width:100%;height:100%;";
        host.appendChild(container);
        // The browser's Tab walks the page (the book's links) before Compose's controls, which
        // come after it in the document. The first Tab from the page lands here instead: Enter
        // takes the keyboard to the controls, the next Tab goes on to the book's links.
        const skip = document.createElement("button");
        skip.className = "parrot-skip-to-controls";
        skip.textContent = skipLabel;
        skip.style.cssText = "position:absolute;top:72px;left:50%;transform:translateX(-50%);z-index:1;opacity:0;pointer-events:none;"
            + "padding:8px 16px;border-radius:8px;border:2px solid #D98A4E;background:#2A211C;color:#F3E9DF;font:500 15px system-ui,sans-serif;";
        skip.addEventListener("focus", () => { skip.style.opacity = "1"; });
        skip.addEventListener("blur", () => { skip.style.opacity = "0"; });
        skip.addEventListener("click", () => globalThis.parrotReaderFit?.focusControls());
        host.style.position = "relative";
        host.prepend(skip);

        // The book stays open between visits to the reader. The same starting place as last time,
        // or the place this book last reported (the app saved it), means the view is only being
        // rebuilt, and the book is where the reader left it; another one is a place the app has
        // since been given (by sync from another device, for one).
        const given = initialLocatorJson ? Locator.deserialize(JSON.parse(initialLocatorJson)) : undefined;
        const rebuilt = !!lastLocator && (initialLocatorJson === givenLocator || sameSpot(given, lastLocator));
        const asked = (rebuilt && lastLocator) || given;
        const initial = asked && withoutSelector(asked); // the element is looked at once the page is drawn
        givenLocator = initialLocatorJson;
        // A plain press on the page is a tap for the app (turn the page, show the bars), reported
        // as fractions of the reader area. Presses a Compose control took, and links, are not.
        const area = host;
        const report = (clientX, clientY) => {
            const box = area.getBoundingClientRect();
            note("tap " + ((clientX - box.left) / (box.width || 1)).toFixed(2) + "," + ((clientY - box.top) / (box.height || 1)).toFixed(2) + (onTap ? "" : " (no listener)"));
            if (onTap) onTap((clientX - box.left) / (box.width || 1), (clientY - box.top) / (box.height || 1));
        };
        const fromPage = (event) => {
            if (taken.size || performance.now() < ignoreClicksUntil || secondClick) return true;
            if (event.interactiveElement) return false; // a link in the book: Readium follows it
            // Readium gives positions in physical pixels, inside the page frame.
            const page = container.getBoundingClientRect();
            const ratio = window.devicePixelRatio || 1;
            const fixedAt = fixedPoint(event, ratio);
            const at = fixedAt || [page.left + (event.x ?? 0) / ratio, page.top + (event.y ?? 0) / ratio];
            if (fingerDown) { report(...at); return true; }
            // A mouse click on the book never turns the page: near the edges it starts a selection
            // or is the first of a double-click. It only shows or hides the bars, as a tap in the
            // middle, once it is clear no second click follows and nothing got selected. The arrow
            // buttons, keys, the wheel and clicks beside the page turn it.
            const click = ++mouseClicks;
            setTimeout(() => {
                const selected = (navigator?._cframes || []).some((frame) => frame?.iframe?.contentWindow && !frame.iframe.contentWindow.getSelection().isCollapsed);
                if (click !== mouseClicks || secondClick || selected) return note("mouse click on the text: no tap");
                const box = area.getBoundingClientRect();
                report(box.left + box.width / 2, at[1]);
            }, 300);
            return true;
        };
        // A click outside the frames that no control took: on the area around the page, or in the
        // page-turn buttons' lanes beside it (over the app's canvas; frames keep their own clicks).
        // Not a click with no press (detail 0): a screen reader's or a key's on a control.
        const fromStrip = (event) => {
            if (host !== area) return window.removeEventListener("click", fromStrip, true);
            if (inputOn && !stripTaken && event.detail > 0 && (event.target === area || !area.contains(event.target))) report(event.clientX, event.clientY);
        };
        window.addEventListener("click", fromStrip, true);

        // Where the last reported place was shown: the area's size, the page frame and its offset.
        let placeAt = null;
        const shownAt = () => {
            const page = pageWindow(), root = page && page.document.scrollingElement;
            return root ? [area.clientWidth + "x" + area.clientHeight, page, root.scrollLeft, root.scrollTop] : null;
        };
        const sameShown = (a, b) => !!a && !!b && a.every((value, i) => value === b[i]);
        // The text a size change keeps in view: the start of the page the reader moved to (lastTop), or
        // of one a size change put back (flowTop, pin), which a window resize keeps in view next.
        const keepTop = (pin = false) => {
            let top = null;
            try { top = pageStart(pageWindow()); } catch (error) { console.error("PARROTWEB page start: " + error); }
            if (pin) flowTop = top;
            else { lastTop = top; flowTop = null; lastTopAt = innerWidth + "x" + innerHeight; }
        };
        // A rebuilt view keeps windowAt: the window may have crossed a layout's width since the last place.
        byWindow = false;
        if (!rebuilt) windowAt = innerWidth + "x" + innerHeight;
        let backFromHold = false, settle = 0;
        // The reader area is not on the page yet: the frame readerPageFrame gave (ReaderWindow.kt,
        // a pinned panel's width taken off) stands in for it until fitSpread measures it.
        const firstPreferences = preferences(preferencesJson);
        if (publication.metadata.layout !== "fixed") {
            firstPreferences.columnCount = reflowPages(globalThis.parrotReaderFrameWidth ?? (innerWidth >= LANES_FROM ? innerWidth - 2 * BUTTON_LANE : innerWidth));
            if (pagesAsked === 2) firstPreferences.minimalLineLength = null;
        }
        const mine = new EpubNavigator(container, publication, {
            // Readium sends a loaded frame its decorations right after this: pin the marks in it first.
            frameLoaded: (frameWindow) => {
                wireFrame(frameWindow);
                if (!navigator) return;
                saved = savedDecorations(navigator);
                navigator.applyDecorations(saved, SAVED);
            },
            // Readium reports touch taps and mouse clicks separately.
            tap: fromPage,
            click: fromPage,
            // A link to another website or a mail address (Readium hands those over and goes
            // nowhere): it opens in a new tab, as web readers do, and the book stays open.
            handleLocator: (locator) => {
                const href = locator?.href || "";
                if (!/^(https?:|mailto:)/i.test(href)) return false;
                note("link out: " + href.slice(0, 60));
                window.open(href, "_blank", "noopener,noreferrer");
                return true;
            },
            // Reported when the pointer is released with text selected. A mouse drag selects by
            // character: widened to whole words first, so the panel and a highlight get whole words.
            textSelected: () => {
                if (!fingerDown) for (const frame of navigator?._cframes || []) {
                    const selection = frame?.iframe?.contentWindow?.getSelection();
                    if (selection) snapToWords(selection);
                }
                note("text selected, reported to the app: " + !!onSelection);
                if (onSelection) onSelection(true);
            },
            positionChanged: (locator) => {
                if (linkNavigation?.nav === mine) { linkNavigation.position = locator; return; }
                // While it opens, Readium reports the start of the place's file before the place
                // itself; the app saved that as a move. The place is reported once it has loaded.
                if (held || !loaded) return;
                // The first layout of the page is not its last: the place is reported once it has settled (QA-BUG-2725).
                const settling = settleWait(loadedAt, performance.now());
                if (settling > 0) {
                    clearTimeout(settleReport);
                    settleReport = setTimeout(() => { if (navigator === mine) mine.listeners.positionChanged(mine.currentLocator); }, settling);
                    return;
                }
                globalThis.parrotReader.placeReports = (globalThis.parrotReader.placeReports || 0) + 1; // spike aid
                lastLocator = locator;
                if (!backFromHold) keepTop();
                placeAt = shownAt();
                globalThis.parrotMedia?.page(locator.href, locator.title ?? null, locator); // the locator: screen-reader.mjs
                const at = locator.locations || {};
                if (onPosition) onPosition(locator.href, locator.type || "", locator.title ?? null,
                    at.progression ?? -1, at.position ?? -1, at.totalProgression ?? -1);
            },
        }, positions, initial, { preferences: firstPreferences, defaults: {} });
        navigator = mine;
        if (firstPreferences.columnCount) perPage.set(mine, spreadKey(firstPreferences.columnCount));
        // Not "handled": the click goes on as a tap, and the shared reader's tap handler collects
        // the mark its page script remembered on mouse down (else the next tap would open it).
        mine.registerDecorationObserver(SAVED, {
            onDecorationActivated: (event) => { if (onSavedTap) onSavedTap(event.decoration.id); return false; },
        });
        mine.applyDecorations(saved, SAVED);
        mine.applyDecorations(found, FOUND);
        // A size change makes Readium lay the chapter out again but keep its scroll offset in
        // pixels, which is now another page, and report that page as the place. The reader did
        // not move: drop those reports and, once the size is steady, go back to the last place.
        // The move back is to the text that started the page (Readium falls back to the fraction).
        let size = null, steady = 0, heldSince = 0, triedSince = 0;
        const restore = () => {
            if (navigator !== mine || !held) return;
            if (!loaded) { // still drawing its first page
                if (performance.now() - heldSince > 10000) { // it never loads: nothing was shown, so no place to report
                    endHold();
                    note("hold gave up, the view never loaded");
                    return;
                }
                steady = setTimeout(restore, 200);
                return;
            }
            if (!triedSince) triedSince = performance.now(); // the 2 s count from the first attempt after load
            if (performance.now() - triedSince > 2000) { // the kept text cannot be found: stop holding, report where the view is
                endHold();
                note("hold gave up after 2 s");
                mine.listeners.positionChanged(mine.currentLocator);
                return;
            }
            const back = keptPlace(byWindow) || initial, top = keptTop(byWindow);
            if (!back) { endHold(); return; }
            const endBack = () => {
                if (navigator !== mine) return;
                endHold();
                placeAt = shownAt();
                note("hold ended, moved back to the place");
                // Reports made while held were dropped: the footer's page count is of the new size only from here.
                backFromHold = true;
                try { mine.listeners.positionChanged(mine.currentLocator); } finally { backFromHold = false; }
                if (!lastTop) keepTop(); // a turn kept its place by progression only (turnDone)
                // Its start is kept once the size stayed: a window resize passes through a size of its own
                // (the height dips), and a start read on that layout lands a page off at the final one.
                // As flowTop: the page a re-flow landed on never replaces the reader's lastTop, so a round
                // trip (zoom in and out, the text size) comes back to the reader's own page.
                clearTimeout(settle);
                settle = setTimeout(() => { if (navigator === mine && !held) keepTop(true); }, 600);
            };
            // False while Readium is busy with another move: try again.
            mine.go(back, false, (ok) => {
                // A late answer must not move a view after the reader has deliberately ended its hold.
                if (navigator !== mine || !held) return;
                if (!ok) { steady = setTimeout(restore, 200); return; }
                // Readium can land a page off the text (a page begun inside a long paragraph): one step to it.
                let side = null;
                try { side = quoteSide(pageWindow(), top); } catch (error) { console.error("PARROTWEB quote side: " + error); }
                if (side) {
                    note("hold: the kept text is " + (side < 0 ? "a page back" : "a page on") + ", one step");
                    return side < 0 ? mine.goBackward(false, () => held && endBack()) : mine.goForward(false, () => held && endBack());
                }
                endBack();
            });
        };
        const sizes = new ResizeObserver(() => {
            if (navigator !== mine) return sizes.disconnect();
            if (!container.isConnected) return; // off the screen while Display is open
            fitSpread(mine);
            const now = [host.clientWidth, host.clientHeight];
            const first = size === null;
            if (!sizeChanged(size, now)) return; // a pixel of layout rounding is no resize (it cleared a mouse selection)
            size = now;
            // Closing a panel as the reader jumps must not restore the page they left.
            if (first || readerMove) return;
            // The size came and went (the bars' animation with the read-aloud card shown lasts
            // ~20 ms) and the page frame is back at the offset the place was shown at: the page is
            // that place, and moving there again would only clear the reader's selection. At a
            // chapter file's end a taller area can clamp the offset; then the move is still made.
            if (held && sameShown(shownAt(), placeAt)) {
                endHold();
                clearTimeout(steady);
                note("hold ended, the page never left the place");
                return;
            }
            held = true;
            heldSince = performance.now();
            triedSince = 0;
            if (innerWidth + "x" + innerHeight !== windowAt) byWindow = true;
            clearTimeout(steady);
            steady = setTimeout(restore, 200);
        });
        // The navigator measures its container, so wait until Compose has put it on the page.
        const waiting = setInterval(() => {
            if (!container.isConnected) return;
            clearInterval(waiting);
            underCanvas(host);
            setInput(true);
            // Watched from now, not from the first page: a size change while a rebuilt view (Display
            // just closed) draws its first page also moves it, and was saved.
            sizes.observe(host);
            // Readium announces loaded frames, but not every reload of one; look again regularly.
            const scan = setInterval(() => {
                if (navigator !== mine) return clearInterval(scan);
                for (const frame of container.querySelectorAll("iframe")) wireFrame(frame.contentWindow);
                alignCentre();
            }, 250);
            mine.load().then(() => {
                if (navigator !== mine) return;
                loaded = true; loadedAt = performance.now();
                fitSpread(mine);
                // A view rebuilt at another size (the window crossed a layout's width, or Display
                // closed) opens at the chapter fraction, which can be a page earlier: hold, and go
                // back to the page holding the text that started the last one, as after a resize.
                // Across a window resize it goes back as a window resize does (flowTop, the pinned view's page).
                if (rebuilt && lastTop && !wanted) {
                    held = true; heldSince = performance.now(); triedSince = 0;
                    byWindow ||= innerWidth + "x" + innerHeight !== windowAt;
                }
                // The page sends its place before it answers the move, so this is the place shown.
                if (!held) mine.listeners.positionChanged(mine.currentLocator);
                if (wanted) { endHold(); goTo(wanted); } // a place asked for wins over the one held
                else if (held) { clearTimeout(steady); restore(); }
                else if (asked && asked !== initial && !onPage(asked)) mine.go(asked, false, () => {});
            }).catch((error) => console.error("PARROTWEB reader load failed: " + error));
        }, 50);
        return host;
    },

    setPreferences(preferencesJson, background) {
        if (host) host.style.background = background || "transparent";
        pdf?.setBackground(background);
        const nav = navigator;
        if (nav) nav.submitPreferences(new EpubPreferences(preferences(preferencesJson)))
            .then(() => { alignCentre(); drawSpreadRules(); fitSpread(nav); })
            .catch((error) => console.error("PARROTWEB reader settings failed: " + error));
    },

    // The reader moving on purpose ends a hold.
    next() {
        readerMove = null; // a hold stays: the turn's answer (turnDone) is the place it puts back
        pdf?.next();
        if (!navigator) return;
        // Readium leaves a chapter file only when the page cannot scroll at all, and a note's
        // margin bar reaches 20 px past the last page (its touch target, SavedPageScript). Less
        // than half a page left is the end of the file: open the next one here.
        const page = pageWindow(), root = page && page.document.scrollingElement;
        if (root && scrollMode(page.document) && scrollPage(page, 1)) { if (turnEndsHold("scroll")) endHold(); return; }
        const left = root ? root.scrollWidth - page.innerWidth - Math.abs(root.scrollLeft) : 0;
        const files = globalThis.parrotReader.readingOrder;
        const at = files.indexOf(navigator.currentLocator?.href);
        if (left > 1 && left < page.innerWidth / 2 && at >= 0 && files[at + 1]) { if (turnEndsHold("chapter")) endHold(); navigator.goLink(new Link({ href: files[at + 1] }), false, () => {}); }
        else { const nav = navigator; nav.goForward(false, () => turnDone(nav)); }
    },
    previous() {
        readerMove = null;
        pdf?.previous();
        if (!navigator) return;
        const page = pageWindow();
        if (page && scrollMode(page.document) && scrollPage(page, -1)) { if (turnEndsHold("scroll")) endHold(); return; }
        const nav = navigator;
        nav.goBackward(false, () => turnDone(nav));
    },
    // The pages lie right to left: Readium decided it from the book (its direction, else its language),
    // or the chapter's own CSS lays the columns that way with no direction attribute (QA-BUG-1977).
    rightToLeft() {
        if (navigator?.readingProgression === "rtl") return true;
        const page = pageWindow();
        const root = page?.document?.scrollingElement;
        if (!root || scrollMode(page.document)) return false;
        const layout = page.getComputedStyle(root);
        return layout.writingMode === "horizontal-tb" && layout.direction === "rtl";
    },
    goHref(href) {
        endHold();
        if (pdf) return pdf.go(Number(/#page=(\d+)/.exec(href)?.[1]) || 1);
        if (navigator) moveReader((nav, done) => nav.goLink(new Link({ href }), false, done));
    },
    goLocator(json) {
        endHold();
        if (pdf) return pdf.go(JSON.parse(json).locations?.position || 1);
        goTo(Locator.deserialize(JSON.parse(json)));
    },
    setOnPosition(callback) { onPosition = callback; },
    setOnTap(callback) { onTap = callback; },
    setOnTouch(callback) { onTouch = callback; },
    setOnRecordedPageTurn(callback) { onRecordedPageTurn = callback; },
    setOnNativeScroll(callback) { onNativeScroll = callback; },
    setOnLinkJump(callback) { onLinkJump = callback; },
    setSkipLabel(text) {
        skipLabel = text;
        for (const skip of document.querySelectorAll(".parrot-skip-to-controls")) skip.textContent = text;
    },
    // The reader view left the screen (Back, or Display over it): Compose has taken the page off.
    releaseInput() { setInput(false); dropNavigator(); pdf?.dropView(); },

    // ---- Selection and saved highlights ----
    setOnSelection(callback) { onSelection = callback; },
    setOnSavedTap(callback) { onSavedTap = callback; },

    // Runs a script in the page that is showing and returns its value as text, or null.
    // The frames' content policies forbid eval but allow the nonce's inline script, so the script goes in
    // as a <script> element: it runs at once and leaves its value in the frame for us.
    run(script) {
        const page = pageWindow();
        if (!page) return null;
        try {
            // What the shared tap script (DoubleTapDetector) reports a pressed sentence to.
            // Only a finger's: a mouse's double-click selects a word, as browsers do (Android's rule is for taps).
            if (!page.SentenceTap) page.SentenceTap = { onTap: (id) => { if (onSentenceTap && fingerDown) onSentenceTap(id); } };
            const tag = page.document.createElement("script");
            tag.nonce = pageScriptNonce; // the chapter's and the page's policies let in no other inline script
            tag.textContent = "window.__parrotResult = " + script + ";";
            page.__parrotResult = null;
            page.document.documentElement.appendChild(tag);
            tag.remove();
            const value = page.__parrotResult;
            return value == null ? null : String(value);
        } catch (error) {
            console.error("PARROTWEB page script failed: " + error);
            return null;
        }
    },

    // The place's cssSelector, as the phones write it: Readium Kotlin's findFirstVisibleLocator
    // (readium-navigator 3.4.0, readium-reflowable.js) rule for rule, and the same
    // css-selector-generator, which Readium web puts in every page frame. Null without a page.
    // Self-check: web/tools/place-selector-check.mjs
    firstVisibleSelector() {
        const page = pageWindow(), doc = page && page.document;
        const generator = page && page._readium_cssSelectorGenerator;
        if (!doc || !doc.body || !generator) return null;
        const scroll = scrollMode(doc);
        const ignored = (element) => {
            const computed = page.getComputedStyle(element);
            return computed.getPropertyValue("display") !== "block" || computed.getPropertyValue("opacity") === "0";
        };
        const visible = (element) => {
            const rect = element.getBoundingClientRect();
            return scroll ? rect.bottom > 0 && rect.top < page.innerHeight : rect.right > 0 && rect.left < page.innerWidth;
        };
        let element = doc.body;
        for (let found = true; found;) {
            found = false;
            for (const child of element.children) {
                if (!ignored(child) && visible(child)) { element = child; found = true; break; }
            }
        }
        try { return generator.getCssSelector(element); } catch (_) { return null; }
    },

    // ---- Read-aloud ----
    setOnSentenceTap(callback) { onSentenceTap = callback; },
    keepSentenceRepeatOnPage(x, y, windowMs) {
        const first = lastPagePress;
        if (!first || !host || windowMs <= 0) return;
        const box = host.getBoundingClientRect();
        if (Math.hypot(box.left + x * box.width - first.x, box.top + y * box.height - first.y) <= 10) {
            first.fragment = first.page.defaultView?.__parrotTapFragmentAt?.(first.event);
            first.keepUntil = performance.now() + windowMs;
        }
    },

    // Marks the sentence being spoken and brings it onto the page showing, as Android does
    // (navigator.go to the sentence, then the mark). `done(false)`: the page has no such
    // sentence. That is a page built again since the chapter was cut into sentences, or another
    // chapter's page. IDs and words can repeat in different chapters. Match the rendered
    // resource first, then check the words to catch a rebuilt page's stale sentence marks.
    //
    // The mark is the reader's highlight colour and/or underline set on the sentence's own
    // element, not a Readium decoration: Readium takes a decoration off only in the frame
    // showing (a chapter left while marked showed the mark again on return), and a navigator
    // closed with one drawn left the page reporting resize errors without end.
    // follow false: marked where it is and the page stays (the reader turned away by hand).
    // start, end (>= 0): only those characters of the element's text, the part of a long
    // sentence read now (RA-59), marked with a CSS highlight; the whole element where the
    // browser has none.
    showSentence(href, type, id, text, styleJson, follow, done, start = -1, end = -1) {
        const page = spokenPage(href);
        const element = page && page.document.getElementById(id);
        const same = element && element.textContent.replace(/\s+/g, " ").includes(text.slice(0, 24));
        if (!navigator || !same) return done(false);
        const style = JSON.parse(styleJson);
        unmark();
        spokenElement = element;
        const part = markPart(page, element, start, end, style);
        if (!part) styleMark(element, style);
        if (!follow) return done(true);
        const doc = page.document;
        const root = doc.scrollingElement;
        const pageWidth = page.innerWidth;
        const maxOffset = root.scrollWidth - pageWidth;
        const paginated = part && maxOffset > 0 && navigator.currentLocator?.href === href
            && navigator.layout === Layout.reflowable && page.navigator.epubReadingSystem?.layoutStyle === "paginated";
        const layout = paginated && page.getComputedStyle(root);
        // Readium's column snapper uses dir attributes for progression, even when CSS overrides them.
        const rtl = (doc.documentElement.dir || doc.body.dir).toLowerCase() === "rtl";
        const activeRect = layout?.writingMode === "horizontal-tb" && (layout.direction === "rtl") === rtl
            ? Array.from(part.getClientRects()).find((rect) => rect.width > 0 && rect.height > 0) : null;
        const first = activeRect || element.getClientRects()[0];
        if (first && first.left < pageWidth && first.top < page.innerHeight
            && (activeRect ? first.right > 0 && first.bottom > 0 : first.left >= 0 && first.top >= 0)) return done(true);
        endHold();
        let locations = { fragments: [id] };
        if (activeRect) {
            const offset = Math.abs(root.scrollLeft) + (rtl ? pageWidth - activeRect.right : activeRect.left);
            // Readium snaps to the screen containing the progression. Use its midpoint so zero
            // also returns to the first screen, and rounding at a boundary cannot land one early.
            const screen = Math.max(0, Math.floor(offset / pageWidth));
            locations = { progression: Math.min(1, (screen + 0.5) * pageWidth / maxOffset) };
        }
        navigator.go(Locator.deserialize({ href, type, locations }), false, () => done(true));
    },
    clearSentence() { unmark(); },

    clearSelection() {
        if (!host) return;
        for (const frame of host.querySelectorAll("iframe")) {
            try { frame.contentWindow.getSelection().removeAllRanges(); } catch (_) {}
        }
    },

    // The showing page frame in the browser window, and the window's size, in CSS pixels: the
    // selection panel is placed in window space, since the page sits in lanes and below bars.
    geometry(callback) {
        const page = pageWindow();
        if (!page || !page.frameElement || !host) return;
        const frame = page.frameElement.getBoundingClientRect();
        callback(frame.left, frame.top, frame.width, frame.height, innerWidth, innerHeight);
    },

    // Replaces every saved highlight. Readium finds each by its text and draws it again itself
    // whenever a chapter loads or the layout changes.
    decorate(json) {
        marks = JSON.parse(json);
        saved = savedDecorations(navigator);
        if (navigator) navigator.applyDecorations(saved, SAVED);
    },

    // A chapter's file as the book has it: read aloud reads on into it while the page stays where the reader moved it (RA-57).
    async chapterSource(href) {
        const hit = publication && await bookFile(new URL(href, manifestAddress));
        return hit ? hit.text() : "";
    },

    // ---- Search ----
    searchable() { return !!publication && !noText && publication.readingOrder.items.some(isPage); },

    // Where each Contents entry starts in its file, as a fraction of the file's text.
    searchBoundaries(callback) {
        const book = publication;
        const entries = globalThis.parrotReader.toc.map((entry) => entry.href);
        (async () => {
            const out = [];
            for (const file of new Set(entries.map((href) => href.split("#")[0]))) {
                const inside = entries.filter((href) => href.startsWith(file + "#"));
                if (entries.includes(file)) out.push({ href: file, progression: 0 });
                const link = inside.length && book && book.readingOrder.findWithHref(file);
                const body = link && await chapterBody(link);
                const length = body ? body.textContent.length : 0;
                if (!length) continue;
                for (const href of inside) {
                    const target = body.ownerDocument.getElementById(decodeURIComponent(href.slice(file.length + 1)));
                    if (!target) continue;
                    const before = body.ownerDocument.createRange();
                    before.setStart(body, 0);
                    before.setEndBefore(target);
                    out.push({ href, progression: Math.min(1, before.toString().length / length) });
                }
            }
            return out;
        })().catch((error) => { console.error("PARROTWEB search chapters failed: " + error); return []; })
            .then((out) => callback(JSON.stringify(out)));
    },

    // One file per turn of the event loop, so the page keeps drawing and taking presses. A batch
    // is one file's matches, as Readium locators; the next file waits for `acknowledge`.
    search(query, token, onBatch, onComplete, onError) {
        const book = publication;
        if (!book) return onError("Publication is not open", true);
        searches.add(token);
        const live = () => searches.has(token) && publication === book;
        (async () => {
            let count = 0, anyText = false;
            const pages = book.readingOrder.items.filter(isPage);
            for (const [at, link] of pages.entries()) {
                await new Promise((next) => setTimeout(next));
                if (!live()) return;
                const body = await chapterBody(link);
                if (!live()) return;
                const raw = body ? body.textContent : "";
                anyText = anyText || !!raw.trim();
                const matches = findMatches(raw, query);
                if (!matches.length) continue;
                // As Readium's own search places a match in the book: by the file's share of it.
                const own = positions.filter((position) => position.href === link.href);
                const range = fileRange(positions, link.href, pages.slice(0, at).filter((page) => page.href === link.href).length);
                const entry = globalThis.parrotReader.toc.find((item) => item.href.split("#")[0] === link.href);
                const batch = matches.map((match) => {
                    const progression = match.start / raw.length;
                    return {
                        href: link.href, type: link.type || "application/xhtml+xml",
                        title: (entry && entry.title) || link.title || undefined,
                        locations: {
                            progression,
                            position: own.length ? own[Math.min(own.length - 1, Math.floor(progression * own.length))].locations.position : undefined,
                            totalProgression: range ? range.from + progression * (range.to - range.from) : undefined,
                        },
                        // The words as the page has them, so Readium finds this very match there.
                        text: context(raw, match),
                    };
                });
                count += batch.length;
                await new Promise((acknowledge) => onBatch(JSON.stringify(batch), count, acknowledge));
                if (!live()) return;
            }
            if (!count && !anyText) { noText = true; onError("no-text-layer", true); } else onComplete(count);
        })().catch((error) => { if (live()) onError(String(error && error.message || error), false); })
            .finally(() => searches.delete(token));
    },

    cancelSearch(token) { searches.delete(token); },

    // Every match, the selected one in `accent`; on e-ink black, the others underlined. Readium
    // draws those in the files it has loaded, and again when a file loads.
    decorateSearch(json, selected, accent, soft, eink) {
        found = JSON.parse(json).map((locator, i) => ({
            id: "search-" + i,
            locator: Locator.deserialize(locator),
            style: eink && i !== selected
                ? { type: "underline", tint: "#000000", enforceContrast: false }
                : { type: "highlight", tint: eink ? "#000000" : i === selected ? accent : soft, enforceContrast: false },
        }));
        if (navigator) navigator.applyDecorations(found, FOUND);
    },

    clearSearch() {
        found = [];
        if (navigator) navigator.applyDecorations(found, FOUND);
    },
};

// A fixed-layout book shows two pages side by side or one, by the rule of fixedPagesOnScreen
// (PagesOnScreen.kt) with the window's CSS px as dp: wider than tall, at least 600 tall (a phone
// on its side stays one page), and a rendition:spread other than none. Readium's fixed-layout pages read columnCount 1 as one page
// and 2 as a spread, and only from a submitted change (never from the first preferences).
// Any other book shows two pages once the page frame is TWO_PAGES_FROM wide (readerPageFrame in
// ReaderWindow.kt: a 1100 window less its lanes, or a 1500 one with a pinned 400 panel): Readium's own choice ("auto") keeps one column
// there and leaves half the window empty. Readium still falls back to one where two would make
// lines shorter than its minimum line length.
const TWO_PAGES_FROM = 900;
// readerPageFrame's lane, from a reader area of LANES_FROM; only the fallback before the frame is known uses them
const BUTTON_LANE = 100;
const LANES_FROM = 880;
const perPage = new WeakMap(); // navigator -> the columnCount it was given (spreadKey)
const spreadKey = (columns) => columns + (pagesAsked === 2 ? " asked" : "");
// The Pages on screen setting (pagesAsked) overrides both rules. Two asked for are two however
// narrow: Readium's minimum line length (40 characters by default) is lifted for them.
const reflowPages = (width) => pagesAsked ?? (width >= TWO_PAGES_FROM ? 2 : 1);
function fitSpread(nav) {
    if (nav !== navigator || !loaded) return;
    let want;
    if (publication?.metadata.layout === "fixed") {
        const spread = String(publication.metadata.otherMetadata?.spread ?? "").trim().toLowerCase();
        want = pagesAsked ?? (innerHeight >= 600 && innerWidth > innerHeight && spread !== "none" ? 2 : 1);
    } else {
        want = reflowPages(host.clientWidth);
    }
    if (perPage.get(nav) === spreadKey(want)) return;
    perPage.set(nav, spreadKey(want));
    nav.submitPreferences(new EpubPreferences({ columnCount: want, minimalLineLength: pagesAsked === 2 ? null : 40 }))
        .catch((error) => console.error("PARROTWEB reader spread failed: " + error));
}

// The rule between two pages (wireFrame), not in scroll mode (Readium puts readium-scroll-on in
// the root's style): one column there.
function spreadRule() {
    if (pagesAsked === 1) return "";
    const line = "color-mix(in srgb, currentColor 16%, transparent)";
    const rule = ":root:not([style*=\"readium-scroll-on\"]) { background-image: linear-gradient(to right, transparent calc(50% - 0.5px), "
        + line + " calc(50% - 0.5px), " + line + " calc(50% + 0.5px), transparent calc(50% + 0.5px)) !important; background-attachment: fixed !important; }";
    return pagesAsked === 2 ? rule : "@media (min-width: " + TWO_PAGES_FROM + "px) { " + rule + " }";
}
function drawSpreadRules() {
    if (!host) return;
    for (const frame of host.querySelectorAll("iframe")) {
        try {
            const rule = frame.contentDocument.querySelector("style[data-parrot-spread]");
            if (rule) rule.textContent = spreadRule();
        } catch (error) { /* a frame of another origin, or gone */ }
    }
}

// The settings JSON (readerPreferencesJson) split into Readium's preferences and ours: "align"
// (centre or end) and "pages". The Display preview (reader-preview.mjs) splits it the same way.
export function splitPreferences(json) {
    const { align: asked, pages, ...rest } = JSON.parse(json || "{}");
    return { rest, align: asked === "center" || asked === "end" ? asked : null, pages: pages === 1 || pages === 2 ? pages : null };
}
function preferences(json) {
    const split = splitPreferences(json);
    align = split.align;
    pagesAsked = split.pages;
    return split.rest;
}

// Readium's web navigator has no centred or end alignment, but its stylesheet aligns by whatever
// its variable says (CSS "end" is the left of a right-to-left line). Set where Readium has written
// an alignment; put back when no longer asked for. Called regularly, since Readium writes the
// variable again when a chapter loads.
export function alignPage(doc, asked) {
    const style = doc.documentElement.style, now = style.getPropertyValue("--USER__textAlign");
    if (asked ? now && now !== asked : now === "center" || now === "end") style.setProperty("--USER__textAlign", asked || "start");
}
function alignCentre() {
    if (!host) return;
    for (const frame of host.querySelectorAll("iframe")) {
        try { alignPage(frame.contentDocument, align); } catch (_) {}
    }
}

// Marks an element the way read-aloud marks the spoken sentence ([style]: a highlight colour, an
// underline colour or both), or takes the mark off (null). "important": Readium's page styles
// would win otherwise. The Display preview marks its sample sentence with it too.
export function styleMark(element, style) {
    const set = (name, value) => value ? element.style.setProperty(name, value, "important") : element.style.removeProperty(name);
    set("background-color", style && style.highlight);
    set("text-decoration-line", style && style.underline && "underline");
    set("text-decoration-color", style && style.underline);
    set("text-decoration-thickness", style && style.underline && "2px");
}

const isPage = (link) => !link.type || /html/.test(link.type);

// The body of a chapter as the book has it, parsed the way the page frame parses it. Null when
// the book has no such file.
async function chapterBody(link) {
    const hit = await bookFile(new URL(link.href, manifestAddress));
    if (!hit) return null;
    const text = await hit.text();
    const html = (link.type || hit.headers.get("Content-Type") || "").startsWith("text/html");
    let doc = new DOMParser().parseFromString(text, html ? "text/html" : "application/xhtml+xml");
    if (doc.querySelector("parsererror")) doc = new DOMParser().parseFromString(text, "text/html");
    return doc.body || doc.querySelector("body");
}

// Takes the read-aloud mark off the element that carries it, in whichever frame that is.
function unmark() {
    if (spokenElement) styleMark(spokenElement, null);
    try { spokenElement?.ownerDocument.defaultView.CSS.highlights.delete(SPOKEN_PART); } catch (_) {}
    spokenElement = null;
}

// Marks characters start to end of element's text with the CSS Custom Highlight API: no change
// to the page's elements, so Readium's text and the sentence ids stay as they are.
const SPOKEN_PART = "parrot-spoken-part";
function markPart(page, element, start, end, style) {
    if (!(start >= 0 && end > start) || !page.CSS || !page.CSS.highlights || !page.Highlight) return null;
    const doc = page.document;
    const walker = doc.createTreeWalker(element, 4 /* NodeFilter.SHOW_TEXT: the nodes textContent is made of */);
    const range = doc.createRange();
    let at = 0, started = false, ended = false;
    for (let node = walker.nextNode(); node && !ended; node = walker.nextNode()) {
        const length = node.data.length;
        if (!started && start < at + length) { range.setStart(node, start - at); started = true; }
        if (started && end <= at + length) { range.setEnd(node, end - at); ended = true; }
        at += length;
    }
    if (!ended) return null;
    if (!page.__parrotPartSheet) {
        // A constructed sheet: the page's content policy lets in no <style> without its nonce.
        page.__parrotPartSheet = new page.CSSStyleSheet();
        doc.adoptedStyleSheets = [...doc.adoptedStyleSheets, page.__parrotPartSheet];
    }
    page.__parrotPartSheet.replaceSync("::highlight(" + SPOKEN_PART + ") {"
        + (style.highlight ? "background-color: " + style.highlight + ";" : "")
        + (style.underline ? "text-decoration-line: underline; text-decoration-color: " + style.underline + "; text-decoration-thickness: 2px;" : "")
        + "}");
    page.CSS.highlights.set(SPOKEN_PART, new page.Highlight(range));
    return range;
}

// Readium's teardown first asks the showing frame to give up focus and waits for the answer. Once
// Compose has taken the view off the page that frame is dead and never answers: the teardown
// never ends and leaves Readium's ResizeObserver on the dead frame's <html>, which the browser
// reports as a loop on every frame from then on. A frame with no parent is not asked, so take
// the frames out first and Readium's own teardown runs to the end.
function dropNavigator() {
    if (!navigator) return;
    linkNavigation?.cancelTimeout();
    teardown(navigator, host, "reader");
    navigator = linkNavigation = readerMove = null;
}

// Readium's teardown can stop half way: Back or Display while a chapter is still loading leaves
// it waiting on that load for ever. Then the ResizeObservers its Decorator and ColumnSnapper made
// in this page stay on the dead frames' <html> and <body>, and the browser logs a loop on every
// frame: 60 errors a second, 60 more with each such Back (item 13). So the observers that watch
// inside a frame are kept here and teardown disconnects them itself. Readium 2.12 never
// disconnects the navigator's own observer either.
const frameObservers = new Map(); // observer -> the frame documents it watches
globalThis.ResizeObserver = class extends globalThis.ResizeObserver {
    observe(target, options) {
        if (target.ownerDocument !== document) {
            if (!frameObservers.has(this)) frameObservers.set(this, new Set());
            frameObservers.get(this).add(target.ownerDocument);
        }
        super.observe(target, options);
    }
    disconnect() { frameObservers.delete(this); super.disconnect(); }
};
export function teardown(navigator, host, what) {
    if (host) for (const frame of host.querySelectorAll("iframe")) frame.remove();
    // A frame taken off the page (by Compose with the view, or just above) loses its window, and
    // its contentDocument with it, so the observers are found by their documents' missing window.
    for (const [observer, watched] of frameObservers) if ([...watched].some((d) => !d.defaultView)) observer.disconnect();
    navigator.resizeObserver?.disconnect();
    navigator.destroy().catch((error) => console.error(`PARROTWEB ${what} teardown failed: ` + error));
}

// Retry an explicit move while Readium is busy. A later move or a different view cancels the retry.
function moveReader(move, landed) {
    const mine = navigator;
    const attempt = (remaining) => {
        if (navigator !== mine || readerMove !== attempt) return;
        endHold();
        move(mine, (ok) => {
            if (navigator !== mine || readerMove !== attempt) return;
            if (!ok && remaining > 0) {
                setTimeout(() => attempt(remaining - 1), 200);
                return;
            }
            readerMove = null;
            if (ok) landed?.();
        });
    };
    readerMove = attempt;
    attempt(20);
}

// Keep the requested place until the first page is drawn.
function goTo(locator) {
    if (!navigator || !loaded) { wanted = locator; return; }
    wanted = null;
    const first = withoutSelector(locator);
    moveReader((nav, done) => nav.go(first, false, done), () => {
        if (first !== locator && !onPage(locator)) moveReader((nav, done) => nav.go(locator, false, done), keepJumpTop);
        else keepJumpTop();
    });
}

// A jump lands by the chapter fraction and then by its text, and the place can be reported before the second:
// the start kept for a size change would be the page before the text (closing the jump bar then moved the page
// back, QA-BUG-2662). Read again once the page has settled.
// A turn the reader made is the place a size change that follows (a key hides the bars, the area grows
// 16 px) must keep: Readium re-snaps to the page before, and the hold put the page back to the old kept place (QA-BUG-2721).
// Its text is not read: the page has not moved yet when Readium answers, so the place goes by its progression.
function turnDone(nav) {
    if (navigator !== nav || !loaded) return;
    try {
        lastLocator = nav.currentLocator;
        lastTop = null;
        flowTop = null;
        note("turn done, kept " + (lastLocator?.locations?.progression ?? "?"));
    } catch (error) { console.error("PARROTWEB turn done: " + error); }
}
let jumpSettle = 0;
function keepJumpTop() {
    const mine = navigator;
    clearTimeout(jumpSettle);
    jumpSettle = setTimeout(() => {
        if (navigator !== mine || held || readerMove) return;
        try {
            lastTop = pageStart(pageWindow());
            flowTop = null;
            lastTopAt = innerWidth + "x" + innerHeight;
        } catch (error) { console.error("PARROTWEB page start: " + error); }
    }, 700);
}

// A place may carry the cssSelector of the first element the phone saw (Readium Kotlin writes
// it). Readium web goes to that element's start, which is the page before whenever the page
// began inside a paragraph. So a place is gone to by its progression first, and to the element
// only when the element is not on the page that shows then (a device whose pages break
// elsewhere, so the progression alone would miss its first words).
// The last place with the text that started its page: Readium's go puts the page holding that
// text in front at any size, where the chapter fraction lands near it only.
// A window resize keeps the page a re-flow last put back (flowTop), any other re-flow the reader's own (lastTop).
// Back at the window size the reader last paged at, the reader's own lastTop wins.
function keptTop(byWindow = false) {
    return byWindow && flowTop && innerWidth + "x" + innerHeight !== lastTopAt ? flowTop : lastTop;
}
function keptPlace(byWindow = false) {
    const top = keptTop(byWindow);
    return lastLocator && top
        ? Locator.deserialize({ ...lastLocator.serialize(), text: top.text, locations: { ...lastLocator.locations.serialize(), cssSelector: top.cssSelector } })
        : lastLocator;
}

// A given place is the one this view last reported when file and fraction match and its text and
// element, if it has any, are the same too; another text at that fraction is a new place (from sync).
function sameSpot(given, last) {
    return given?.href === last.href && given.locations?.progression === last.locations?.progression
        && (!given.text?.highlight || given.text.highlight === last.text?.highlight)
        && (!given.locations?.cssSelector || given.locations.cssSelector === last.locations?.cssSelector);
}

function withoutSelector(locator) {
    const json = locator.serialize();
    if (!json.locations || !json.locations.cssSelector || (json.text && json.text.highlight)) return locator;
    delete json.locations.cssSelector;
    return Locator.deserialize(json);
}
function onPage(locator) {
    const page = pageWindow(), selector = locator.locations?.otherLocations?.get("cssSelector");
    let element = null;
    try { element = page && selector ? page.document.querySelector(selector) : null; } catch (_) {}
    if (!element) return true; // nothing to look at: the progression's page stays
    return [...element.getClientRects()].some((box) => box.right > 0 && box.left < page.innerWidth && box.bottom > 0 && box.top < page.innerHeight);
}

// Where a press on a fixed-layout page was, in the window. Such a page is drawn at its own size and
// scaled to fit, and on the right page of a spread Readium adds the left page's width to x. Null
// for a reflowable book.
function fixedPoint(event, ratio) {
    if (!navigator || publication?.metadata.layout !== "fixed") return null;
    const frames = navigator._cframes.filter((frame) => frame && frame.iframe && frame.iframe.contentWindow);
    const frame = frames.find((it) => it.source === event.targetFrameSrc);
    if (!frame) return null;
    const leftOf = (it) => it.iframe.getBoundingClientRect().left;
    const leftmost = frames.reduce((a, b) => (leftOf(a) <= leftOf(b) ? a : b));
    const box = frame.iframe.getBoundingClientRect();
    const scale = box.width / (frame.iframe.contentWindow.innerWidth || box.width || 1);
    const x = (event.x ?? 0) / ratio - (frame !== leftmost ? leftmost.iframe.contentWindow.innerWidth : 0);
    return [box.left + x * scale, box.top + ((event.y ?? 0) / ratio) * scale];
}

// The saved marks as Readium decorations. Readium finds a mark by its text alone and takes the
// first match in the chapter (rangeFromLocator: TextQuoteAnchor with no position hint), so text
// that repeats was drawn on its first copy. A mark in a loaded frame is found here the way the
// phones find it and handed to Readium as an exact domRange; one not found keeps the text alone.
// A mark's domRange once found, for when its chapter is no longer a current frame: going back to a
// chapter frame Readium still has re-sends its decorations with no frameLoaded first (attachListener).
const pins = new Map();
function savedDecorations(nav) {
    const docs = new Map(); // href -> document of a current frame, paired as Readium pairs them (_sendDecorationOps)
    if (nav) {
        const frames = nav._cframes.filter((frame) => !!frame), hrefs = nav.viewport.readingOrder;
        frames.forEach((frame, i) => {
            const doc = frame.iframe && frame.iframe.contentDocument;
            if (hrefs[i] && doc && doc.body) docs.set(hrefs[i], doc);
        });
    }
    const indexes = new Map();
    return marks.map((mark) => {
        const locations = mark.progression == null ? {} : { progression: mark.progression };
        const doc = docs.get(mark.href), key = JSON.stringify([mark.id, mark.href, mark.before, mark.highlight, mark.after, mark.progression]);
        if (doc && !indexes.has(doc)) indexes.set(doc, textIndex(doc));
        const domRange = (doc && markRange(indexes.get(doc), mark)) || pins.get(key);
        if (domRange) { pins.set(key, domRange); locations.domRange = domRange; }
        return {
            id: mark.id,
            locator: Locator.deserialize({
                href: mark.href, type: mark.type, locations,
                text: { before: mark.before ?? undefined, highlight: mark.highlight, after: mark.after ?? undefined },
            }),
            // Parrot's own colour: no contrast adjustment by Readium.
            style: { type: "highlight", tint: mark.tint, enforceContrast: false },
        };
    });
}

// The chapter's text as SavedPageScript's buildIndex makes it (the same nodes, so a mark's saved
// progression means the same here): text nodes in order, starts[i] where nodes[i] begins.
function textIndex(doc) {
    const nodes = [], starts = [];
    let text = "";
    const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT, {
        acceptNode: (n) => !n.parentElement || n.parentElement.closest('script,style,noscript,[aria-hidden="true"]')
            ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT,
    });
    for (let node; (node = walker.nextNode());) { starts.push(text.length); nodes.push(node); text += node.nodeValue; }
    return { doc, nodes, starts, text };
}

// SavedPageScript's bestMatch, rule for rule (keep the two the same): the copy of the quote whose
// context matches best, ties broken by nearness to the saved progression.
function bestMatch(haystack, quote, before, after, progression) {
    if (!quote) return -1;
    let best = -1, bestRank = -Infinity;
    for (let at = haystack.indexOf(quote); at >= 0; at = haystack.indexOf(quote, at + 1)) {
        let score = 0, k;
        for (k = 1; k <= Math.min(before.length, at); k++) { if (before[before.length - k] !== haystack[at - k]) break; score++; }
        for (k = 0; k < Math.min(after.length, haystack.length - at - quote.length); k++) { if (after[k] !== haystack[at + quote.length + k]) break; score++; }
        const rank = score * 2 - Math.abs(at / Math.max(1, haystack.length) - (progression || 0));
        if (rank > bestRank) { bestRank = rank; best = at; }
    }
    return best;
}

// A mark's place as a Readium domRange (each end: its text node's parent element, the node's
// place among that element's own text nodes, the offset in it), or null when the text is not here.
// shortcut: no whitespace-collapsed second try as the page script has; such a mark keeps the text-only locator.
function markRange(index, mark) {
    const at = bestMatch(index.text, mark.highlight || "", mark.before || "", mark.after || "", mark.progression);
    if (at < 0) return null;
    const generator = index.doc.defaultView && index.doc.defaultView._readium_cssSelectorGenerator;
    if (!generator) return null;
    // The end is kept in the node the quote ends in, not at the next node's start.
    const point = (offset, end) => {
        let i = 0;
        while (i + 1 < index.nodes.length && (end ? index.starts[i + 1] < offset : index.starts[i + 1] <= offset)) i++;
        const node = index.nodes[i], parent = node.parentElement;
        const textNodeIndex = [...parent.childNodes].filter((n) => n.nodeType === Node.TEXT_NODE).indexOf(node);
        return { cssSelector: generator.getCssSelector(parent), textNodeIndex, charOffset: offset - index.starts[i] };
    };
    try { return { start: point(at, false), end: point(at + mark.highlight.length, true) }; } catch (_) { return null; }
}

// A PDF opens with pdf.js (pdf-glue.mjs, its own chunk: fetched only now). The reader's Contents
// is its outline; a page is a position, so the footer counts pages ("Page 12 of 300").
async function openPdf(json, manifestUrl) {
    dropNavigator();
    publication = null;
    manifestAddress = manifestUrl;
    const packed = await bookFile(new URL(json.readingOrder[0].href, manifestUrl).href);
    if (!packed) throw new Error("PDF not found in the book store");
    const { openPdf: open } = await import("./pdf-glue.mjs");
    const opened = await open(await packed.blob(), {
        onPage: (page) => { if (onPosition) onPosition("pdf", "application/pdf", null, 0, page, -1); },
        onTap: (x, y) => { if (onTap) onTap(x, y); },
        composeTook: () => stripTaken,
        wheelTaken: () => wheelTaken,
    });
    pdf = opened;
    globalThis.parrotReader.toc = opened.toc;
    globalThis.parrotReader.readingOrder = ["pdf"];
    globalThis.parrotReader.language = null;
    globalThis.parrotReader.positions = Array.from({ length: opened.pages }, (_, i) => ({ href: "pdf", locations: { position: i + 1 } }));
    globalThis.parrotReader.pdfPages = opened.pages;
}

function createPdfView(initialLocatorJson, background) {
    dropNavigator();
    const page = initialLocatorJson ? JSON.parse(initialLocatorJson).locations?.position : null;
    const mine = host = pdf.createView(page, background);
    // Under Compose's canvas, as the EPUB page is (createView), once Compose has put it on the page.
    const waiting = setInterval(() => {
        if (host !== mine) return clearInterval(waiting);
        if (!mine.isConnected) return;
        clearInterval(waiting);
        underCanvas(mine);
        setInput(true);
    }, 50);
    return mine;
}

// Compose puts HTML elements in a layer above its canvas, which would hide every bar, sheet and
// dialog drawn over the page. Moves that layer under the canvas instead; the reader view clears
// the canvas there so the page shows through, as on iPhone.
// shortcut: relies on how Compose 1.12 nests that layer (element > box > layer).
function underCanvas(element) {
    const layer = element.parentElement && element.parentElement.parentElement;
    if (!layer) return;
    layer.style.zIndex = "-1";
    if (layer.parentElement) layer.parentElement.style.isolation = "isolate";
    const shadowHost = layer.parentElement && layer.parentElement.firstElementChild;
    canvas = (shadowHost && shadowHost.shadowRoot && shadowHost.shadowRoot.querySelector("canvas")) || null;
}

// The page frame that is showing. shortcut: the first current frame; a two-page spread has two.
function pageWindow() {
    const frame = navigator && navigator._cframes[0];
    return (frame && frame.iframe && frame.iframe.contentWindow) || null;
}

function spokenPage(href) {
    if (!href || !manifestAddress) return null;
    let target;
    try { target = new URL(href, manifestAddress); } catch (_) { return null; }
    const path = canonical(target.pathname);
    for (const frame of navigator?._cframes ?? []) {
        const page = frame?.iframe?.contentWindow;
        try {
            // Readium injects the resource URL into the frame. The navigator's locator can
            // lag behind the frame, and on a fixed spread it may name the other page.
            const resource = page?.document.querySelector('base[data-readium="true"]')?.getAttribute("href");
            if (!resource) continue;
            const rendered = new URL(resource);
            // The book cache identifies files by origin and canonical path.
            if (rendered.origin === target.origin && canonical(rendered.pathname) === path) return page;
        } catch (_) { /* The frame may still be loading. */ }
    }
    return null;
}

export function installParrotReader() {
    globalThis.parrotReader = Object.assign(globalThis.parrotReader || {}, reader);
    globalThis.parrotReader.sameSpot = sameSpot; // spike aids, for web/tools/resize-place-check.mjs
    globalThis.parrotReader.navigator = () => navigator;
    installParrotSpeech();
    installParrotVoices();
    installParrotMedia(bookFile);
    globalThis.parrotReader.speechLog = globalThis.parrotSpeech ? globalThis.parrotSpeech.log : []; // spike aid
}
