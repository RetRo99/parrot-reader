// Narration of books that carry their own audio (EPUB 3 media overlays), for the web reader
// bridge (WebEpubReaderBridge.kt). Installs globalThis.parrotNarration. The plan and the
// reasons: docs/web-narration-plan.txt. Timing rules: narration-clock.mjs.
//
// One audio element in the app's document plays one audio file of the book at a time, from a
// blob address made from the book's Cache Storage. A timer reads its clock and reports the
// clip (the mark), the playback state, and the end of a chapter's audio to the Kotlin side.
import { bookFetch, bookFile } from "./book-files.mjs";
import { parseClock, chapterFiles, follow, startPoint, shown, skipTo, chapterWithAudio, SKIP_MS, TICK_MS } from "./narration-clock.mjs";

const SMIL_NS = "http://www.w3.org/ns/SMIL";
const isSmil = (r) => /smil/i.test(r.type || "") || /\.smil$/i.test(r.href || "");

let manifestAddress = null;
let hasPlayed = false;
let resources = [];        // the manifest's resources: { href, type }
let duration = 0;          // the manifest's metadata.duration, in seconds
let order = [];            // reading-order hrefs as the manifest writes them
let types = new Map();     // reading-order href -> media type
let clipsByChapter = null; // reading-order href -> clips, once loaded
let loading = null;
let audio = null;          // the audio element
let volume = 1;            // the sleep timer's fade
const elementVolume = () => volume * (globalThis.parrotMediaVolume ?? 1); // the knob: 0 keeps a driven Mac silent
let blobAddress = null, blobFor = null; // the file it plays
let chapter = null;        // reading-order href playing (or prepared)
let files = [];            // that chapter's files (narration-clock chapterFiles)
let fileIndex = 0;
let mark = null;           // the clip last reported
let ended = false;         // "chapter audio completed" was reported for this chapter
let rate = 1;
let timer = null;
let generation = 0;        // each play (and pause); an older play or move that wakes up stops
let starting = false;      // a play is on its way: a move must not undo it
let listener = { state() {}, locator() {}, chapterEnd() {} };
const log = [];            // what played, for the checks (spike aid)

function note(event, extra = {}) {
    log.push({ at: Math.round(performance.now()), event, chapter, file: files[fileIndex]?.audio.split("/").pop() ?? null,
        currentTime: audio ? Number(audio.currentTime.toFixed(3)) : null, rate: audio ? audio.playbackRate : null, ...extra });
    if (log.length > 2000) log.splice(0, log.length - 2000);
}

const absolute = (href) => new URL(href, manifestAddress).href;
function orderHref(address) {
    const plain = address.split("#")[0];
    return order.find((href) => absolute(href) === plain) ?? null;
}

// Every SMIL file of the book, parsed into each chapter's clips.
// shortcut: all at once when narration starts (Android parses a chapter when first played);
// parse per chapter if a book with hundreds of SMIL files is slow to start.
async function load() {
    if (clipsByChapter) return;
    if (!loading) loading = (async () => {
        const map = new Map();
        for (const resource of resources.filter(isSmil)) {
            const at = absolute(resource.href);
            const hit = await bookFile(at);
            if (!hit) continue;
            const doc = new DOMParser().parseFromString(await hit.text(), "application/xml");
            if (doc.querySelector("parsererror")) { console.error("PARROTWEB narration: unreadable SMIL " + resource.href); continue; }
            for (const par of doc.getElementsByTagNameNS(SMIL_NS, "par")) {
                const text = [...par.children].find((e) => e.localName === "text");
                const sound = [...par.children].find((e) => e.localName === "audio");
                const textSrc = text?.getAttribute("src")?.trim(), audioSrc = sound?.getAttribute("src")?.trim();
                if (!textSrc || !audioSrc) continue; // the shared SmilParser skips these too
                const textUrl = new URL(textSrc, at);
                const href = orderHref(textUrl.href);
                if (!href) continue;
                const clip = {
                    fragment: decodeURIComponent(textUrl.hash.slice(1)) || null,
                    audio: new URL(audioSrc, at).href.split("#")[0],
                    begin: parseClock(sound.getAttribute("clipBegin")) ?? 0,
                    end: parseClock(sound.getAttribute("clipEnd")) ?? 0,
                };
                if (!map.has(href)) map.set(href, []);
                map.get(href).push(clip);
            }
        }
        clipsByChapter = map;
        note("loaded", { chapters: [...map].map(([href, clips]) => href + ":" + clips.length) });
    })().finally(() => { loading = null; });
    await loading;
}

function element() {
    if (!audio) {
        audio = new Audio();
        audio.preload = "auto";
        audio.addEventListener("ended", () => tick(true));
        audio.addEventListener("play", () => { hasPlayed = true; startTimer(); report(); });
        audio.addEventListener("pause", () => { stopTimer(); report(); });
        audio.addEventListener("error", () => console.error("PARROTWEB narration: audio error " + (audio.error && audio.error.message)));
    }
    audio.volume = elementVolume();
    return audio;
}

