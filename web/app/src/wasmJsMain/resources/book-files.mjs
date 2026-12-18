// Spike: answers addresses under /books/ from the book's cache in Cache Storage (filled by
// book-import.mjs), so nothing a book needs is asked of the network.
//
// Readium shows each chapter as a blob document in a frame. What such a frame loads by itself
// (pictures, stylesheets, fonts, media) reaches neither this function nor a service worker. So a
// chapter is handed out with each of those references already replaced by a blob address made
// from the cache; Readium's content policy for the frame allows blob addresses.
//
// The frame is of the app's own origin and may run scripts (Readium needs both), so a chapter is
// also handed out with nothing of its own that could run: see chapter() and POLICY.
import createDOMPurify from "dompurify";

// Lets the app's own inline script into a chapter's frame (reader-glue.mjs run()). Made anew on
// every page load, so a book cannot carry it. The page's policy names the same one (page-policy.js),
// since a chapter inherits that policy too; without the page's (node self-checks) one of its own.
export const pageScriptNonce = globalThis.parrotPageNonce || crypto.randomUUID().replace(/-/g, "");

// The chapter's own content policy. Policies add up with Readium's, which allows inline scripts:
// with this one no inline script, event attribute or "javascript:" address of a book runs even
// if the cleaning in chapter() missed it, and nothing loads from anywhere but this book's blobs.
// Readium's own scripts and styles are blob addresses.
export const POLICY = "default-src 'none'; script-src blob: 'nonce-" + pageScriptNonce + "'; style-src blob: 'unsafe-inline'; " +
    "img-src blob: data:; font-src blob: data:; media-src blob:; form-action 'none'";

const blobs = new Map(); // address of a book's file -> promise of its blob address (null: no such file)

// A media type as Readium reads it (@readium/shared MediaType.ts: every white space removed, case
// and parameters ignored). Read any other way, "application/xhtml +xml" would be a page to
// Readium and a plain file here.
const essence = (type) => (type || "").replace(/\s/g, "").split(";")[0].toLowerCase();
const PAGE = /^(text\/html|application\/xhtml\+xml)$/;
// The types a blob of a book's file may have: none of them is shown as a document if the person
// opens the blob in a tab of its own (it is of the app's origin). SVG is cleaned first (svg()).
const PASSIVE = /^(image\/(?!svg)|audio\/|video\/|font\/)[\w.+-]+$/;

// One spelling per path, however it was escaped ("a b", "a%20b", "[1]", "%5B1%5D").
export function canonical(path) {
    return path.split("/").map((part) => {
        try { return encodeURIComponent(decodeURIComponent(part)); } catch (_) { return part; }
    }).join("/");
}

// The address the importer stored a file under and the name of its book's cache; nothing for an
// address outside /books/.
function place(url) {
    const book = url.origin === location.origin && /^\/books\/([^/]+)\//.exec(url.pathname);
    return book ? { address: url.origin + canonical(url.pathname), cacheName: "parrot-book-" + book[1] } : null;
}

async function makeBlob(at, sheet, chain) {
    const hit = await caches.match(at.address, { cacheName: at.cacheName });
    if (!hit) return null;
    const type = essence(hit.headers.get("Content-Type"));
    // A file the book does not list has no type of its own; a stylesheet must be served as one.
    if (sheet || type === "text/css") return URL.createObjectURL(new Blob([await css(await hit.text(), at.address, [...chain, at.address])], { type: "text/css" }));
    if (type === "image/svg+xml") return URL.createObjectURL(new Blob([svg(await hit.text())], { type }));
    // Pictures, sound and fonts are recognised by their bytes; a file of another type is a download.
    return URL.createObjectURL(new Blob([await hit.blob()], { type: PASSIVE.test(type) ? type : "application/octet-stream" }));
}

// An SVG picture with nothing left that could run: an <img> runs none, but the same blob opened
// in a tab of its own would. Throws for one that cannot be read or cleaned; it is then not shown.
// Names are matched in any case (DOMPurify's lists are lower case), which only removes more.
function svg(text) {
    const doc = new DOMParser().parseFromString(text, "image/svg+xml");
    const root = doc.documentElement;
    if (doc.querySelector("parsererror") || root.localName !== "svg" || root.namespaceURI !== "http://www.w3.org/2000/svg") throw new Error("Picture cannot be read");
    for (const node of [...doc.childNodes]) if (node !== root) node.remove();
    purify.sanitize(root, { IN_PLACE: true, USE_PROFILES: { svg: true, svgFilters: true } });
    if (doc.documentElement !== root) throw new Error("Picture cannot be cleaned");
    return new XMLSerializer().serializeToString(doc);
}

