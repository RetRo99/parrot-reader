// The Display preview: a second Readium web navigator on Android's sample chapter, given the same
// preferences the reader is given (ReaderSettingsPreview.wasmJs.kt). Installs
// globalThis.parrotPreview. The chapter and its stylesheet are copied out of sample.epub by
// web/app's build into reader-preview/; they are ours, not a book, so they are fetched as plain
// files and not through the book cache. The page takes no presses: it sits under the Compose
// canvas, which keeps them (see "Who gets a press" in reader-glue.mjs).
import { Locator, Manifest, Publication, HttpFetcher } from "@readium/shared";
import { EpubNavigator, EpubPreferences } from "@readium/navigator";
import { alignPage, splitPreferences, styleMark, teardown } from "./reader-glue.mjs";

const CHAPTER = { href: "chapter.xhtml", type: "application/xhtml+xml" };
const SPOKEN = "Words found their rhythm, and the room seemed to lean in.";

let host = null, navigator = null, align = null, mark = null;

// The settings as Readium takes them; "align" is ours, as in reader-glue.mjs.
function preferences(json) {
    const split = splitPreferences(json);
    align = split.align;
    return split.rest;
}

function frameDocuments() {
    const out = [];
    if (host) for (const frame of host.querySelectorAll("iframe")) {
        try { if (frame.contentDocument && frame.contentDocument.body) out.push(frame.contentDocument); } catch (_) {}
    }
    return out;
}

// Readium writes its alignment again when the chapter loads: set centred or end text, and the read-aloud
// mark, after every load and every change.
function dressPage() {
    for (const page of frameDocuments()) {
        alignPage(page, align);
        showMark(page);
    }
}

// The sentence read-aloud would be speaking, marked the way the reader marks it (reader-glue.mjs
// showSentence: a highlight colour, an underline colour or both).
function showMark(page) {
    let span = page.getElementById("parrot-preview-spoken");
    if (!span) {
        const walker = page.createTreeWalker(page.body, NodeFilter.SHOW_TEXT);
        for (let node = walker.nextNode(); node; node = walker.nextNode()) {
            const at = node.data.indexOf(SPOKEN);
            if (at < 0) continue;
            const range = page.createRange();
            range.setStart(node, at);
            range.setEnd(node, at + SPOKEN.length);
            span = page.createElement("span");
            span.id = "parrot-preview-spoken";
            range.surroundContents(span);
            break;
        }
    }
    if (span) styleMark(span, mark);
}

globalThis.parrotPreview = {
    // The element the preview draws into; the Kotlin side places it.
    create(preferencesJson, background) {
        this.close();
        host = document.createElement("div");
        host.style.cssText = "width:100%;height:100%;display:flex;justify-content:center;";
        host.style.background = background || "transparent";
        const container = document.createElement("div");
        container.className = "parrot-preview-page"; // reader-fit.mjs gives its frames their font
        container.style.cssText = "width:100%;height:100%;";
        host.appendChild(container);

        // The app's files sit under its base (index.html), whatever page address shows (/book/...).
        const address = new URL("reader-preview/manifest.json", document.baseURI).href;
        const manifest = Manifest.deserialize({
            metadata: { title: "Sample page", languages: ["en"] },
            links: [], readingOrder: [CHAPTER],
        });
        manifest.setSelfLink(address);
        const publication = new Publication({ manifest, fetcher: new HttpFetcher((input, init) => fetch(input, init), address) });
        const first = Locator.deserialize({ ...CHAPTER, locations: { position: 1, progression: 0, totalProgression: 0 } });
        const mine = new EpubNavigator(container, publication, { frameLoaded: () => setTimeout(dressPage) },
            [first], first, { preferences: preferences(preferencesJson), defaults: {} });
        navigator = mine;
        const placed = host;
        // The navigator measures its container: wait until Compose has put it on the page.
        const waiting = setInterval(() => {
            if (navigator !== mine) return clearInterval(waiting);
            if (!container.isConnected) return;
            clearInterval(waiting);
            // Compose puts HTML elements in a layer above its canvas; move it under, as the reader
            // does (reader-glue.mjs createView), so the Display sheet draws over the page.
            // shortcut: relies on how Compose 1.12 nests that layer (element > box > layer).
            const layer = placed.parentElement && placed.parentElement.parentElement;
            if (layer) {
                layer.style.zIndex = "-1";
                if (layer.parentElement) layer.parentElement.style.isolation = "isolate";
            }
            mine.load().then(dressPage).catch((error) => console.error("PARROTWEB preview load failed: " + error));
        }, 50);
        return host;
    },

    set(preferencesJson, background) {
        if (host) host.style.background = background || "transparent";
        if (navigator) navigator.submitPreferences(new EpubPreferences(preferences(preferencesJson))).then(dressPage)
            .catch((error) => console.error("PARROTWEB preview settings failed: " + error));
    },

    // {highlight, underline} colours, or null for no mark.
    mark(styleJson) {
        mark = styleJson ? JSON.parse(styleJson) : null;
        dressPage();
    },

    // As the reader's: reader-glue.mjs dropNavigator and teardown explain.
    close() {
        if (navigator) teardown(navigator, host, "preview");
        navigator = null;
        host = null;
    },
};
