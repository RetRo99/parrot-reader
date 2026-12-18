// Spike: imports a packed .epub in the page, with no server. The file is unpacked into a cache of
// its own, which book-files.mjs answers under /books/<sha256 of the file>/, next to the manifest and
// position list Readium's web navigator reads. The bytes stay on this side; Kotlin only gets the address.
import { Inflate, inflateSync } from "fflate";
import { inflatePrefixWith } from "./inflate-prefix.mjs";
import { bookFetch, capMinWidths, chapter, POLICY } from "./book-files.mjs";
import { blobSha256, entryStart, Sha256, zipIndex } from "./book-zip.mjs";
import { convertMobiOffThread } from "./mobi-convert.mjs";

const imported = {}; // manifest address -> { size, sha256 } of the packed file, for books that kept it
// The packed file itself, one more entry of the book's cache: an upload to Parrot Cloud reads it
// back. No zip path can be spelled like this (see enc). A book imported before this was kept has
// none; importing the same file again adds it.
const PACKED = ".parrot-packed.epub";
const SIZE = "X-Parrot-Size";
// Set on a position list counted the way the phones count (see positionsOf); a list without it is
// rebuilt at start from the kept packed file.
const RULE = "X-Parrot-Positions";
const ENTRY_LENGTH = "archive-entry-length";

// Must match canonical() in book-files.mjs: this is how a zip path is spelled in an address.
const enc = (path) => path.split("/").map(encodeURIComponent).join("/");

// The files of a packed .epub (a Blob), read from it one at a time: `entries` (zip path -> its
// entry; `size` is the length as stored, the compressed size when it is compressed) and `body`,
// a file's contents: a slice of the blob when it is stored, else inflated, so only one file at a
// time is in the page's memory.
// shortcut: inflates on the page's thread, which freezes the page while one large file is
// inflated; use fflate's worker form (inflate) if a large book makes it show.
async function unpack(blob) {
    const entries = await zipIndex(blob);
    const body = async (path) => {
        const entry = entries.get(path);
        const start = await entryStart(blob, entry);
        const data = blob.slice(start, start + entry.size);
        if (entry.method === 0) return data;
        return inflateSync(new Uint8Array(await data.arrayBuffer()), { out: new Uint8Array(entry.originalSize) });
    };
    return { entries, body };
}

// Writes every file of the book with put(path, body). One file at a time in memory, but not one
// write at a time: writes wait for each other only once 16 MiB of inflated files is waiting.
async function putFiles(book, put) {
    let waiting = [], held = 0;
    for (const path of book.entries.keys()) {
        const body = await book.body(path);
        waiting.push(put(path, body));
        if (!(body instanceof Blob) && (held += body.length) > 1 << 24) {
            await Promise.all(waiting);
            waiting = [];
            held = 0;
        }
    }
    await Promise.all(waiting);
}

// The manifest (and each file's content type) for the book whose packed file is kept for the
// manifest address `manifest`: lib/epub reads it there (WebManifest.kt, installed by Main.kt), as
// the phones' Readium would.
async function describe(manifest) {
    const { manifest: described, types } = JSON.parse(await globalThis.parrotBooks.describeEpub(manifest));
    return { manifest: described, types: new Map(Object.entries(types)) };
}

// The position list for a manifest, from the book's zip entries (see unpack). One position per
// 1024 bytes of each chapter's zip entry as stored, so a position number and a percent of the book
// mean the same here and on the phones: Readium's default there is
// EpubPositionsService.ReflowableStrategy.ArchiveEntryLength(pageLength = 1024).
// A fixed-layout book has one position per page file, as EpubPositionsService counts it there.
function positionsOf(manifest, entries) {
    const fixed = manifest.metadata.layout === "fixed";
    const positions = [];
    for (const link of manifest.readingOrder) {
        const count = fixed ? 1 : Math.max(1, Math.ceil((entries.get(decodeURIComponent(link.href))?.size || 0) / 1024));
        for (let n = 0; n < count; n++) positions.push({ ...link, locations: { progression: n / count } });
    }
    positions.forEach((position, n) => {
        position.locations.position = n + 1;
        position.locations.totalProgression = n / positions.length;
    });
    return { total: positions.length, positions };
}