// Puts file `index` of the chapter in the element (the blob made once per file).
async function useFile(index, mine) {
    const file = files[index];
    const player = element();
    fileIndex = index;
    if (blobFor === file.audio) return true;
    const hit = await bookFile(file.audio);
    if (mine !== generation) return false;
    if (!hit) { console.error("PARROTWEB narration: no audio file " + file.audio); return false; }
    const address = URL.createObjectURL(await hit.blob());
    if (mine !== generation) { URL.revokeObjectURL(address); return false; }
    if (blobAddress) URL.revokeObjectURL(blobAddress);
    blobAddress = address;
    blobFor = file.audio;
    player.src = address;
    await new Promise((done) => {
        if (player.readyState >= 1) return done();
        const go = () => { player.removeEventListener("loadedmetadata", go); player.removeEventListener("error", go); done(); };
        player.addEventListener("loadedmetadata", go);
        player.addEventListener("error", go);
    });
    note("file", { src: file.audio });
    return mine === generation;
}

function prepare(href) {
    const has = (h) => (clipsByChapter.get(h) || []).length > 0;
    const playing = chapterWithAudio(order, href, has);
    if (!playing) return null;
    if (playing !== chapter) {
        chapter = playing;
        files = chapterFiles(clipsByChapter.get(playing));
        fileIndex = Math.max(0, files.findIndex((f) => f.audio === blobFor));
        mark = null;
    }
    ended = false;
    return playing;
}

// The first sentence with a clip that is on the page showing (null: none or no page).
function firstVisible() {
    const ids = files.flatMap((f) => f.clips.map((c) => c.fragment)).filter(Boolean);
    const script = "(function(ids){for(var i=0;i<ids.length;i++){var e=document.getElementById(ids[i]);if(!e)continue;" +
        "var r=e.getClientRects();for(var j=0;j<r.length;j++){if(r[j].right>0&&r[j].left<innerWidth&&r[j].bottom>0&&r[j].top<innerHeight)return ids[i];}}return null})(" +
        JSON.stringify(ids) + ")";
    return globalThis.parrotReader?.run?.(script) ?? null;
}

function report() {
    const file = files[fileIndex];
    if (!audio || !file) return;
    listener.state(!audio.paused, shown(file, audio.currentTime), file.duration);
    globalThis.parrotMedia?.state("narration", !audio.paused, chapter, shown(file, audio.currentTime), file.duration, audio.playbackRate);
}

function tick(fileEnded = false) {
    const file = files[fileIndex];
    if (!audio || !file) return;
    const now = follow(files, fileIndex, audio.currentTime, fileEnded);
    if (now.clip && now.clip !== mark) {
        mark = now.clip;
        note("clip", { fragment: mark.fragment, begin: mark.begin, end: mark.end });
        listener.locator(chapter, types.get(chapter) || "application/xhtml+xml", mark.fragment, Math.round((mark.end - mark.begin) * 1000));
    }
    if (now.then === "next-file") {
        const mine = ++generation;
        const next = files[fileIndex + 1];
        useFile(fileIndex + 1, mine).then((ok) => {
            if (!ok) return;
            audio.currentTime = next.clips[0].begin;
            audio.playbackRate = rate;
            audio.play().catch((error) => console.error("PARROTWEB narration: play refused: " + error));
        });
    } else if (now.then === "chapter-end" && !ended) {
        ended = true;
        audio.pause();
        note("chapter-end");
        listener.chapterEnd(chapter);
    }
    report();
}

function startTimer() { if (!timer) timer = setInterval(() => tick(), TICK_MS); }
function stopTimer() { clearInterval(timer); timer = null; }

// Plays chapter `href` from `positionMs` (a shown position, <0: none), else sentence `fragment`,
// else (with `fromPage`) the page's first narrated sentence, else `progression`, else the start.
async function play(href, positionMs, fragment, progression, fromPage) {
    const mine = ++generation;
    starting = true;
    try { await start(mine, href, positionMs, fragment, progression, fromPage); } finally { if (mine === generation) starting = false; }
}

async function start(mine, href, positionMs, fragment, progression, fromPage) {
    await load();
    if (mine !== generation) return;
    const asked = href || chapter || order[0];
    const was = chapter;
    const playing = prepare(asked);
    if (!playing) { note("nothing-to-play", { asked }); return; }
    const same = playing === asked; // another chapter: the asked place was for the first one
    // The seek bar's position belongs to the chapter narration was in: after a jump to another
    // chapter (Contents while playing) it would start the new one part way in.
    const ownPosition = same && positionMs >= 0 && (was === null || was === playing);
    const start = startPoint(files, {
        positionMs: ownPosition ? positionMs : null,
        current: blobFor,
        fragment: same ? fragment || null : null,
        visible: same && fromPage && !fragment && !ownPosition ? firstVisible() : null,
        progression: same && progression >= 0 ? progression : null,
    });
    if (!(await useFile(start.file, mine))) return;
    audio.currentTime = start.seconds;
    audio.playbackRate = rate;
    mark = null;
    note("play", { asked, positionMs, fragment, seconds: start.seconds });
    try { await audio.play(); } catch (error) { console.error("PARROTWEB narration: play refused: " + error); report(); return; }
    tick();
}

