// A share of the whole book against the reader's position list, the way Readium does it on
// Android (readium-shared, LocatorService.kt). Plain functions: `positions` is the flat list in
// reading order, each { href, type, locations: { position, totalProgression } }.
// Self-check: node web/tools/reader-progress.check.mjs

// Where each reading-order file starts, as a share of the book; 0 for a file with no position.
export function chapterStarts(positions, readingOrder) {
    return readingOrder.map((href, at) => fileRange(positions, href, readingOrder.slice(0, at).filter((h) => h === href).length)?.from ?? 0);
}

// The place at `share` of the book: the last position not after it, and how far into that
// position's file the share falls. Null when the share is outside 0..1 or there are no positions.
export function locateProgression(positions, share) {
    if (!(share >= 0 && share <= 1) || !positions.length) return null;
    let at = 0;
    while (at + 1 < positions.length && positions[at + 1].locations.totalProgression <= share) at++;
    const found = positions[at];
    // A file the reading order repeats has one run of positions each time: take the run `found` is in.
    let run = -1;
    for (let n = 0; n <= at; n++) if (positions[n].href === found.href && (n === 0 || positions[n - 1].href !== found.href)) run++;
    const { from: start, to: end } = fileRange(positions, found.href, run);
    const progression = share <= start ? 0 : share >= end ? 1 : (share - start) / (end - start);
    return { href: found.href, type: found.type, locations: { progression, position: found.locations.position, totalProgression: share } };
}

// The share of the book where the `run`th run of `href`'s positions starts (a file the reading
// order repeats has one run per visit) and where the file after it starts (1 for the last file).
// Null when there is no such run.
export function fileRange(positions, href, run = 0) {
    let first = -1, last = -1;
    for (let n = 0, seen = -1; n < positions.length; n++) {
        if (positions[n].href !== href) continue;
        if (n === 0 || positions[n - 1].href !== href) seen++;
        if (seen > run) break;
        if (seen === run) { if (first < 0) first = n; last = n; }
    }
    if (first < 0) return null;
    const next = positions[last + 1];
    return { from: positions[first].locations.totalProgression, to: next ? next.locations.totalProgression : 1 };
}
