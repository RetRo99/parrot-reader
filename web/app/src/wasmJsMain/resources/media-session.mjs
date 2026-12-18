// Lock-screen, headset and media-key controls, and the system's now-playing entry, for
// narration (narration-glue.mjs) and read-aloud (speech-glue.mjs), with the browser's Media
// Session API. Installs globalThis.parrotMedia. Plan: docs/web-media-session-plan.txt.
//
// What shows is Android's narration rule (HeadlessMediaOverlayPlayer.buildMediaMetadata): the
// chapter as the title, the book as the album, the author as the artist, the cover. The keys do
// what the reader's own buttons do: with a reader open they go to its intents (Kotlin sets the
// dispatcher, EpubReaderView.wasmJs.kt); with none (narration under the mini player) play,
// pause and the skips go to narration directly, as the mini player does.
// web/tools/media-session-check.mjs checks this against a fake session.

export const ACTIONS = ["play", "pause", "seekbackward", "seekforward", "previoustrack", "nexttrack"];

// Text from a manifest value: a string, a map of translations, a contributor, or a list of them.
const text = (v) => !v ? "" : typeof v === "string" ? v : Array.isArray(v) ? text(v[0])
    : "name" in v ? text(v.name) : text(Object.values(v)[0]);
const isCover = (link) => [].concat(link.rel || []).includes("cover");

/** The book's title, first author and cover link, from its manifest (Readium's JSON). */
export function bookInfo(json) {
    const m = json?.metadata || {};
    const cover = [...(json?.resources || []), ...(json?.links || [])].find(isCover);
    return { title: text(m.title), author: text(m.author), cover: cover?.href ?? null, coverType: cover?.type || "" };
}

// Kotlin's nowPlayingLabels (NowPlayingProvider.kt), "Chapter / Book / Author", copied because the
// reader's media session lives in this JS; media-session-check.mjs runs the Kotlin test's cases.
export function metadataFor(book, chapter, artwork) {
    const title = (book.title || "").trim() ? book.title : "Parrot";
    const named = (chapter || "").trim() ? chapter : null;
    const artist = (book.author || "").trim() ? book.author : named ? title : "";
    return { title: named || title, artist, album: title, artwork: artwork ? [artwork] : [] };
}

/**
 * The reader intent a key stands for (null: nothing to do). The chapter keys: narration moves to
 * the next chapter and plays it there (Android's notification; the audio-only view's track
 * buttons), read-aloud goes to the chapter (the listening card's chapter buttons).
 */
export function command(action, playing, kind) {
    const play = kind === "narration" ? "AndPlay" : "";
    switch (action) {
        case "play": return playing ? null : "toggle";
        case "pause": return playing ? "toggle" : null;
        case "seekbackward": return "skipBackward";
        case "seekforward": return "skipForward";
        case "previoustrack": return "previousChapter" + play;
        case "nexttrack": return "nextChapter" + play;
        default: return null;
    }
}

