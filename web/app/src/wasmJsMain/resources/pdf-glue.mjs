// PDF books on web (plan docs/pdf-comics-plan.md, run P3): pdf.js draws the pages, top to bottom and
// fit to the reader's width, as Android's PDF reader does. reader-glue.mjs and book-import.mjs load
// this file with import(), so pdf.js and its worker come only when a PDF is opened or imported.
// The worker is a file of this site's own ('self' in the page's content policy); pdf.js 6 needs no eval.
import { getDocument, GlobalWorkerOptions } from "pdfjs-dist/build/pdf.min.mjs";
import { pageText } from "./pdf-text.mjs";
import { pageTextsOf } from "./pdf-excerpt.mjs";

const GAP = 8; // px between pages, as Android's 8 dp

let worker = null;
function ensureWorker() {
    if (!worker) {
        worker = new Worker(new URL("pdfjs-dist/build/pdf.worker.min.mjs", import.meta.url), { type: "module" });
        GlobalWorkerOptions.workerPort = worker;
    }
}
function load(blob) {
    ensureWorker();
    return blob.arrayBuffer().then((bytes) => getDocument({ data: new Uint8Array(bytes), enableXfa: false }).promise);
}

// Draws `page` `width` CSS px wide into a new canvas, at the screen's pixel density.
async function draw(page, width, density = 1) {
    const base = page.getViewport({ scale: 1 });
    const viewport = page.getViewport({ scale: (width / base.width) * density });
    const canvas = document.createElement("canvas");
    canvas.width = Math.floor(viewport.width);
    canvas.height = Math.floor(viewport.height);
    const task = page.render({ canvas, canvasContext: canvas.getContext("2d"), viewport });
    await task.promise;
    return canvas;
}

// For the import (book-import.mjs): title, author, page count and a page-1 cover, or `protected`
// when the PDF needs a password to open (Android refuses it as protected, with Pdfium).
export async function describePdf(blob) {
    let doc;
    try {
        doc = await load(blob);
    } catch (error) {
        if (error && error.name === "PasswordException") return { protected: true };
        throw error;
    }
    try {
        const { info } = await doc.getMetadata().catch(() => ({ info: {} }));
        const text = (value) => (typeof value === "string" && value.trim()) || null;
        const canvas = await draw(await doc.getPage(1), 480);
        const cover = await new Promise((done) => canvas.toBlob(done, "image/jpeg", 0.85));
        return { title: text(info && info.Title), author: text(info && info.Author), pages: doc.numPages, cover };
    } finally {
        doc.loadingTask.destroy(); // pdf.js 6: a document is let go through its loading task
    }
}

// The text of a PDF's first `count` pages, one string per page (the book card's first lines, book-import.mjs pdfPageTexts); null when the PDF
// needs a password, false for "text preview unavailable" (over the size cap, or not done in time; pdf-excerpt.mjs). `signal` aborts the read
// and lets its loading task go (Kotlin gave up on it).
export function pageTexts(blob, count, signal) {
    return pageTextsOf({
        blob, count, signal, pageText,
        open: (bytes) => { ensureWorker(); return getDocument({ data: bytes, enableXfa: false }); },
    });
}

// The outline as the reader's Contents: flat, in reading order, each entry's page in its href
// ("book.pdf#page=12", Readium's way of naming a PDF page; WebEpubReaderBridge.kt reads it back).
// Not "pdf#...": the shared Contents would match every entry to the saved href "pdf" and show the
// first chapter's title; on Android too the entries name the file, and the title comes from the outline.
async function outline(doc) {
    const out = [];
    const walk = async (items, level) => {
        for (const item of items || []) {
            let page = null;
            try {
                const dest = typeof item.dest === "string" ? await doc.getDestination(item.dest) : item.dest;
                const target = Array.isArray(dest) ? dest[0] : null;
                page = Number.isInteger(target) ? target + 1 : target ? (await doc.getPageIndex(target)) + 1 : null;
            } catch (_) { page = null; }
            if (page) out.push({ href: "book.pdf#page=" + page, title: (item.title || "").trim(), level });
            await walk(item.items, level + 1);
        }
    };
    await walk(await doc.getOutline().catch(() => null), 0);
    return out;
}

