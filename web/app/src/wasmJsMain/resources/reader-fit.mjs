// The web reader's fonts, keys and "share of the book", behind globalThis.parrotReaderFit.
// Kept apart from reader-glue.mjs: this file finds the page frames itself.
import { chapterStarts, locateProgression } from "./reader-progress.mjs";

// ---- Fonts ---------------------------------------------------------------------------------
// Family as the font list names it -> file under reader-fonts/ (copied in by web/app's build:
// the first three from Readium's Android navigator, the rest from the Android app's assets).
const FILES = {
    "AccessibleDfA": "AccessibleDfA.otf",
    "IA Writer Duospace": "iAWriterDuospace-Regular.ttf",
    "OpenDyslexic": "OpenDyslexic-Regular.otf",
    "Droid Sans": "DroidSans.ttf",
    "Atkinson Hyperlegible": "AtkinsonHyperlegible-Regular.ttf",
    "Literata": "Literata.ttf",
    "Merriweather": "Merriweather.ttf",
    "Source Serif 4": "SourceSerif4.ttf",
    "Noto Sans": "NotoSans.ttf",
    "Noto Serif": "NotoSerif.ttf",
};
// The variable files' wght axis (fvar min max), as Android declares it: without it the face
// claims 400 only and bold is faked. Added fonts get nothing (a static file given a range would
// lose bold). BundledFontWeightsTest keeps this in step with the files.
const WEIGHTS = {
    "Literata": "200 900",
    "Merriweather": "300 900",
    "Source Serif 4": "200 900",
    "Noto Sans": "100 900",
    "Noto Serif": "100 900",
};
// A static family's bold file, added as the family's 700 face.
const BOLD = { "Droid Sans": "DroidSans-Bold.ttf" };
const CACHE = "parrot-fonts";             // the fonts the reader added, kept across reloads
const ADDED = /^UserFont-/;               // their families (WebReaderFontImportManager)
const added = (family) => "reader-fonts/user/" + encodeURIComponent(family);
const bytes = new Map();                  // family -> promise of the file's bytes, or of null
const dressed = new WeakMap();            // frame document -> families it has been given

function load(family, file = FILES[family]) {
    const key = file || family;
    if (!bytes.has(key)) bytes.set(key, (async () => {
        const response = file ? await fetch("reader-fonts/" + file)
            : await (await caches.open(CACHE)).match(added(family));
        return response && response.ok ? await response.arrayBuffer() : null;
    })().catch((error) => { console.error("PARROTWEB font " + key + " failed: " + error); return null; }));
    return bytes.get(key);
}

// Gives a page frame the font Readium was told to use, when it is one that comes from a file.
// The face is made from the file's bytes: the frames' content policy allows a font address only
// as blob or data, and bytes need no address. A file that is gone leaves the browser's fallback.
function dress(page) {
    const family = page.documentElement.style.getPropertyValue("--USER__fontFamily").trim().replace(/^"|"$/g, "");
    if (!FILES[family] && !ADDED.test(family)) return;
    let has = dressed.get(page);
    if (!has) dressed.set(page, has = new Set());
    if (has.has(family)) return;
    has.add(family);
    const files = [[load(family), WEIGHTS[family] ? { weight: WEIGHTS[family] } : {}]];
    if (BOLD[family]) files.push([load(family, BOLD[family]), { weight: "700" }]);
    Promise.all(files.map(([data]) => data)).then((datas) => {
        if (!datas[0] || !page.defaultView) return;
        const faces = datas.flatMap((data, i) => data ? [new page.defaultView.FontFace(family, data, files[i][1])] : []);
        // Readium may have placed the page already. When the new letters change the chapter's
        // length it keeps the pixel offset, which is another place: keep the share instead.
        const keep = share(page);
        faces.forEach((face) => page.fonts.add(face));
        return Promise.all(faces.map((face) => face.loaded)).then(() => afterLayout(page, () => keep.restore()));
    }).catch((error) => console.error("PARROTWEB font " + family + " not usable: " + error));
}

