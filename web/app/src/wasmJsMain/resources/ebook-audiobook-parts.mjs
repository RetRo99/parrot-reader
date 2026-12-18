// Collects encoded MP3 blocks for the chapter download. Blocks are small, so they are sealed
// into a Blob every `window` bytes: the browser may keep a Blob outside the JS heap (on disk),
// and the heap holds at most one window of loose blocks however long the chapter is.
export function createMp3Parts(window = 256 * 1024) {
    let loose = [];
    let held = 0;
    const sealed = [];
    const seal = () => {
        if (!held) return;
        sealed.push(new Blob(loose));
        loose = [];
        held = 0;
    };
    const api = {
        peakHeld: 0,
        add(bytes) {
            if (!bytes.length) return;
            loose.push(bytes);
            held += bytes.length;
            api.peakHeld = Math.max(api.peakHeld, held);
            if (held >= window) seal();
        },
        finish() {
            seal();
            return new Blob(sealed, { type: "audio/mpeg" });
        },
    };
    return api;
}