const putPositions = (cache, base, positions) => cache.put(base + "positions.json", new Response(JSON.stringify(positions),
    { headers: { "Content-Type": "application/vnd.readium.position-list+json", [RULE]: ENTRY_LENGTH } }));

// `file` is a Blob, read a slice at a time (see unpack); `sha256` its hash when it is known already.
async function importEpub(file, sha256) {
    const started = performance.now();
    await restored; // the start may still be deleting a cache nothing points to
    // SHA-256 of the whole packed file, in hex: the content hash Android and iPhone record.
    sha256 ??= await blobSha256(file);
    const base = location.origin + "/books/" + sha256 + "/";
    const name = "parrot-book-" + sha256;
    const reused = await caches.has(name);
    let entries = 0;
    // Starts like "%PDF-" (BookKind.detect's rule): a PDF, kept whole, as a comic is.
    const pdf = new TextDecoder().decode(await file.slice(0, 5).arrayBuffer()) === "%PDF-";
    const keepPacked = async () => (await caches.open(name)).put(base + PACKED, new Response(file, { headers: { "Content-Type": pdf ? "application/pdf" : "application/epub+zip", [SIZE]: String(file.size) } }));
    if (reused && !(await caches.match(base + PACKED, { cacheName: name }))) await keepPacked();
    if (!reused && pdf) {
        try {
            await keepPdf(file, base, name, keepPacked);
            entries = 3;
        } catch (error) {
            await caches.delete(name);
            throw error;
        }
    } else if (!reused) {
        try {
            const book = await unpack(file);
            // Not an EPUB (a CBZ comic): only the packed file is kept. The shared importer reads it
            // from there, and refuses it (the cache goes with the staging path) if it is no comic.
            if (!book.entries.has("META-INF/container.xml")) {
                await keepPacked();
                entries = 1;
            } else {
                await keepPacked(); // lib/epub reads the book from it
                packedBlobs.delete(base + "manifest.json"); // it may have been asked for before it was kept
                const { manifest, types } = await describe(base + "manifest.json");
                const cache = await caches.open(name);
                const put = (path, body, type) => cache.put(base + enc(path), new Response(body, { headers: { "Content-Type": type } }));
                // A zip entry may not stand in for the app's own entries of the cache (the packed
                // file, a library-path marker) nor, through "..", leave the book's folder.
                const own = (path) => { const address = new URL(base + enc(path)).href; return address.startsWith(base) && !address.startsWith(base + ".parrot-"); };
                await putFiles(book, (path, body) => own(path) && put(path, body, types.get(path) || "application/octet-stream"));
                await put("manifest.json", JSON.stringify(manifest), "application/webpub+json");
                await putPositions(cache, base, positionsOf(manifest, book.entries));
                entries = book.entries.size + 3;
            }
        } catch (error) {
            await caches.delete(name); // a half-filled cache must not be reused
            packedBlobs.delete(base + "manifest.json");
            throw error;
        }
    }
    const result = { manifest: base + "manifest.json", size: file.size, sha256 };
    packedBlobs.delete(result.manifest); // a book that had no packed file may have one now
    await packedBlob(result.manifest, name); // the shared checker reads it next
    imported[result.manifest] = result;
    // Spike aid: readable from the browser console as parrotBooks.last.
    globalThis.parrotBooks.last = { ...result, reused, entries, ms: Math.round(performance.now() - started) };
    return result.manifest;
}

