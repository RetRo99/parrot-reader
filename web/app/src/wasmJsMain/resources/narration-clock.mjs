// The timing of a narrated book's clips, with no browser in it (self-check:
// web/tools/narration-clock-check.mjs). Android's rules: MediaOverlayPlayer,
// MediaPlaybackService.findClipAtTime / checkChapterExceeded, SmilClockParser.
//
// A clip: { fragment, audio, begin, end } (seconds in the audio file, audio an address).
// A chapter's files: [{ audio, offset, duration, clips }] (offset and duration in ms): position
// 0 is the file's first clip, as Android shows it.

export const SKIP_MS = 10_000;     // PlaybackSkip.MS (AudiobookPlayback.kt)
export const END_SLACK_S = 0.2;    // MediaPlaybackService.checkChapterExceeded threshold
export const TICK_MS = 100;        // MediaPlaybackService.POSITION_UPDATE_INTERVAL_MS

// SMIL clock value in seconds, null for none: the shared SmilClockParser's rules.
export function parseClock(value) {
    const text = (value || "").trim();
    if (!text) return null;
    if (text.includes(":")) {
        const parts = text.split(":").map(Number).filter((n) => !Number.isNaN(n));
        if (parts.length === 2) return parts[0] * 60 + parts[1];
        if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
        return parts.length ? parts[parts.length - 1] : 0;
    }
    const at = text.search(/\p{L}/u);
    const count = Number(at < 0 ? text : text.slice(0, at));
    if (Number.isNaN(count) || (at < 0 ? text : text.slice(0, at)).trim() === "") return 0;
    const metric = at < 0 ? "" : text.slice(at).toLowerCase();
    return metric === "h" ? count * 3600 : metric === "min" ? count * 60 : metric === "ms" ? count / 1000 : count;
}

// A chapter's clips (in SMIL order) grouped by audio file in the order the files first appear,
// each file's clips sorted by begin. Android sorts the whole chapter by begin first, which puts
// a later file first when its clips start earlier in it; the same for one file per chapter.
export function chapterFiles(clips) {
    const files = [];
    for (const clip of clips) {
        let file = files.find((f) => f.audio === clip.audio);
        if (!file) files.push(file = { audio: clip.audio, clips: [] });
        file.clips.push(clip);
    }
    for (const file of files) {
        file.clips.sort((a, b) => a.begin - b.begin);
        const first = Math.min(...file.clips.map((c) => c.begin)), last = Math.max(...file.clips.map((c) => c.end));
        file.offset = Math.round(first * 1000);
        file.duration = Math.round((last - first) * 1000);
    }
    return files;
}

// Index of the clip playing at `seconds` in a file's clips ([begin, end)), -1 between clips.
export function clipAt(clips, seconds) {
    let low = 0, high = clips.length - 1;
    while (low <= high) {
        const mid = (low + high) >> 1;
        if (seconds < clips[mid].begin) high = mid - 1;
        else if (seconds >= clips[mid].end) low = mid + 1;
        else return mid;
    }
    return -1;
}

// What a tick at `seconds` in file `index` means: the clip (null between clips: the last mark
// stays), and "next-file" or "chapter-end" once past the file's last clip (or the file ended).
export function follow(files, index, seconds, ended = false) {
    const file = files[index];
    if (!file) return { clip: null, then: "chapter-end" };
    const at = clipAt(file.clips, seconds);
    const last = file.clips[file.clips.length - 1];
    const past = ended || (last && seconds > last.end + END_SLACK_S);
    return { clip: at >= 0 ? file.clips[at] : null, then: past ? (index + 1 < files.length ? "next-file" : "chapter-end") : null };
}

// Where play starts: { file, seconds }. `positionMs` is a shown position (null: none);
// `current` the file playing now, kept when it belongs to this chapter (Android's rule);
// `fragment` a sentence id; `visible` the first narrated sentence on the page; `progression`
// the page's share of the chapter.
export function startPoint(files, { positionMs = null, current = null, fragment = null, visible = null, progression = null } = {}) {
    if (!files.length) return null;
    const byId = (id) => {
        if (!id) return null;
        for (let f = 0; f < files.length; f++) {
            const clip = files[f].clips.find((c) => c.fragment === id);
            if (clip) return { file: f, seconds: clip.begin };
        }
        return null;
    };
    if (positionMs != null && positionMs >= 0) {
        const f = Math.max(0, files.findIndex((file) => file.audio === current));
        return { file: f, seconds: (files[f].offset + positionMs) / 1000 };
    }
    const hit = byId(fragment) || byId(visible);
    if (hit) return hit;
    if (progression != null && progression > 0) {
        const all = files.flatMap((file, f) => file.clips.map((clip) => ({ file: f, seconds: clip.begin })));
        return all[Math.min(all.length - 1, Math.floor(progression * all.length))];
    }
    return { file: 0, seconds: files[0].clips[0].begin };
}

// The shown position of `seconds` in a file, clamped to the file's clips.
export function shown(file, seconds) {
    return Math.max(0, Math.min(file.duration, Math.round(seconds * 1000) - file.offset));
}

// Where a skip lands, in seconds: 10 s on, clamped to the audio file (Android clamps to the
// player's duration, the whole file).
export function skipTo(seconds, deltaMs, fileSeconds) {
    const limit = Number.isFinite(fileSeconds) ? fileSeconds : Infinity;
    return Math.max(0, Math.min(limit, seconds + deltaMs / 1000));
}

// The chapter that plays when `href` is asked: itself if it has clips, else the next one in the
// reading order that has (Android's findChapterWithAudio); null when none has.
export function chapterWithAudio(order, href, hasClips) {
    const at = order.indexOf(href);
    if (at < 0) return null;
    for (let i = at; i < order.length; i++) if (hasClips(order[i])) return order[i];
    return null;
}
