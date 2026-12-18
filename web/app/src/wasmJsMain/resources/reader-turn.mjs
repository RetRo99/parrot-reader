// Timing of a chapter frame's first layout (reader-glue.mjs).
// Self-check: node web/tools/reader-turn.check.mjs

// A chapter frame's first layout is not its last: 50 ms after load a paragraph sat a page later,
// so the first places reported named other elements. They wait this long after the load.
export const SETTLE_MS = 200;

// How much longer reports wait; 0 once settled, or when no load was seen.
export function settleWait(loadedAt, now) {
    return loadedAt > 0 ? Math.max(0, Math.min(SETTLE_MS, loadedAt + SETTLE_MS - now)) : 0;
}

// A reader's turn is "page" (Readium's goForward/goBackward, answered by turnDone), "scroll" (a step in scroll mode) or
// "chapter" (next file opened by goLink). Only "page" leaves a hold to restore from turnDone's place; the others end it.
export function turnEndsHold(kind) {
    return kind !== "page";
}