// While paused: the position becomes sentence `fragment` of chapter `href` ("" or unknown: the
// page's first narrated sentence), reported without playing.
// The page reports a move after the shared code has asked the next chapter to play (both follow
// the same page report), so a move never cancels a play: it gives way to one.
async function moveTo(href, fragment) {
    if (starting || (audio && !audio.paused)) return;
    const mine = generation;
    await load();
    if (mine !== generation || starting || !prepare(href || chapter)) return;
    const known = !!fragment && files.some((f) => f.clips.some((c) => c.fragment === fragment));
    const visible = known ? null : firstVisible();
    if (!known && !visible) return; // nothing narrated on the page: the position stays
    const start = startPoint(files, { fragment: known ? fragment : null, visible });
    if (!(await useFile(start.file, mine))) return;
    audio.currentTime = start.seconds;
    mark = null;
    note("move", { fragment, seconds: start.seconds });
    report();
}

const narration = {
    log,
    get element() { return audio; }, // for the checks (spike aid)
    hasRetainedPlayback() { return hasPlayed && Boolean(audio && files[fileIndex]); },
    reportRetainedPlayback() {
        if (!narration.hasRetainedPlayback()) return;
        if (mark) listener.locator(chapter, types.get(chapter) || "application/xhtml+xml", mark.fragment, Math.round((mark.end - mark.begin) * 1000));
        report();
    },
    forgetRetainedPlayback() {
        narration.pause();
        hasPlayed = false;
        globalThis.parrotMedia?.clear("narration");
    },
    // Called once the reader has the book open: reads the manifest's lists.
    async open(manifestUrl) {
        narration.close();
        manifestAddress = manifestUrl;
        clipsByChapter = null;
        const response = await bookFetch(manifestUrl);
        const manifest = response.ok ? await response.json() : {};
        resources = manifest.resources || [];
        duration = (manifest.metadata && manifest.metadata.duration) || 0;
        order = (manifest.readingOrder || []).map((link) => link.href);
        types = new Map((manifest.readingOrder || []).map((link) => [link.href, link.type]));
    },
    // What the narration rule (lib/epub isNarratedEpub, in Kotlin) reads: the manifest's duration and resources.
    duration() { return duration; },
    resourceTypes() { return resources.map((r) => r.type || "").join("\n"); },
    resourceHrefs() { return resources.map((r) => r.href || "").join("\n"); },
    load() { return load(); },
    listen(onState, onLocator, onChapterEnd) { listener = { state: onState, locator: onLocator, chapterEnd: onChapterEnd }; },
    play(href, positionMs, fragment, progression, fromPage) { return play(href, positionMs, fragment, progression, fromPage); },
    resume() {
        if (!audio || !files.length) return;
        // The book's last chapter has ended (any other chapter's end goes on to the next): as
        // Android's ended player, play does nothing. (A file that ended would play from 0.)
        if (ended) { note("resume-at-end"); report(); return; }
        audio.playbackRate = rate;
        audio.volume = elementVolume();
        note("resume");
        audio.play().catch((error) => console.error("PARROTWEB narration: play refused: " + error));
    },
    pause() { generation++; starting = false; note("pause"); if (audio) audio.pause(); },
    seek(positionMs) {
        const file = files[fileIndex];
        if (!audio || !file) return;
        audio.currentTime = (file.offset + Math.max(0, positionMs)) / 1000;
        ended = false;
        note("seek", { positionMs });
        tick();
    },
    skip(forward) {
        if (!audio || !files.length) return;
        audio.currentTime = skipTo(audio.currentTime, forward ? SKIP_MS : -SKIP_MS, audio.duration);
        ended = false;
        note(forward ? "skip-forward" : "skip-back");
        tick();
    },
    speed(value) { rate = value; if (audio) audio.playbackRate = value; note("speed", { value }); },
    volume(value) { volume = value; if (audio) audio.volume = elementVolume(); },
    moveTo(href, fragment) { return moveTo(href, fragment); },
    // A publication replacement releases the retained transport.
    close() {
        hasPlayed = false;
        generation++;
        starting = false;
        stopTimer();
        if (audio) { audio.pause(); audio.removeAttribute("src"); audio.load(); }
        if (blobAddress) URL.revokeObjectURL(blobAddress);
        blobAddress = blobFor = null;
        chapter = null; files = []; fileIndex = 0; mark = null; ended = false;
        globalThis.parrotMedia?.clear("narration");
        if (manifestAddress) note("closed");
    },
};

globalThis.parrotNarration = narration;