export function createMediaSession(session, env) {
    let book = bookInfo(null), base = null, artwork = null, bookGeneration = 0;
    let pageHref = null, pageTitle = null;
    let owner = null, playing = false, chapter = null; // what is shown: "narration" | "speech"
    let dispatcher = null, dispatcherToken = 0;
    let shown = null, alive = false, aliveElement = null;
    let held = false; // the keys are ours (narration or read-aloud has played)
    let now = null;   // the last narration report, for the web header's player (SiteFrame.kt)

    const plain = (href) => { try { return new URL(href, base ?? undefined).href.split("#")[0]; } catch (_) { return href; } };
    function chapterTitle(href) {
        if (!href) return "";
        const want = plain(href);
        return env.toc().find((e) => plain(e.href) === want)?.title || (pageHref && plain(pageHref) === want ? pageTitle || "" : "");
    }

    function act(action) {
        if (dispatcher) { const c = command(action, playing, owner); if (c) dispatcher(c); return; }
        const narration = owner === "narration" && env.narration();
        if (!narration) return;
        if (action === "play") narration.resume();
        else if (action === "pause") narration.pause();
        else if (action === "seekforward" || action === "seekbackward") narration.skip(action === "seekforward");
    }

    // With nothing of ours playing the keys are left alone: another player (the web audiobook)
    // may hold them. Letting ours go hands the session back to it (env.released).
    function wire() {
        if (!owner && !held) return;
        held = !!owner;
        for (const action of ACTIONS) {
            const on = owner && (dispatcher || (owner === "narration" && action !== "previoustrack" && action !== "nexttrack"));
            try { session.setActionHandler(action, on ? () => act(action) : null); } catch (_) { /* an action this browser lacks */ }
        }
        if (!held) env.released?.();
    }

    // Read-aloud: Chromium gives the page OS controls only while it plays a media element, and
    // speechSynthesis is none; a silent element plays while read-aloud speaks.
    function keepAlive(on) {
        alive = on;
        const element = aliveElement ?? (on ? (aliveElement = env.keepAlive()) : null);
        if (!element) return;
        if (!element.wired) {
            element.wired = true;
            // The browser paused it (a headset unplugged): read-aloud pauses too.
            // (Not our own pause: a play since then has left it playing.)
            element.addEventListener("pause", () => { if (alive && element.paused && owner === "speech") act("pause"); });
        }
        if (on && element.paused) element.play()?.catch?.(() => {});
        else if (!on && !element.paused) element.pause();
    }

    function show() {
        const meta = metadataFor(book, chapterTitle(chapter ?? pageHref), artwork);
        const key = JSON.stringify(meta);
        if (key !== shown) { shown = key; session.metadata = new env.Metadata(meta); }
    }

    const media = {
        async book(json, manifestUrl) {
            const mine = ++bookGeneration;
            book = bookInfo(json); base = manifestUrl; artwork = null; pageHref = pageTitle = null;
            if (!session || !book.cover) return;
            const src = await env.readCover(plain(book.cover)).catch(() => null);
            if (mine !== bookGeneration || !src) return;
            artwork = { src, ...(book.coverType ? { type: book.coverType } : {}) };
            if (owner) show();
        },
        page(href, title) { pageHref = href; pageTitle = title; },
        /** A report from narration or read-aloud. Nothing shows before the first play. */
        state(kind, isPlaying, chapterHref, positionMs, durationMs, rate) {
            now = kind === "narration" ? { playing: isPlaying, chapter: chapterTitle(chapterHref ?? pageHref) ?? "", positionMs, durationMs, rate: rate || 1 } : null;
            if (!session || (!owner && !isPlaying)) return;
            const wasOwner = owner;
            owner = kind; playing = isPlaying; chapter = chapterHref ?? null;
            show();
            session.playbackState = isPlaying ? "playing" : "paused";
            if (kind === "narration" && durationMs > 0) {
                const duration = durationMs / 1000;
                try { session.setPositionState?.({ duration, position: Math.min(Math.max(0, positionMs / 1000), duration), playbackRate: rate || 1 }); } catch (_) {}
            }
            keepAlive(kind === "speech" && isPlaying);
            if (wasOwner !== owner) wire();
        },
        /** read-aloud's events (speech-glue.mjs) */
        speech(event) {
            if (event === "sentence" || event === "start") media.state("speech", true, null);
            else if (event === "paused" || event === "chapterEnd") media.state("speech", false, null);
            else if (event === "stopped" || event === "error") media.clear("speech");
        },
        /** The end of `kind`: the now-playing entry goes. */
        clear(kind) {
            if (!kind || kind === "narration") now = null;
            if (!session || !owner || (kind && owner !== kind)) return;
            owner = null; playing = false; chapter = null; shown = null;
            keepAlive(false);
            session.metadata = null;
            session.playbackState = "none";
            try { session.setPositionState?.(null); } catch (_) {}
            wire();
        },
        now: () => now,
        setDispatcher(fn) { dispatcher = fn; if (session) wire(); return ++dispatcherToken; },
        dropDispatcher(token) { if (token !== dispatcherToken) return; dispatcher = null; if (session) wire(); },
    };
    return media;
}

// One second of 8-bit silence as a WAV file, looped by the keep-alive element.
function silence() {
    const rate = 8000, bytes = new Uint8Array(44 + rate), view = new DataView(bytes.buffer);
    const put = (at, word) => [...word].forEach((c, i) => { bytes[at + i] = c.charCodeAt(0); });
    put(0, "RIFF"); view.setUint32(4, 36 + rate, true); put(8, "WAVEfmt "); view.setUint32(16, 16, true);
    view.setUint16(20, 1, true); view.setUint16(22, 1, true); view.setUint32(24, rate, true); view.setUint32(28, rate, true);
    view.setUint16(32, 1, true); view.setUint16(34, 8, true); put(36, "data"); view.setUint32(40, rate, true);
    bytes.fill(128, 44);
    return URL.createObjectURL(new Blob([bytes], { type: "audio/wav" }));
}

// The cover as a data: address: the system fetches artwork itself, and a blob: address of the
// page is not certain to reach it.
async function readCover(bookFile, href) {
    const hit = await bookFile(href);
    if (!hit) return null;
    const blob = await hit.blob();
    return await new Promise((done) => {
        const reader = new FileReader();
        reader.onload = () => done(reader.result);
        reader.onerror = () => done(null);
        reader.readAsDataURL(blob);
    });
}

/** Installs globalThis.parrotMedia; `bookFile` reads a file of the open book (book-files.mjs). */
export function installParrotMedia(bookFile) {
    globalThis.parrotMedia = createMediaSession(globalThis.navigator?.mediaSession, {
        Metadata: globalThis.MediaMetadata,
        keepAlive: () => { const a = new Audio(silence()); a.loop = true; return a; },
        readCover: (href) => readCover(bookFile, href),
        toc: () => globalThis.parrotReader?.toc || [],
        narration: () => globalThis.parrotNarration,
        released: () => globalThis.parrotMediaReleased?.(),
    });
}