// A PDF: the packed file, a manifest the shared importer reads as for an EPUB (WebBookFiles.kt:
// title, author, cover, or that it is protected) and that tells the reader it is a PDF, and its
// page-1 cover. pdf.js (pdf-glue.mjs) is loaded for this only.
async function keepPdf(file, base, name, keepPacked) {
    const { describePdf } = await import("./pdf-glue.mjs");
    const about = await describePdf(file);
    const cache = await caches.open(name);
    // No title of its own is null: the shared importer then names the book from the file name (titleFromFileName, QA-BUG-2927).
    const manifest = {
        metadata: { title: about.title || null, author: about.author, numberOfPages: about.pages },
        readingOrder: [{ href: PACKED, type: "application/pdf" }],
        resources: about.cover ? [{ href: COVER, rel: "cover", type: "image/jpeg" }] : [],
    };
    if (about.protected) manifest.protected = true;
    if (about.cover) await cache.put(base + COVER, new Response(about.cover, { headers: { "Content-Type": "image/jpeg" } }));
    await cache.put(base + "manifest.json", new Response(JSON.stringify(manifest), { headers: { "Content-Type": "application/webpub+json" } }));
    await keepPacked();
}

// A comic's cover (its first page, chosen by the shared importer) kept in the book's cache next to
// the packed file; the address is what the shelf loads. Null when the path stands for no book.
async function keepCover(path, bytes) {
    const at = mark(manifestOf(path), path);
    if (!at) return null;
    const address = location.origin + "/books/" + at.sha256 + "/" + COVER;
    await (await caches.open(at.cacheName)).put(address, new Response(bytes));
    return address;
}
const COVER = ".parrot-cover";

// A Dropbox cover read by ranged requests, before (or without) the book being downloaded: kept in a
// cache of its own under /books/, so the shelf reads it as any book's cover (bookFetch). restore()
// keeps this cache; "?reset" deletes it with the books. Rejects when the storage is full.
const DROPBOX_COVERS = "dropbox-covers";
const dropboxCoverAddress = (id) => location.origin + "/books/" + DROPBOX_COVERS + "/" + encodeURIComponent(id);
async function keepDropboxCover(id, bytes) {
    const address = dropboxCoverAddress(id);
    await (await caches.open("parrot-book-" + DROPBOX_COVERS)).put(address, new Response(bytes));
    return address;
}
// Forgets what a path stands for (DeleteFile.wasmJs.kt): "/covers/<id>" is that book's kept Dropbox
// cover (WebBookFiles.kt's coverPath; nothing else is kept there); any other path is a book or a download.
async function deleteFile(path) {
    if (path.startsWith("/covers/")) {
        await (await caches.open("parrot-book-" + DROPBOX_COVERS)).delete(dropboxCoverAddress(path.slice("/covers/".length)));
        return;
    }
    unstage(path);
    await forget(path);
}

// A library path stands for the manifest it was imported from (see WebBookFiles.kt). The link is
// kept in memory in parrotReader.files, where the reader bridge reads it, and across reloads as an
// empty marker entry in the book's own cache, so link and book cannot outlive each other.
const files = () => {
    const reader = (globalThis.parrotReader = globalThis.parrotReader || {});
    return (reader.files = reader.files || {});
};
const manifestOf = (path) => files()[path] || path;
const MARK = ".parrot-library-path/";
// The cache a manifest address belongs to, and the address of the marker for `path` in it.
function mark(manifest, path) {
    const book = manifest.startsWith(location.origin + "/books/") && /\/books\/([^/]+)\//.exec(manifest);
    return book ? { cacheName: "parrot-book-" + book[1], sha256: book[1], address: location.origin + "/books/" + book[1] + "/" + MARK + encodeURIComponent(path) } : null;
}

async function remember(path, manifest) {
    files()[path] = manifest;
    const at = mark(manifest, path);
    if (at) await (await caches.open(at.cacheName)).put(at.address, new Response(""));
}

// Forgets the path; the book's cache goes with the last path that stood for it.
async function forget(path) {
    const manifest = files()[path];
    if (!manifest) return;
    delete files()[path];
    const at = mark(manifest, path);
    if (!at) return;
    if (Object.values(files()).includes(manifest)) {
        await (await caches.open(at.cacheName)).delete(at.address);
    } else {
        packedBlobs.delete(manifest);
        await caches.delete(at.cacheName);
    }
}

