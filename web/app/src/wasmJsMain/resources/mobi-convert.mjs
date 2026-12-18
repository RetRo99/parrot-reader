// A MOBI or AZW3 file (or FB2, TXT, HTML, DOCX) into an EPUB, off the main thread: a book of Gibbon's size takes seconds.
// One worker per book, ended afterwards, so a wasm heap that grew for a big book does not stay.

const workerAddress = () => new URL("mobi-worker/mobi-worker.mjs", document.baseURI);

// Gibbon takes 6 seconds on a laptop: this leaves room for that book on a phone 50 times slower.
const TIMEOUT_MS = 5 * 60 * 1000;

const inWorker = (input, name, timeoutMs, signal) => new Promise((resolve) => {
    const worker = new Worker(workerAddress(), { type: "module" });
    const end = (value) => {
        clearTimeout(timer);
        worker.terminate();
        resolve(value);
    };
    const timer = setTimeout(() => end({ failure: "TimedOut", detail: `No reply in ${timeoutMs} ms` }), timeoutMs);
    signal?.addEventListener("abort", () => end({ failure: "Cancelled", detail: "The import was cancelled" }), { once: true });
    if (signal?.aborted) end({ failure: "Cancelled", detail: "The import was cancelled" });
    worker.onmessage = ({ data }) => {
        if (data.ready) worker.postMessage({ bytes: input, name }, [input.buffer]);
        else end(data);
    };
    // Also a worker that never loaded (offline, a 404). Only running out of memory is the book's doing.
    worker.onerror = (e) => end({
        failure: /memory/i.test(e.message ?? "") ? "TooLarge" : "WorkerFailed",
        detail: e.message || "The converter did not load or stopped",
    });
    worker.onmessageerror = () => end({ failure: "WorkerFailed", detail: "The converter's reply was lost" });
});

/**
 * Resolves to { epub: File, metadata } or { failure, detail }, and never rejects. failure is the
 * name of a MobiFailure, WorkerFailed (the converter could not run), TimedOut, or Cancelled when
 * `signal` (an AbortSignal, optional) ended the worker.
 */
export async function convertMobiOffThread(file, timeoutMs = TIMEOUT_MS, signal) {
    try {
        const reply = await inWorker(new Uint8Array(await file.arrayBuffer()), file.name ?? "", timeoutMs, signal);
        if (!reply.epub) return reply;
        const name = file.name.replace(/\.[^.]*$/, "") + ".epub";
        return { metadata: reply.metadata, epub: new File([reply.epub], name, { type: "application/epub+zip" }) };
    } catch (e) {
        return { failure: "WorkerFailed", detail: String(e) };
    }
}
