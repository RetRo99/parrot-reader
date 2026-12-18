// A mouse drag selects by character; a highlight should not keep half a word. These widen a
// selection's ends out to whole words, as e-book readers do. Self-check: node web/tools/selection-words-check.mjs

// Browsers without Intl.Segmenter (Firefox before 125) keep the selection as it is, rather than fail to load the reader.
const words = globalThis.Intl?.Segmenter ? new Intl.Segmenter(undefined, { granularity: "word" }) : null;

// The word an offset falls strictly inside, or null (on an edge, in spaces or punctuation).
function wordAround(text, offset) {
    if (!words) return null;
    const { index, segment, isWordLike } = words.segment(text).containing(offset) || {};
    return isWordLike && index < offset && offset < index + segment.length ? { index, end: index + segment.length } : null;
}

export const wordStart = (text, offset) => wordAround(text, offset)?.index ?? offset;
export const wordEnd = (text, offset) => wordAround(text, offset)?.end ?? offset;

// Widens a page's selection to whole words, keeping its direction.
// shortcut: only within one text node, so a word split by markup (<em>wo</em>rd) keeps its cut; upgrade if books show it.
export function snapToWords(selection) {
    if (selection.isCollapsed || !selection.rangeCount) return;
    const range = selection.getRangeAt(0);
    const textOf = (node) => (node.nodeType === Node.TEXT_NODE ? node.nodeValue : null);
    const start = textOf(range.startContainer) == null ? range.startOffset : wordStart(textOf(range.startContainer), range.startOffset);
    const end = textOf(range.endContainer) == null ? range.endOffset : wordEnd(textOf(range.endContainer), range.endOffset);
    if (start === range.startOffset && end === range.endOffset) return;
    const backward = selection.anchorNode === range.endContainer && selection.anchorOffset === range.endOffset;
    if (backward) selection.setBaseAndExtent(range.endContainer, end, range.startContainer, start);
    else selection.setBaseAndExtent(range.startContainer, start, range.endContainer, end);
}