// At start: the links come back from the markers, and a book cache with no marker is deleted
// (a book deleted or half imported in an earlier load).
async function restore() {
    await caches.delete(STAGING); // a download whose page closed before it was imported
    for (const name of await caches.keys()) {
        if (!name.startsWith("parrot-book-") || name === "parrot-book-" + DROPBOX_COVERS) continue;
        const base = location.origin + "/books/" + name.slice("parrot-book-".length) + "/";
        const cache = await caches.open(name);
        const marks = (await cache.keys()).filter((request) => request.url.startsWith(base + MARK));
        if (!marks.length) await caches.delete(name);
        const packed = marks.length && await cache.match(base + PACKED);
        if (packed) imported[base + "manifest.json"] = { size: Number(packed.headers.get(SIZE)), sha256: name.slice("parrot-book-".length) };
        // A book imported when positions were counted from unpacked sizes gets its list counted again.
        const list = packed && await cache.match(base + "positions.json");
        if (list && list.headers.get(RULE) !== ENTRY_LENGTH) {
            const positions = positionsOf(await (await cache.match(base + "manifest.json")).json(), await zipIndex(await packed.blob()));
            await putPositions(cache, base, positions);
            (globalThis.parrotBooks.recounted ||= []).push({ book: name, before: (await list.json()).total, after: positions.total });
        }
        for (const request of marks) files()[decodeURIComponent(request.url.slice((base + MARK).length))] = base + "manifest.json";
        if (packed) await packedBlob(base + "manifest.json", name);
    }
}
let restored;

// A slice of the packed file behind a library path, as an Int8Array; null when the book kept none.
// The cache hands the file out as a blob, so only the slice asked for is read into memory.
const packedBlobs = new Map(); // manifest address -> promise of the packed file's blob
function packedBlob(manifest, cacheName) {
    if (!packedBlobs.has(manifest)) {
        packedBlobs.set(manifest, caches.match(manifest.replace(/manifest\.json$/, PACKED), { cacheName }).then((hit) => hit && hit.blob()));
    }
    return packedBlobs.get(manifest);
}
async function readPacked(path, offset, length) {
    const manifest = manifestOf(path);
    const at = mark(manifest, path);
    if (!at) return null;
    const blob = await packedBlob(manifest, at.cacheName);
    return blob ? new Int8Array(await blob.slice(offset, offset + length).arrayBuffer()) : null;
}

// The packed file's size in bytes, for the shared zip reader (ZipPlatform.wasmJs.kt); -1 when the book kept none.
async function packedSize(path) {
    // A download still being written (a Dropbox book the shared inspector checks before it is kept) is
    // finished first. A file that cannot be unpacked has no packed file (-1); a full storage is an error.
    if (staged.has(path)) {
        try {
            await finishStaged(path);
        } catch (error) {
            if (error && error.name === "QuotaExceededError") throw error;
            return -1;
        }
    }
    const manifest = manifestOf(path);
    const at = mark(manifest, path);
    const blob = at && await packedBlob(manifest, at.cacheName);
    return blob ? blob.size : -1;
}

// The text of a library PDF's first `count` pages as one string, pages split by a form feed (the book card's first
// lines, WebBookExcerptReader.kt); null when the path is no PDF the library kept, or it needs a password; false when the text
// preview is unavailable (pdf-glue.mjs pageTexts). `signal` is Kotlin's AbortSignal for a read it gives up on.
async function pdfPageTexts(path, count, signal) {
    const manifest = manifestOf(path);
    const at = mark(manifest, path);
    const blob = at && await packedBlob(manifest, at.cacheName);
    if (!blob) return null;
    const { pageTexts } = await import("./pdf-glue.mjs");
    const pages = await pageTexts(blob, count, signal);
    return Array.isArray(pages) ? pages.map((page) => page.replace(/\f/g, " ")).join("\f") : pages;
}

// Raw DEFLATE data inflated into exactly `size` bytes (fewer when the data ends early).
export function inflateRaw(data, size) {
    const out = inflateSync(data, { out: new Uint8Array(size) });
    return new Int8Array(out.buffer, out.byteOffset, out.length);
}