// How far into the chapter the page frame is shown, and a way to show that share again.
function share(page) {
    const scroller = page.scrollingElement, wide = page.defaultView.innerWidth, high = page.defaultView.innerHeight;
    const across = scroller.scrollWidth > wide + 1;
    // A right-to-left book's pages run leftwards: its scrollLeft goes from 0 down to minus the room.
    const way = page.defaultView.getComputedStyle(scroller).direction === "rtl" ? -1 : 1;
    const room = () => across ? scroller.scrollWidth - wide : scroller.scrollHeight - high;
    const offset = () => across ? way * scroller.scrollLeft : scroller.scrollTop;
    const was = offset(), at = room() > 0 ? was / room() : 0;
    return {
        restore() {
            if (Math.abs(offset() - was) > (across ? wide : high) / 2) return; // Readium moved since: its place stands
            if (across) scroller.scrollLeft = way * Math.round(at * room() / wide) * wide; // on a page boundary
            else scroller.scrollTop = at * room();
        },
    };
}

// Runs after the browser has laid the page out again, and after Readium's own size handling.
function afterLayout(page, run) {
    page.defaultView.requestAnimationFrame(() => page.defaultView.requestAnimationFrame(() => setTimeout(run, 50)));
}

// ---- Keys ----------------------------------------------------------------------------------
// A key pressed while a page frame has the keyboard never reaches Compose, which listens on its
// canvas. Send Compose a copy: it then decides as if the app had the keyboard (the reader turns
// the page; a text field or an open sheet holds Compose's focus and nothing turns).
let canvas = null;
function composeCanvas() {
    if (canvas && canvas.isConnected) return canvas;
    for (const element of document.querySelectorAll("#root *")) {
        canvas = element.shadowRoot && element.shadowRoot.querySelector("canvas");
        if (canvas) return canvas;
    }
    return null;
}

function passKey(event) {
    // Ctrl/Cmd+F is the reader's: the browser's find would scroll the paged book out of place.
    const find = (event.ctrlKey || event.metaKey) && !event.altKey && event.code === "KeyF";
    const returnToPlace = event.altKey && !event.ctrlKey && !event.metaKey && event.key === "ArrowLeft";
    if (event.isComposing || !find && !returnToPlace && (event.ctrlKey || event.metaKey || event.altKey)) return;
    // Typing into a form field of the book stays in the book.
    if (event.target && event.target.closest && event.target.closest("input, textarea, select, [contenteditable]")) return;
    // Compose uses Enter to toggle its controls; a focused link needs the browser's click.
    if (event.key === "Enter" && event.target?.closest?.("a[href]")) return;
    const to = composeCanvas();
    if (!to) return;
    // Tab is the browser's (screen-reader.mjs) and never reaches Compose: say it was pressed on
    // the page, so hidden reader controls come back for it to move into.
    if (event.key === "Tab" && event.type === "keydown" && controlsWatcher) controlsWatcher("tab");
    const copy = new KeyboardEvent(event.type, {
        key: event.key, code: event.code, keyCode: event.keyCode, which: event.which, location: event.location,
        repeat: event.repeat, shiftKey: event.shiftKey, ctrlKey: find && event.ctrlKey, metaKey: find && event.metaKey,
        altKey: returnToPlace,
        bubbles: true, cancelable: true, composed: true,
    });
    if (!to.dispatchEvent(copy)) event.preventDefault(); // Compose used it
}

const keyed = new WeakSet(); // frame documents that already pass their keys on

// The reader controls' watcher (ReaderWindow.wasmJs.kt): "tab" for Tab pressed on the page, "in" and
// "out" for the browser's focus coming onto and leaving Compose's controls (its semantics tree:
// screen-reader.mjs focuses those elements, and Compose never hears of it).
let controlsWatcher = null;
const onControls = () => {
    const active = composeCanvas()?.getRootNode().activeElement;
    return !!active && active.tagName !== "CANVAS" && !!active.closest?.("#cmp_a11y_root");
};
const reportFocus = () => {
    if (controlsWatcher) setTimeout(() => controlsWatcher && controlsWatcher(onControls() ? "in" : "out"), 0);
};
for (const type of ["focusin", "focusout"]) document.addEventListener(type, reportFocus, true);
// A move inside Compose's shadow root (the canvas to a control, as Reader settings closes) never
// reaches the document: its own listeners too, once it is there.
const focusRoots = new WeakSet();