// The blob address for the file of the book that `ref`, written in the file at `from`, points at.
// The reference itself when it leaves the book or names no file of it.
async function blobFor(ref, from, sheet = false, chain = []) {
    if (!ref || ref.startsWith("#")) return ref;
    let url;
    try { url = new URL(ref, from); } catch (_) { return ref; }
    const at = place(url);
    // A stylesheet that imports itself, directly or not, keeps that one reference.
    if (!at || at.cacheName !== place(new URL(from)).cacheName || chain.includes(at.address)) return ref;
    if (!blobs.has(at.address)) blobs.set(at.address, makeBlob(at, sheet, chain).catch(() => null)); // one bad file must not cost the chapter
    const made = await blobs.get(at.address);
    return made ? made + url.hash : ref;
}

// url(...) with or without quotes, after @import or not; and @import "...".
const CSS_REF = /(@import\s+)?url\(\s*(["']?)([^"')]*?)\2\s*\)|(@import\s+)(["'])([^"']*)\5/g;

// True for an address an element may load by itself: a blob made here, or a picture written out
// in the address. (A book cannot write a blob address of its own: the cleaning removes it.)
const loadable = (address) => /^(blob:|data:image\/)/i.test(address.trim());

// `min-width:32em` becomes `min-width:min(32em, 100%)`: a fixed min-width wider than the page makes the
// chapter wider than the page (QA-BUG-0725). Comments, quoted strings and anything in parentheses
// (@media (min-width:30em)) are skipped. The same rule as capFixedMinWidthsInCss (EpubMinWidthCap.kt).
const FIXED_MIN_WIDTH = /min-width(\s*:\s*)(\d*\.?\d+(?:em|rem|px|pt|pc|cm|mm|in|ch|ex))(?=\s*(?:;|\}|!|$))/iy;
export function capMinWidths(text) {
    if (!/min-width/i.test(text)) return text;
    let out = "", i = 0, depth = 0;
    while (i < text.length) {
        const c = text[i];
        let to = -1;
        if (text.startsWith("/*", i)) { const e = text.indexOf("*/", i + 2); to = e < 0 ? text.length : e + 2; }
        else if (c === '"' || c === "'") {
            to = text.length;
            for (let j = i + 1; j < text.length; j++) {
                if (text[j] === "\\") j++;
                else if (text[j] === c) { to = j + 1; break; }
                else if (text[j] === "\n") { to = j; break; }
            }
        }
        if (to >= 0) { out += text.slice(i, to); i = to; continue; }
        if (c === "(") depth++; else if (c === ")" && depth > 0) depth--;
        let m = null;
        if (depth === 0 && (c === "m" || c === "M") && (i === 0 || !/[\p{L}\p{N}_-]/u.test(text[i - 1]))) { FIXED_MIN_WIDTH.lastIndex = i; m = FIXED_MIN_WIDTH.exec(text); }
        if (!m) { out += c; i++; continue; }
        out += "min-width" + m[1] + "min(" + m[2] + ", 100%)";
        i += m[0].length;
    }
    return out;
}

// A stylesheet (a file, a style element or a style attribute) with its references replaced.
// shortcut: found by pattern, so a reference hidden by CSS escapes or written as a bare string
// (image-set("…")) is not seen here; POLICY is what stops those. Parse the CSS if that is ever
// not enough.
async function css(text, from, chain = []) {
    const made = await Promise.all([...text.matchAll(CSS_REF)].map((m) =>
        blobFor(m[3] ?? m[6], from, !!(m[1] || m[4]), chain)));
    let n = 0;
    return capMinWidths(text.replace(CSS_REF, (whole, importUrl, _q, ref, importPlain, _q2, plainRef) => {
        let to = made[n++];
        // What did not become a blob of this book would be asked of the network: taken out.
        // (Written-out data stays: a stylesheet can only use it as a picture or a font.)
        if (!/^(blob:|data:|#)/i.test(to.trim())) to = "about:invalid";
        if (to === (ref ?? plainRef)) return whole;
        return importPlain ? importPlain + '"' + to + '"' : (importUrl || "") + 'url("' + to + '")';
    }));
}

// "a.png 1x, b.png 2x": each address replaced, each descriptor kept.
async function srcset(value, from) {
    const parts = await Promise.all(value.split(",").map(async (part) => {
        const [ref, ...descriptor] = part.trim().split(/\s+/);
        return [await blobFor(ref, from), ...descriptor].join(" ");
    }));
    return parts.join(", ");
}

const XHTML_NS = "http://www.w3.org/1999/xhtml";
const purify = createDOMPurify(window);
// A name that would stand in for a property of the document (name="body") is dropped; an id is
// kept, since links inside the book point at ids.
purify.addHook("uponSanitizeAttribute", (_node, data) => {
    if (data.attrName === "name" && data.attrValue in document) data.keepAttr = false;
});
// DOMPurify keeps only elements and attributes it knows to be safe. Added: what a chapter needs
// and it leaves out. Not kept, among others: script, iframe, object, embed, base, SVG use,
// foreignObject and animation, every on… attribute, http-equiv, srcdoc, "javascript:" addresses.
const CLEAN = {
    IN_PLACE: true,
    ADD_TAGS: ["link", "meta"],
    ADD_ATTR: ["content", "xml:lang", "epub:type"],
    FORBID_TAGS: ["template", "form"],
    SANITIZE_DOM: false, // see the hook above
};
// Attributes whose address the page loads (or goes to) by itself.
const LOADED = ["src", "poster", "background", "data", "action", "formaction", "ping"];

// A chapter with nothing left that could run code or reach another site, and with every file of
// the book it would load by itself replaced by a blob address. Throws for a chapter that cannot
// be read or cleaned: it is never handed out as it came.
// Links the reader follows (a href) stay when they point into the book or at another site:
// Readium resolves those.
export async function chapter(text, type, from) {
    // XHTML stays XHTML: read as HTML, a self-closed <div/> or <span/> would swallow what follows.
    const xhtml = !type.startsWith("text/html");
    const doc = new DOMParser().parseFromString(text, xhtml ? "application/xhtml+xml" : "text/html");
    const root = doc.documentElement;
    if (doc.querySelector("parsererror") || root.localName !== "html" || root.namespaceURI !== XHTML_NS) throw new Error("Chapter cannot be read");
    // Outside the root element: an xml-stylesheet instruction loads a stylesheet from anywhere.
    for (const node of [...doc.childNodes]) if (node !== root && node.nodeType !== Node.DOCUMENT_TYPE_NODE) node.remove();
    // DOMPurify drops a CDATA section, so a style written as one (wsexport writes them all) came out empty
    // (QA-BUG-0726). Its text becomes a plain text node first; markup in it is then only text.
    for (const style of doc.querySelectorAll("style")) for (const node of [...style.childNodes]) if (node.nodeType === Node.CDATA_SECTION_NODE) node.replaceWith(doc.createTextNode(node.data));
    if (!purify.isSupported) throw new Error("This browser cannot clean a chapter"); // sanitize() would hand it back as it came
    purify.sanitize(root, { ...CLEAN, PARSER_MEDIA_TYPE: xhtml ? "application/xhtml+xml" : "text/html" });
    if (doc.documentElement !== root) throw new Error("Chapter cannot be cleaned");
    const comments = doc.createTreeWalker(root, NodeFilter.SHOW_COMMENT);
    for (let node = comments.nextNode(), next; node; node = next) { next = comments.nextNode(); node.remove(); }
    // Of the link elements only a stylesheet: prefetch, preload and the like ask the network.
    for (const link of doc.querySelectorAll("link")) if ((link.getAttribute("rel") || "").trim().toLowerCase() !== "stylesheet") link.remove();

    const jobs = [];
    const swap = (selector, name, how = blobFor) => {
        for (const el of doc.querySelectorAll(selector)) {
            const value = el.getAttribute(name);
            if (value) jobs.push(how(value, from).then((to) => { if (to !== value) el.setAttribute(name, to); }));
        }
    };
    swap("img, source, audio, video, track, input", "src");
    swap("img, source", "srcset", srcset);
    swap("video", "poster");
    swap("image", "href");
    swap("image", "xlink:href");
    swap("link", "href", (ref) => blobFor(ref, from, true));
    for (const style of doc.querySelectorAll("style")) {
        jobs.push(css(style.textContent, from).then((to) => { if (to !== style.textContent) style.textContent = to; }));
    }
    const book = /^.*?\/books\/[^/]+\//.exec(from)[0];
    for (const el of [root, ...root.querySelectorAll("*")]) {
        for (const { name, value } of [...el.attributes]) {
            // A style attribute, and SVG's fill="url(…)" and the like.
            if (name === "style" || /url\(|@import/i.test(value)) jobs.push(css(value, from).then((to) => { if (to !== value) el.setAttribute(name, to); }));
            // A link: into this book, to another site, or a mail address. Not to the app itself.
            if ((name === "href" || name === "xlink:href") && (el.localName === "a" || el.localName === "area") && !value.startsWith("#")) {
                let to = null;
                try { to = new URL(value, from); } catch (_) { /* not an address */ }
                const fine = to && (to.href.startsWith(book) || (/^https?:$/.test(to.protocol) && to.origin !== location.origin) || to.protocol === "mailto:");
                if (!fine) el.removeAttribute(name);
            }
        }
    }
    await Promise.all(jobs);
    // Whatever the page would still load by itself and is not a blob made above goes.
    for (const el of [root, ...root.querySelectorAll("*")]) {
        const link = el.localName === "a" || el.localName === "area";
        for (const { name, value } of [...el.attributes]) {
            const local = name.replace(/^.*:/, "").toLowerCase();
            const sources = local === "srcset" ? value.split(",").map((part) => part.trim().split(/\s+/)[0])
                : LOADED.includes(local) || (local === "href" && !link) ? [value] : [];
            if (sources.some((address) => !loadable(address) && !(local === "href" && address.startsWith("#")))) el.removeAttribute(name);
        }
        if (el.localName === "link" && !el.hasAttribute("href")) el.remove();
    }

    // First in the head, so they hold for everything after them: the encoding the blob is
    // written in, and the policy.
    const head = [...root.children].find((el) => el.localName === "head" && el.namespaceURI === XHTML_NS) || doc.createElementNS(XHTML_NS, "head");
    root.prepend(head); // also when the book put its head after its body
    const meta = (attributes) => {
        const el = doc.createElementNS(XHTML_NS, "meta");
        for (const [name, value] of Object.entries(attributes)) el.setAttribute(name, value);
        return el;
    };
    head.prepend(meta({ charset: "utf-8" }), meta({ "http-equiv": "Content-Security-Policy", content: POLICY }));
    if (xhtml) return new XMLSerializer().serializeToString(doc);
    return (doc.doctype ? new XMLSerializer().serializeToString(doc.doctype) : "") + root.outerHTML;
}

// Stands in for fetch: the page's own requests for a book (manifest, position list, chapters,
// cover) are answered from the cache; any other address goes to the browser's fetch.
// `readAs`: the type the caller will read the file as. Readium frames a reading-order item by
// that item's type in the manifest, which need not be the type the file was stored with (the
// book can list one file twice): a file read as a page is cleaned for that reading.
export async function bookFetch(input, init, readAs) {
    const at = place(new URL(input instanceof Request ? input.url : input, location.href));
    if (!at) return fetch(input, init);
    const hit = await caches.match(at.address, { cacheName: at.cacheName });
    if (!hit) return new Response("Not in an imported book", { status: 404 });
    const type = [readAs, hit.headers.get("Content-Type")].map(essence).find((it) => PAGE.test(it));
    if (!type) return hit;
    try {
        return new Response(await chapter(await hit.text(), type, at.address), { headers: { "Content-Type": type } });
    } catch (error) {
        console.error("PARROTWEB chapter not handed out: " + at.address + ": " + error);
        return new Response("Chapter cannot be shown", { status: 422 });
    }
}

// A file of a book as stored, without the replacing above: search reads every chapter and wants
// none of the blob addresses made. Null when the book has no such file.
export async function bookFile(input) {
    const at = place(new URL(input, location.href));
    return (at && await caches.match(at.address, { cacheName: at.cacheName })) || null;
}

// The address a picture in the reading order is shown from. Readium frames such an item as an
// <img> of the item's own address, which the web server does not have (and must not: item 8), so
// it gets the item's blob instead, made as any picture of the book is (an SVG cleaned). Null
// when the book has no such file.
export async function pictureFor(address) {
    const made = await blobFor(address, address);
    return made === address ? null : made;
}

// Called when the book is closed: the frames that used the addresses are gone by then.
export function releaseBookBlobs() {
    for (const made of blobs.values()) made.then((address) => address && URL.revokeObjectURL(address));
    blobs.clear();
}