// The first `limit` bytes of raw DEFLATE data that may end early (a large entry's start).
export function inflateRawPrefix(data, limit) {
    return inflatePrefixWith(Inflate, data, limit);
}

// A download in progress (see WebBookFiles.kt): staging path -> what is known of it. Its pieces
// are not kept in the page's memory: they are gathered into 1 MiB chunks, each written to an
// entry of a cache of their own as soon as it is full, and hashed on the way. Finished, the
// chunks are read back as one blob, a slice at a time (see importEpub).
// (A single streamed write was tried first: its queue was hardly drained while the download ran,
// so it held most of the book.)
// shortcut: a reload starts the download again (the next start deletes the chunks); keep a list
// of them if resuming across a reload is wanted.
const STAGING = "parrot-staging";
const CHUNK = 1 << 20;
let stagings = 0;
const staged = new Map();
function stage(path, offset, piece) {
    if (offset === 0) {
        unstage(path);
        // The cache object itself is kept: another tab's start may delete the cache by name.
        staged.set(path, { cache: caches.open(STAGING), prefix: location.origin + "/staging/" + ++stagings + "/", written: [],
            hash: new Sha256(), size: 0, chunk: new Uint8Array(CHUNK), filled: 0 });
    }
    const file = staged.get(path);
    if (!file || offset !== file.size) throw new Error("Download piece out of order: " + offset + ", have " + (file ? file.size : "nothing"));
    const bytes = new Uint8Array(piece.buffer, piece.byteOffset, piece.byteLength);
    file.hash.update(bytes);
    file.size += bytes.length;
    for (let at = 0; at < bytes.length;) {
        const take = Math.min(CHUNK - file.filled, bytes.length - at);
        file.chunk.set(bytes.subarray(at, at + take), file.filled);
        file.filled += take;
        at += take;
        if (file.filled === CHUNK) writeChunk(file);
    }
}
function writeChunk(file) {
    const chunk = file.chunk.subarray(0, file.filled);
    const address = file.prefix + file.written.length;
    const written = file.cache.then((cache) => cache.put(address, new Response(chunk)));
    written.catch(() => {}); // a failed write is reported by finishStaged
    file.written.push(written);
    file.chunk = new Uint8Array(CHUNK);
    file.filled = 0;
}
// Deletes what was written of a download, once its writes are done.
async function dropChunks(file) {
    await Promise.allSettled(file.written);
    const cache = await file.cache;
    await Promise.all(file.written.map((_, n) => cache.delete(file.prefix + n)));
}
// Drops a download and everything written of it.
function unstage(path) {
    const file = staged.get(path);
    if (!file) return;
    staged.delete(path);
    dropChunks(file).catch(() => {});
}
// The finished download is imported like a picked file; from then on its path stands for the book.
async function finishStaged(path) {
    const file = staged.get(path);
    if (!file) return;
    file.finishing ??= (async () => {
        if (file.filled) writeChunk(file);
        try {
            await Promise.all(file.written);
            const cache = await file.cache;
            const chunks = await Promise.all(file.written.map(async (_, n) => {
                const kept = await cache.match(file.prefix + n);
                if (!kept) throw new Error("Download not kept");
                return kept.blob();
            }));
            files()[path] = await importEpub(new Blob(chunks), file.hash.hex());
        } finally {
            await dropChunks(file);
        }
    })();
    await file.finishing;
    // Only once it is imported: a file that could not be unpacked keeps its size (see
    // WebCatalogueStagingFiles.kt), though nothing of it is kept any more.
    if (staged.get(path) === file) staged.delete(path);
}
// A finished download that is not a book (a chapter's prepared audio, WebPreparedChapterAudio.kt):
// kept whole, as it arrived, in a cache of its own under `destination`; nothing is unpacked.
const PREPARED = "parrot-tts-prepared";
async function keepStaged(path, destination) {
    const file = staged.get(path);
    if (!file) throw new Error("Nothing staged at " + path);
    if (file.filled) writeChunk(file);
    try {
        await Promise.all(file.written);
        const cache = await file.cache;
        const chunks = await Promise.all(file.written.map(async (_, n) => {
            const kept = await cache.match(file.prefix + n);
            if (!kept) throw new Error("Download not kept");
            return kept.blob();
        }));
        await (await caches.open(PREPARED)).put(location.origin + destination, new Response(new Blob(chunks), { headers: { "Content-Type": "application/zip" } }));
    } finally {
        await dropChunks(file);
        if (staged.get(path) === file) staged.delete(path);
    }
}
const preparedBlob = async (destination) => {
    const hit = await caches.match(location.origin + destination, { cacheName: PREPARED });
    return hit ? hit.blob() : null;
};
const prepared = {
    // -1 when nothing is kept there.
    size: async (destination) => { const blob = await preparedBlob(destination); return blob ? blob.size : -1; },
    read: async (destination, offset, length) => {
        const blob = await preparedBlob(destination);
        return blob ? new Int8Array(await blob.slice(offset, offset + length).arrayBuffer()) : null;
    },
    total: async () => {
        if (!(await caches.has(PREPARED))) return 0;
        const cache = await caches.open(PREPARED);
        let total = 0;
        for (const request of await cache.keys()) total += (await (await cache.match(request)).blob()).size;
        return total;
    },
    deleteAll: () => caches.delete(PREPARED),
    // Drops what is kept under `folder` (a book's, or one chapter's) except the destinations in `keep`.
    prune: async (folder, keep) => {
        if (!(await caches.has(PREPARED))) return;
        const cache = await caches.open(PREPARED), base = location.origin + folder;
        const kept = new Set(keep.map((destination) => location.origin + destination));
        for (const request of await cache.keys()) {
            if (request.url.startsWith(base) && !kept.has(request.url)) await cache.delete(request);
        }
    },
    // Each sentence's audio is handed to the page's <audio> as a blob address.
    audioUrl: (bytes) => URL.createObjectURL(new Blob([bytes], { type: "audio/mp4" })),
};

