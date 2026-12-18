// The text at the start of the page a frame shows, kept as a quote Readium's go() can find again
// (its "go_text" puts the page holding that text in front, at any size). A fraction of the
// chapter only lands near that page at another size: pictures take another share of the pages.
// Self-check: node web/tools/reader-anchor.check.mjs

// The first index in [0, count] whose item is not before the page; `before` holds for a leading run.
export function firstNotBefore(count, before) {
    let low = 0, high = count;
    while (low < high) {
        const middle = (low + high) >> 1;
        if (before(middle)) low = middle + 1; else high = middle;
    }
    return low;
}

// The quote at `at` in `text`, as Readium's text locator holds it.
export function quoteAt(text, at, size = 16, context = 32) {
    while (at < text.length && /\s/.test(text[at])) at++;
    return { highlight: text.slice(at, at + size), before: text.slice(Math.max(0, at - context), at), after: text.slice(at + size, at + size + context) };
}

const MEDIA = /^(img|image|svg|video)$/;

// { text, cssSelector } for the first text or picture on the page the frame window shows, or null.
// shortcut: assumes the book's text and pictures run in reading order across the pages (no floats
// pulled to another page); a node out of that order can make the page found one off.
export function pageStart(win) {
    const doc = win && win.document, root = doc && doc.scrollingElement, selectors = win && win._readium_cssSelectorGenerator;
    if (!root || !doc.body || !selectors) return null;
    const across = root.scrollWidth > win.innerWidth + 1; // pages side by side; else it scrolls down
    const rtl = win.getComputedStyle(root).direction === "rtl";
    const before = (rect) => across ? (rtl ? rect.left >= win.innerWidth : rect.right <= 0) : rect.bottom <= 0;
    const nodes = [], walk = doc.createTreeWalker(doc.body, win.NodeFilter.SHOW_TEXT | win.NodeFilter.SHOW_ELEMENT);
    for (let node = walk.nextNode(); node; node = walk.nextNode())
        if (node.nodeType === 3 ? node.data.trim() : MEDIA.test(node.localName)) nodes.push(node);
    const range = doc.createRange();
    const lastRect = (node, from, to) => { // of the text from..to, or the picture
        if (node.nodeType !== 3) return node.getBoundingClientRect();
        range.setStart(node, from);
        range.setEnd(node, to);
        const rects = range.getClientRects();
        return rects[rects.length - 1] || range.getBoundingClientRect();
    };
    const node = nodes[firstNotBefore(nodes.length, (i) => before(lastRect(nodes[i], 0, nodes[i].nodeType === 3 ? nodes[i].length : 0)))];
    if (!node) return null;
    const selector = (element) => selectors.getCssSelector(element, { selectors: ["tag", "id", "class", "nthchild", "nthoftype", "attribute"] });
    if (node.nodeType !== 3) return { cssSelector: selector(node) };
    const at = firstNotBefore(node.length, (k) => before(lastRect(node, k, k + 1)));
    // Readium matches the quote against the element's whole text: count the text before this node.
    const element = node.parentElement, inside = doc.createTreeWalker(element, win.NodeFilter.SHOW_TEXT);
    let offset = 0;
    for (let text = inside.nextNode(); text && text !== node; text = inside.nextNode()) offset += text.length;
    return { text: quoteAt(element.textContent, offset + at), cssSelector: selector(element) };
}

// Where a quote's highlight starts in `text` (its before first, then the highlight alone), or -1.
export function quoteOffset(text, quote) {
    const highlight = quote?.highlight;
    if (!text || !highlight) return -1;
    const before = quote.before || "";
    const withBefore = before ? text.indexOf(before + highlight) : -1;
    return withBefore >= 0 ? withBefore + before.length : text.indexOf(highlight);
}

// Where the start of a pageStart() place lies from the page the frame window shows: -1 on a page
// before it, 1 on a page after, 0 on it; null when its text is not found.
export function quoteSide(win, top) {
    const doc = win && win.document, root = doc && doc.scrollingElement;
    if (!root || !top?.text || !top.cssSelector) return null;
    let element = null;
    try { element = doc.querySelector(top.cssSelector); } catch (_) { return null; }
    let at = element ? quoteOffset(element.textContent, top.text) : -1;
    if (at < 0) return null;
    const walk = doc.createTreeWalker(element, win.NodeFilter.SHOW_TEXT), range = doc.createRange();
    for (let node = walk.nextNode(); node; node = walk.nextNode()) {
        if (at >= node.length) { at -= node.length; continue; }
        range.setStart(node, at);
        range.setEnd(node, at + 1);
        const rect = range.getClientRects()[0] || range.getBoundingClientRect();
        if (root.scrollWidth <= win.innerWidth + 1) return rect.bottom <= 0 ? -1 : rect.top >= win.innerHeight ? 1 : 0;
        const rtl = win.getComputedStyle(root).direction === "rtl";
        const early = rtl ? rect.left >= win.innerWidth : rect.right <= 0, late = rtl ? rect.right <= 0 : rect.left >= win.innerWidth;
        return early ? -1 : late ? 1 : 0;
    }
    return null;
}