// Readium loads another chapter into the same frame and changes the font in place, without
// telling anyone: look at the page frames when one loads (early, before Readium places the page,
// when the font's bytes are at hand) and regularly, as reader-glue.mjs does.
function look() {
    for (const frame of document.querySelectorAll(".parrot-reader-page iframe, .parrot-preview-page iframe")) {
        let page = null;
        try { page = frame.contentDocument; } catch (_) {}
        if (!page || !page.documentElement) continue;
        dress(page);
        if (keyed.has(page)) continue;
        keyed.add(page);
        page.addEventListener("keydown", passKey, true);
        page.addEventListener("keyup", passKey, true);
    }
}
setInterval(look, 250);
// When the page frame that had the keyboard is taken away (Readium swaps frames at a chapter
// change), the keyboard falls to the page's body, which Compose does not hear either.
window.addEventListener("keydown", (event) => { if (event.target === document.body) passKey(event); }, true);
window.addEventListener("keyup", (event) => { if (event.target === document.body) passKey(event); }, true);
document.addEventListener("load", (event) => { if (event.target.tagName === "IFRAME") look(); }, true);

globalThis.parrotReaderFit = {
    // One watcher at a time, the reader on screen; null stops it.
    watchControls(callback) {
        controlsWatcher = callback;
        const root = composeCanvas()?.getRootNode();
        if (root && root !== document && !focusRoots.has(root)) {
            focusRoots.add(root);
            for (const type of ["focusin", "focusout"]) root.addEventListener(type, reportFocus, true);
        }
    },
    // The keyboard onto the reader's controls (the skip button, reader-glue.mjs): they come back,
    // and the first of them takes the focus once Compose has put them in its tree.
    focusControls() {
        if (controlsWatcher) controlsWatcher("tab");
        setTimeout(() => {
            const root = composeCanvas()?.getRootNode().getElementById?.("cmp_a11y_root");
            const first = root && [...root.querySelectorAll("*")].find((element) => element.tabIndex >= 0);
            if (first) first.focus();
        }, 300);
    },
    // Keeps a font file the reader picked; answers the address it is kept under.
    async keepFont(family, file) {
        if (!file.size) throw new Error("Font file is empty");
        await (await caches.open(CACHE)).put(added(family), new Response(file));
        bytes.delete(family);
        return added(family);
    },
    // The bytes of a font the reader can use (a file of ours or one the reader added), for the
    // Display font chips; null for a family that comes from no file, or a file that is gone.
    fontBytes(family) {
        return FILES[family] || ADDED.test(family) ? load(family).then((data) => data && new Int8Array(data)) : Promise.resolve(null);
    },
    // A font chip's name as the browser draws it in a family it gives the page from no file
    // (serif, cursive, ...), for Compose, which can draw only faces it has the bytes of.
    drawLabel(text, family, px, color) {
        const pen = document.createElement("canvas").getContext("2d"), font = `${px}px ${family}`;
        pen.font = font;
        const size = pen.measureText(text);
        pen.canvas.width = Math.max(1, Math.ceil(size.width));
        pen.canvas.height = Math.max(1, Math.ceil(size.fontBoundingBoxAscent + size.fontBoundingBoxDescent));
        pen.font = font; // a canvas forgets its pen when resized
        pen.fillStyle = color;
        pen.fillText(text, 0, size.fontBoundingBoxAscent);
        const { width, height } = pen.canvas;
        return { width, height, data: pen.getImageData(0, 0, width, height).data };
    },
    // Removing an added font (WebReaderFontImportManager.removeFont).
    async dropFont(family) {
        bytes.delete(family);
        return (await caches.open(CACHE)).delete(added(family));
    },

    // ---- A share of the book, from the open book's position list ----
    chapterStarts() {
        return JSON.stringify(chapterStarts(globalThis.parrotReader.positions || [], globalThis.parrotReader.readingOrder || []));
    },
    locate(share) {
        const place = locateProgression(globalThis.parrotReader.positions || [], share);
        return place && JSON.stringify(place);
    },
};