// A picked file, staged under `path` the way a download is: in memory only, so a book that is
// then refused goes when the path is forgotten.
async function importAs(path, file) {
    files()[path] = await importEpub(file);
}

export function installParrotBooks() {
    globalThis.parrotBooks = {};
    restored = restore().catch((error) => console.error("Parrot books not restored: " + error));
    Object.assign(globalThis.parrotBooks, {
        importEpub,
        importAs,
        convertMobi: (file, abort) => convertMobiOffThread(file, undefined, abort.signal),
        // The hash of the file the reader picked, before a conversion: it names the book (BookFingerprintId).
        sha256Of: (file) => blobSha256(file),
        keepCover,
        keepDropboxCover,
        deleteFile,
        stage,
        unstage,
        finishStaged,
        keepStaged,
        prepared,
        exists: (path) => staged.has(path) || !!files()[path],
        fetch: bookFetch, // for the Kotlin side: the manifest at import, the cover on the shelf
        // For web/tools/check-chapter-cleaning.mjs: the cleaning itself and the chapter's policy.
        cleanChapter: chapter,
        capMinWidths, // for web/tools/wide-page-check.mjs
        chapterPolicy: POLICY,
        ready: restored, // the Kotlin side waits for this before the app starts
        remember,
        forget,
        manifestOf: (path) => files()[path] || null,
        // Every path that stands for a book or a download being written (catalogue staging lists its own).
        paths: () => [...new Set([...Object.keys(files()), ...staged.keys()])],
        readPacked,
        packedSize,
        pdfPageTexts,
        inflateRaw,
        inflateRawPrefix,
        // The size is that of the kept packed file (0 when the book kept none); the hash is in the address.
        // While a download is being written it is the bytes written so far.
        sizeOf: (path) => (staged.get(path) || imported[manifestOf(path)] || { size: 0 }).size,
        hashOf: (path) => (mark(manifestOf(path), path) || {}).sha256 || null,
    });
}
