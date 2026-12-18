// Spike: finding a query in a chapter's text. No browser objects here, so node can run it
// (web/tools/search-check.mjs).
//
// The rule is Android's (Readium's search with ICU at primary strength): the query is one
// literal string; case and accents are ignored; any run of white space counts as one space.
// shortcut: ICU's letter expansions ("ß" = "ss", "æ" = "ae") are not done; add them here if a
// reader misses them.

// The text as it is compared, and for each of its characters the index it came from in `raw`.
export function fold(raw) {
    const out = [], map = [];
    let space = false;
    for (let i = 0; i < raw.length; i++) {
        const c = raw[i];
        let folded;
        if (/\s/.test(c)) {
            if (space) continue;
            folded = " ";
        } else {
            folded = c < "\u0080" ? c.toLowerCase() : c.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
        }
        space = folded === " ";
        for (let k = 0; k < folded.length; k++) map.push(i);
        out.push(folded);
    }
    return { text: out.join(""), map };
}

// Where `query` is in `raw`: [{ start, end }] as indexes into `raw`, in order, not overlapping.
export function findMatches(raw, query) {
    const needle = fold(query).text.trim();
    if (!needle) return [];
    const { text, map } = fold(raw);
    const found = [];
    for (let at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length)) {
        let end = map[at + needle.length - 1] + 1;
        while (end < raw.length && /\p{M}/u.test(raw[end])) end++; // an accent written after its letter
        found.push({ start: map[at], end });
    }
    return found;
}

// The match and the text around it, as written in the chapter.
export function context(raw, { start, end }, length = 200) {
    return { before: raw.slice(Math.max(0, start - length), start), highlight: raw.slice(start, end), after: raw.slice(end, end + length) };
}