// The open PDF. `hooks`: onPage(page) when the page shown changes, onTap(x, y) with a tap's point
// as fractions of the reader area, composeTook() and wheelTaken() whether a Compose control took
// the last press or turn of the wheel.
export async function openPdf(blob, hooks) {
    const doc = await load(blob);
    const count = doc.numPages;
    const firstSize = (await doc.getPage(1)).getViewport({ scale: 1 });
    const ratio = firstSize.height / firstSize.width; // until a page is drawn, every page is shaped like page 1
    let host = null, scroller = null, slots = [], watcher = null;
    let shown = null;      // the page last reported, kept across views
    let givenPage = null;  // the page the app last asked a view to start at
    let pending = null;    // a page asked for before the view had its size
    let reported = false;  // this view has reported its page

    const ready = () => !!scroller && scroller.clientHeight > 0;
    // The page at a quarter of the way down the view: a page gone to has its top at the view's top.
    const pageAt = () => {
        const line = scroller.scrollTop + scroller.clientHeight / 4;
        let low = 0, high = slots.length - 1;
        while (low < high) {
            const mid = (low + high + 1) >> 1;
            if (slots[mid].offsetTop <= line) low = mid; else high = mid - 1;
        }
        return low + 1;
    };
    const report = () => {
        if (!ready()) return;
        const page = pageAt();
        if (reported && page === shown) return;
        reported = true;
        shown = page;
        hooks.onPage(page);
    };
    const clamp = (page) => Math.min(Math.max(1, Math.round(page) || 1), count);
    const go = (page) => {
        if (!ready()) { pending = clamp(page); return; }
        scroller.scrollTop = slots[clamp(page) - 1].offsetTop;
        report();
    };

    async function show(slot, index) {
        if (slot.drawing || slot.querySelector("canvas")) return;
        slot.drawing = true;
        try {
            const page = await doc.getPage(index + 1);
            const size = page.getViewport({ scale: 1 });
            slot.style.aspectRatio = size.width + " / " + size.height;
            const canvas = await draw(page, slot.clientWidth || scroller.clientWidth, window.devicePixelRatio || 1);
            canvas.style.cssText = "width:100%;height:100%;display:block;";
            if (slot.isConnected && slot.wanted) slot.replaceChildren(canvas);
        } catch (error) {
            console.error("PARROTWEB pdf page " + (index + 1) + " not drawn: " + error);
        } finally {
            slot.drawing = false;
        }
    }

    return {
        pages: count,
        toc: await outline(doc),
        createView(initialPage, background) {
            this.dropView();
            // The same starting place as last time means the view is only being rebuilt (Display
            // closed): the reader is where it left off, as for EPUB (reader-glue.mjs).
            pending = clamp(initialPage === givenPage && shown ? shown : initialPage || 1);
            givenPage = initialPage;
            reported = false;
            host = document.createElement("div");
            host.className = "parrot-reader-page parrot-pdf ph-no-capture"; // session replay: blank box
            host.style.cssText = "width:100%;height:100%;position:relative;";
            host.style.background = background || "transparent";
            const view = scroller = document.createElement("div");
            view.style.cssText = "position:absolute;inset:0;overflow-y:auto;overflow-x:hidden;overscroll-behavior:contain;"
                + "display:flex;flex-direction:column;gap:" + GAP + "px;";
            slots = Array.from({ length: count }, () => {
                const slot = document.createElement("div");
                slot.style.cssText = "flex:none;width:100%;background:#fff;aspect-ratio:1 / " + ratio + ";";
                return slot;
            });
            view.append(...slots);
            host.append(view);
            // Pages near the view are drawn, the others let go of their pictures.
            const near = new IntersectionObserver((entries) => {
                for (const entry of entries) {
                    const slot = entry.target;
                    slot.wanted = entry.isIntersecting;
                    if (entry.isIntersecting) show(slot, slots.indexOf(slot));
                    else slot.replaceChildren();
                }
            }, { root: view, rootMargin: "100% 0px" });
            for (const slot of slots) near.observe(slot);
            let frame = 0;
            view.addEventListener("scroll", () => { cancelAnimationFrame(frame); frame = requestAnimationFrame(report); }, { passive: true });
            // Once the view has its size it goes to its page; a width change redraws the pages at the
            // new width and keeps the page.
            let width = 0;
            const sizes = new ResizeObserver(() => {
                if (view !== scroller || !ready() || view.clientWidth === width) return;
                const redraw = width !== 0;
                width = view.clientWidth;
                if (redraw) for (const slot of slots) if (slot.wanted) { slot.replaceChildren(); show(slot, slots.indexOf(slot)); }
                const page = pending ?? shown ?? 1;
                pending = null;
                go(page);
            });
            sizes.observe(view);
            // A press on a page that no Compose control took is a tap for the app (turn the page,
            // show the bars). Not a click with no press (detail 0): a key's or a screen reader's.
            host.addEventListener("click", (event) => {
                if (event.detail === 0 || hooks.composeTook()) return;
                const box = host.getBoundingClientRect();
                hooks.onTap((event.clientX - box.left) / (box.width || 1), (event.clientY - box.top) / (box.height || 1));
            });
            // The browser does not scroll an element under Compose's canvas by itself (as with the
            // EPUB page frames, reader-glue.mjs wheelScroll): the wheel is applied here.
            view.addEventListener("wheel", (event) => {
                if (event.ctrlKey || hooks.wheelTaken()) return;
                event.preventDefault();
                const unit = event.deltaMode === 1 ? 40 : event.deltaMode === 2 ? view.clientHeight : 1;
                view.scrollBy(event.deltaX * unit, event.deltaY * unit);
            }, { passive: false });
            // Nor by a finger: one finger drags the pages and lets them glide on when it lets go.
            let fingerY = null, speed = 0, movedAt = 0, glide = 0;
            view.addEventListener("touchstart", (event) => {
                cancelAnimationFrame(glide);
                fingerY = event.touches.length === 1 ? event.touches[0].clientY : null;
                speed = 0; movedAt = performance.now();
            }, { passive: true });
            view.addEventListener("touchmove", (event) => {
                if (fingerY === null || event.touches.length !== 1) return;
                const y = event.touches[0].clientY, now = performance.now();
                view.scrollTop += fingerY - y;
                speed = (fingerY - y) / Math.max(1, now - movedAt); // px per ms
                fingerY = y; movedAt = now;
            }, { passive: true });
            view.addEventListener("touchend", () => {
                if (fingerY === null) return;
                fingerY = null;
                if (performance.now() - movedAt > 100) return; // held still before letting go
                let last = performance.now();
                const step = (now) => {
                    speed *= Math.pow(0.995, now - last); // about 0.3 s to slow to a stop
                    view.scrollTop += speed * (now - last);
                    last = now;
                    if (Math.abs(speed) > 0.02) glide = requestAnimationFrame(step);
                };
                glide = requestAnimationFrame(step);
            }, { passive: true });
            watcher = { near, sizes };
            return host;
        },
        dropView() {
            if (watcher) { watcher.near.disconnect(); watcher.sizes.disconnect(); watcher = null; }
            for (const slot of slots) slot.replaceChildren();
            host = scroller = null;
            slots = [];
        },
        setBackground(background) { if (host) host.style.background = background || "transparent"; },
        go,
        // A page taller than the view (a wide window) is read down to its end before the next one.
        next() {
            if (!ready()) return;
            const slot = slots[pageAt() - 1], bottom = slot.offsetTop + slot.offsetHeight;
            const end = scroller.scrollTop + scroller.clientHeight;
            if (bottom > end + 1) scroller.scrollTop = Math.min(bottom - scroller.clientHeight, scroller.scrollTop + scroller.clientHeight * 0.9);
            else go(pageAt() + 1);
        },
        previous() {
            if (!ready()) return;
            const page = pageAt(), slot = slots[page - 1];
            if (slot.offsetTop < scroller.scrollTop - 1) {
                scroller.scrollTop = Math.max(slot.offsetTop, scroller.scrollTop - scroller.clientHeight * 0.9);
            } else if (page > 1) {
                const before = slots[page - 2];
                scroller.scrollTop = Math.max(before.offsetTop, before.offsetTop + before.offsetHeight - scroller.clientHeight);
            }
        },
        close() {
            this.dropView();
            doc.loadingTask.destroy(); // pdf.js 6: a document is let go through its loading task
        },
    };
}
