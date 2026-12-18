// The text of a PDF's first pages for the book card (pdf-glue.mjs pageTexts), with no dependencies so web/tools/pdf-excerpt.check.mjs can run it
// in node: `open(bytes)` is pdf.js getDocument (its loading task), `pageText` shapes one page's items. The read is bounded as Android's is (QA-BUG-2925):
// a PDF over MAX_PDF_BYTES is not read into memory, and the loading task is destroyed when the read ends, when `timeoutMs` has passed, or when
// `signal` (Kotlin giving up) aborts, whichever is first; pdf.js's own promises are never waited on past that.
// Gives the pages' text, null for a password, false for "text preview unavailable".
export const MAX_PDF_BYTES = 50 * 1024 * 1024;
export const PDF_TIMEOUT_MS = 5000;

export async function pageTextsOf({ blob, count, signal, open, pageText, timeoutMs = PDF_TIMEOUT_MS, maxBytes = MAX_PDF_BYTES }) {
    if (blob.size > maxBytes || (signal && signal.aborted)) return false;
    const bytes = new Uint8Array(await blob.arrayBuffer());
    if (signal && signal.aborted) return false;
    const task = open(bytes); // held here, outside every await below, so it can be destroyed whatever pdf.js is doing
    let stopped;
    const gone = new Promise((done) => { stopped = done; });
    let released = false;
    const release = () => { if (!released) { released = true; task.destroy(); } };
    const stop = () => { release(); stopped(false); };
    const timer = setTimeout(stop, timeoutMs);
    if (signal) signal.addEventListener("abort", stop, { once: true });
    const work = (async () => {
        try {
            const doc = await task.promise;
            const out = [];
            for (let number = 1; number <= Math.min(count, doc.numPages); number++) {
                out.push(pageText((await (await doc.getPage(number)).getTextContent()).items));
            }
            return out;
        } catch (error) {
            if (error && error.name === "PasswordException") return null;
            throw error;
        }
    })();
    work.catch(() => {}); // a read that lost the race to stop() fails as pdf.js tears down; nobody is waiting for it
    try {
        return await Promise.race([work, gone]);
    } finally {
        clearTimeout(timer);
        if (signal) signal.removeEventListener("abort", stop);
        release();
    }
}
