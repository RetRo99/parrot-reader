// Read-aloud with the browser's own voices (speechSynthesis): the web counterpart of Android's
// TtsReadAloudEngine. One utterance per sentence; when one ends the next is spoken, and after the
// last the chapter is reported complete. The Kotlin side (WebTtsController) decides which
// sentences and where to start, and listens to what happens here.
//
// A sentence of a chapter another device prepared (setPrepared, WebPreparedChapterAudio.kt) is
// played from its audio instead, with the same events, so the Kotlin side cannot tell them apart.
//
// With Kokoro on (setNeural, the web's downloaded voice: WebKokoroVoice.kt), a sentence with no
// prepared audio waits for the audio the Kotlin side makes for it ("need", then provide) and plays
// it the same way; one it could not make is spoken. Order: prepared, Kokoro, the browser voice.
//
// Listen translated (setListen): the translation of each sentence is spoken, in a voice of the
// target language, instead of the sentence; the events (and so the highlight) stay on the original.
// The Kotlin side translates ("sentence" tells it where we are) and answers with provideTranslation;
// no translation (a null) or none in time reads the sentence as it is. It takes the place of prepared
// and downloaded-voice audio, which are of the original text.
//
// The synthesiser and the audio element are parameters so web/tools/read-aloud-check.mjs can run
// this against fakes.

export function createReadAloud(synth, Utterance, now = () => Date.now(), makeAudio = (src) => new Audio(src), neuralWaitMs = 20000, listenWaitMs = 10000) {
    const started = now();
    // What the browser reported, with times, for checks without a loudspeaker.
    const log = [];
    const note = (event, more = {}) => {
        log.push({ t: Math.round(now() - started), e: event, ...more });
        if (log.length > 600) log.splice(0, log.length - 600);
    };

    let texts = [];
    let index = -1;          // the sentence held: being spoken, or paused on
    let running = false;     // a session is on and not paused
    let paused = false;
    let lost = false;        // the paused utterance was thrown away (an aside took the queue)
    let current = null;      // that sentence's utterance
    let prepared = [];       // per sentence: the address of its prepared audio, or null
    let audioSpeed = 1;      // its playback speed (WebTtsController: the phones' preparedPlaybackSpeed)
    let audio = null;        // the sentence's audio element, when it plays prepared audio
    let neural = false;      // a downloaded voice makes the audio of sentences with none prepared
    let neuralSpeed = 1;     // the speed its audio plays at
    let neuralRound = 0;     // only audio made for the newest round counts
    let made = new Map();    // per sentence: Kokoro's audio address, or null when it could not
    let waiting = null;      // { i, mine }: the sentence held waits for its audio
    // A long sentence made live in parts (QA-BUG-3014): the sentence stays the unit (one "start", one "finished"); its parts play one
    // after the other, each an audio element. partTexts: the text of each part (the browser voice says the rest of a sentence from one
    // that failed); partSrc: per part its address, or null when it could not be made; partWait: the part the sentence waits for.
    let partTexts = new Map();
    let partSrc = new Map();
    let partWait = null;     // { i, k, mine }
    let listen = false;      // Listen translated: speak each sentence's translation
    let listenUri = null;    // the voice of the target language
    let translated = new Map(); // per sentence: its translation (a sentence with none is not kept)
    let translating = null;  // { i, mine }: the sentence held waits for its translation
    let generation = 0;      // only the newest utterance's events count
    let aside = 0;           // the same for a preview or a single word
    let asideOn = false;
    let asideAudio = null;   // a Kokoro preview's audio (playOnce)
    let voice = null, rate = 1, pitch = 1;
    let listener = null;
    // "tell" entries: every event the app is told, with its sentence, so a check can count one start and one finished per sentence.
    const tell = (event, i = index) => { note("tell", { ev: event, i }); globalThis.parrotMedia?.speech(event); if (listener) listener(event, i); };

    let volume = 1;          // the sleep timer's fade
    // parrotSpeechVolume is a test knob: 0 keeps a driven Mac silent.
    const loudness = () => volume * (globalThis.parrotSpeechVolume ?? 1);

    const pick = (uri) => (uri && synth.getVoices().find((v) => v.voiceURI === uri)) || null;

    function utterance(text, kind, i, uri, r, p) {
        const u = new Utterance(text);
        const chosen = pick(uri);
        if (chosen) { u.voice = chosen; u.lang = chosen.lang; }
        u.rate = r;
        u.pitch = p;
        u.volume = loudness();
        const about = { kind, i, voice: chosen ? chosen.name : "(default)", rate: r, pitch: p };
        note("speak", { ...about, chars: text.length });
        for (const event of ["start", "boundary", "end", "error", "pause", "resume"]) {
            u.addEventListener(event, (e) => note(event, {
                kind, i, ...(event === "boundary" ? { at: e.charIndex } : {}), ...(event === "error" ? { error: e.error } : {}),
            }));
        }
        return u;
    }

    // Empties the browser's queue. A queue left paused swallows whatever is spoken next.
    function clear() {
        if (!synth.speaking && !synth.pending && !synth.paused) return;
        // Brave's system voice cannot resume an empty queue; clear the pause while it still has the utterance.
        if (synth.paused) synth.resume();
        synth.cancel();
        note("cancel");
    }

    function silenceAudio() {
        if (audio) { audio.pause(); audio = null; }
    }

    function speakAt(i) {
        const mine = ++generation;
        clear();
        silenceAudio();
        index = i;
        running = true;
        paused = false;
        lost = false;
        waiting = null;
        partWait = null;
        current = null; // a resume must not take an earlier sentence's paused utterance for this one
        tell("sentence", i);
        if (listen) speakTranslation(i, mine);
        else if (prepared[i]) playAudio(i, mine, prepared[i], audioSpeed);
        else if (!neural) speakText(i, mine);
        else if (made.has(i)) fromKokoro(i, mine);
        else {
            waiting = { i, mine };
            tell("need", i);
            // A voice busy with an earlier sentence (the reader jumped) may not answer in time: the browser voice reads this one,
            // so the app's start timeout (30 s) never fails the reader. shortcut: onnxruntime cannot abort a run.
            setTimeout(() => {
                // "late": the app shows its once-per-reader fallback line. A pause stops this; the resume's speakAt waits again.
                if (waiting && waiting.i === i && waiting.mine === mine && mine === generation && running) { waiting = null; tell("late", i); speakText(i, mine); }
            }, neuralWaitMs);
        }
    }

    // The translation of sentence i in the target voice; read as it is (with the chosen voice) when there is none, or none in time.
    function speakTranslation(i, mine) {
        translating = null;
        if (translated.has(i)) return speakText(i, mine, translated.get(i), listenUri);
        translating = { i, mine };
        setTimeout(() => {
            if (translating && translating.i === i && translating.mine === mine && mine === generation && running) {
                translating = null;
                note("translationLate", { i });
                speakText(i, mine);
            }
        }, listenWaitMs);
    }

    function fromKokoro(i, mine) {
        const src = made.get(i);
        if (src) playAudio(i, mine, src, neuralSpeed); // made at the reading rate already, unless the voice caps it (TtsSpeechRate)
        else speakText(i, mine);
    }

    // After sentence i: the next one, or the chapter is complete.
    function finishedAt(i) {
        tell("finished", i);
        if (i + 1 < texts.length) return speakAt(i + 1);
        end();
        tell("chapterEnd", i);
    }

    // Part k of sentence i: its audio, else (not made yet) wait for it, else (it could not be made) the browser voice says the rest.
    function playPart(i, mine, k) {
        const srcs = partSrc.get(i);
        if (!srcs || !srcs.has(k)) {
            const wait = partWait = { i, k, mine };
            // The wait's own object, not its fields: a pause and resume make an equal one, whose timer is the newer.
            setTimeout(() => {
                if (partWait === wait && mine === generation && running) { partWait = null; tell("late", i); speakRest(i, mine, k); }
            }, neuralWaitMs);
            return;
        }
        const src = srcs.get(k);
        if (src) playAudio(i, mine, src, neuralSpeed, k);
        else speakRest(i, mine, k);
    }

    // The text of parts k.. in the browser voice, once; the sentence's "start" was told with its first part.
    function speakRest(i, mine, k) {
        speakText(i, mine, partTexts.get(i).slice(k).join(" "), voice, true);
    }

    function playAudio(i, mine, src, speed, k = 0) {
        const a = makeAudio(src);
        a.started = k > 0; // only the sentence's first sound tells "start"

        a.volume = loudness();
        a.playbackRate = speed;
        note("audio", { i, rate: a.playbackRate });
        let failed = false;
        // Audio that will not play is spoken instead: the sentence is never skipped.
        const fail = (error) => {
            if (mine !== generation || failed) return;
            failed = true;
            note("audioError", { i, error: String(error && (error.message || error.type) || "error") });
            a.pause();
            if (audio === a) audio = null;
            // Paused: resume() finds no audio and speaks the sentence then.
            if (!paused) { if (k > 0) speakRest(i, mine, k); else speakText(i, mine); }
            // Paused on a part that failed: resume tries that part again (and speaks the rest when it fails again), not the whole sentence.
            else if (k > 0) partWait = { i, k, mine };
        };
        // `started` on the element: a resume before the first sound leaves "start" to this event.
        a.addEventListener("playing", () => { if (mine === generation && !a.started) { a.started = true; tell("start", i); } });
        a.addEventListener("ended", () => {
            if (mine !== generation || failed) return;
            note("end", { kind: "audio", i });
            audio = null;
            if (k + 1 < (partTexts.get(i)?.length ?? 0)) return playPart(i, mine, k + 1);
            finishedAt(i);
        });
        a.addEventListener("error", fail);
        audio = a;
        const playing = a.play();
        if (playing && playing.catch) playing.catch(fail);
    }

    function speakText(i, mine, text = texts[i], uri = voice, told = false) {
        const u = utterance(text, "sentence", i, uri, rate, pitch);
        u.addEventListener("start", () => { if (mine === generation && !told) tell("start", i); });
        u.addEventListener("resume", () => { if (mine === generation) { u.resumed = true; } });
        u.addEventListener("end", () => {
            if (mine !== generation) return; // cancelled: a skip, a stop or a restart owns the queue
            finishedAt(i);
        });
        u.addEventListener("error", (e) => {
            if (mine !== generation || e.error === "interrupted" || e.error === "canceled") return;
            end();
            tell("error", i);
        });
        current = u;
        synth.speak(u);
    }

    function end() {
        generation++;
        waiting = null;
        partWait = null;
        translating = null;
        silenceAudio();
        index = -1;
        running = false;
        paused = false;
        lost = false;
        current = null;
    }

    const engine = {
        log,
        setListener(callback) { listener = callback; },
        // What the app decided (a start asked for, its outcome), kept in the same log.
        mark(text) { note("app", { text }); },
        setSentences(json) { texts = JSON.parse(json); prepared = []; made = new Map(); translated = new Map(); translating = null; neuralRound++; partTexts = new Map(); partSrc = new Map(); },
        // Listen translated on (spoken in the voice `uri`) or off. What was translated before is dropped; a change applies from the next sentence.
        setListen(on, uri = null) { listen = !!on; listenUri = uri; translated = new Map(); translating = null; },
        // Sentence i's translation (null: none, read it as it is, and not kept: the language pack may be downloaded by the next time).
        // `original` must be the sentence held: an answer for another chapter's is dropped.
        provideTranslation(i, original, text) {
            if (!listen || texts[i] !== original) return;
            if (text) translated.set(i, text);
            note("translated", { i, ok: !!text });
            const w = translating;
            if (!w || w.i !== i || w.mine !== generation || !running) return;
            if (text) speakTranslation(i, w.mine);
            else { translating = null; speakText(i, w.mine); }
        },
        // Kokoro on or off; either way what it made before is dropped. The round goes with provide().
        setNeural(on, speed = 1) {
            const w = waiting;
            neural = !!on; neuralSpeed = speed; made = new Map(); waiting = null; partWait = null; partTexts = new Map(); partSrc = new Map();
            // Kokoro gone (its pack deleted) while a sentence waited for it: the browser voice reads it. A task later, so
            // a restart in the same task (a voice switch: setNeural then playFrom) speaks it once; Chrome can drop an
            // utterance spoken right after a cancel(), and the start then times out.
            if (!neural && w) setTimeout(() => { if (w.mine === generation && running) speakText(w.i, w.mine); }, 0);
            return ++neuralRound;
        },
        // Sentence i's audio was let go (far behind the one playing): a skip back asks for it again.
        forget(round, i) { if (round === neuralRound) { made.delete(i); partTexts.delete(i); partSrc.delete(i); } },
        // Part k (1 and up) of sentence i's audio (an address, or null: it could not be made), made in `round`.
        providePart(round, i, k, src) {
            if (round !== neuralRound) return;
            if (!partSrc.has(i)) partSrc.set(i, new Map());
            partSrc.get(i).set(k, src || null);
            note("madePart", { i, k, ok: !!src });
            const w = partWait;
            if (w && w.i === i && w.k === k && w.mine === generation && running) { partWait = null; playPart(i, w.mine, k); }
        },
        // Sentence i's Kokoro audio (an address, or null: speak it instead), made in `round`; `partsJson`: the texts of its parts when it is made in parts, `src` being the first.
        provide(round, i, src, partsJson = null) {
            if (round !== neuralRound) return;
            made.set(i, src || null);
            if (partsJson && src) partTexts.set(i, JSON.parse(partsJson)); else partTexts.delete(i);
            note("made", { i, ok: !!src });
            const w = waiting;
            if (w && w.i === i && w.mine === generation && running) { waiting = null; fromKokoro(i, w.mine); }
        },
        // For the sentences just set: one audio address or null each, played at setVoice's audio speed.
        setPrepared(json) { prepared = JSON.parse(json); },
        held() { return texts; }, // for web/tools/read-aloud-check.mjs
        // Used by every utterance (and prepared audio, at `newAudioSpeed`) from now on; the caller restarts the current sentence if it wants.
        setVoice(uri, newRate, newPitch, newAudioSpeed = 1) { voice = uri; rate = newRate; pitch = newPitch; audioSpeed = newAudioSpeed; },
        // shortcut: an utterance keeps the volume it started with, so a spoken voice fades by sentence; browsers offer no live change.
        setVolume(value) {
            volume = value;
            if (audio) audio.volume = loudness();
        },
        playFrom(i) { if (i >= 0 && i < texts.length) speakAt(i); },

        pause() {
            if (!running) return;
            running = false;
            paused = true;
            if (audio) audio.pause();
            else if (!partWait) synth.pause();
            tell("paused");
        },

        // Never starts fresh: only continues the sentence held.
        resume() {
            if (index < 0 || !paused) return;
            const held = current, mine = generation, i = index;
            if (partWait && partWait.mine === mine) { // between two parts: the next one goes on
                const { k } = partWait;
                running = true;
                paused = false;
                partWait = null;
                tell("start", i);
                return playPart(i, mine, k);
            }
            if (audio && !lost) {
                running = true;
                paused = false;
                const playing = audio.play();
                if (playing && playing.catch) playing.catch(() => { if (mine === generation) speakAt(i); });
                // Not yet sounded: its "playing" event says "start", once.
                if (audio.started) tell("start", i);
                return;
            }
            if (lost || !held || !synth.paused) return speakAt(i);
            running = true;
            paused = false;
            synth.resume();
            tell("start", i);
            // shortcut: some browsers (Chrome on Android) drop a paused utterance; if it does not
            // come back, the sentence is spoken again from its start.
            setTimeout(() => { if (mine === generation && running && !held.resumed && !synth.speaking) speakAt(i); }, 1000);
        },

        stop() {
            const was = index;
            end();
            globalThis.parrotMedia?.speech("stopped"); // also when nothing was held (after a book's end)
            if (!asideOn) clear();
            if (was >= 0) tell("stopped", was);
        },

        // Past the last sentence the chapter is complete, as on Android.
        next() {
            if (index < 0) return;
            if (index + 1 < texts.length) return speakAt(index + 1);
            const was = index;
            end();
            clear();
            tell("chapterEnd", was);
        },
        previous() { if (index > 0) speakAt(index - 1); },

        // A voice preview or a single word. The browser has one queue, so a sentence paused for
        // it cannot be kept: it is spoken again from its start on resume.
        speakOnce(text, uri, r, p, callback) {
            const mine = ++aside;
            if (current || audio) { generation++; lost = true; silenceAudio(); }
            if (running) { running = false; paused = true; tell("paused"); }
            clear();
            asideOn = true;
            const u = utterance(text, "aside", -1, uri, r, p);
            const done = (event) => { if (mine === aside) { if (event !== "start") asideOn = false; callback(event); } };
            u.addEventListener("start", () => done("start"));
            u.addEventListener("end", () => done("end"));
            u.addEventListener("error", () => done("error"));
            synth.speak(u);
        },
        // A Kokoro voice's preview: its audio, in the place speakOnce gives an utterance.
        playOnce(src, callback) {
            const mine = ++aside;
            if (current || audio) { generation++; lost = true; silenceAudio(); }
            if (running) { running = false; paused = true; tell("paused"); }
            clear();
            if (asideAudio) asideAudio.pause();
            asideOn = true;
            const a = asideAudio = makeAudio(src);
            a.volume = loudness();
            note("speak", { kind: "aside", i: -1, voice: "kokoro" });
            const done = (event) => {
                if (mine !== aside) return;
                if (event !== "start") { asideOn = false; asideAudio = null; }
                callback(event);
            };
            a.addEventListener("playing", () => done("start"), { once: true });
            a.addEventListener("ended", () => done("end"));
            a.addEventListener("error", () => done("error"));
            const playing = a.play();
            if (playing && playing.catch) playing.catch(() => done("error"));
        },
        stopOnce() {
            if (!asideOn) return; // nothing of ours in the queue: leave the sentence alone
            aside++;
            asideOn = false;
            if (asideAudio) { asideAudio.pause(); asideAudio = null; }
            clear();
        },

        // The browser's voices as JSON, once it has them: the list is empty until "voiceschanged".
        voices(callback) {
            let answered = false;
            const answer = () => {
                if (answered) return;
                answered = true;
                const names = (type) => { try { return new Intl.DisplayNames(["en"], { type }); } catch (_) { return null; } };
                const languages = names("language"), regions = names("region");
                const of = (table, code) => { try { return (table && code && table.of(code)) || ""; } catch (_) { return ""; } };
                const list = synth.getVoices().map((v) => {
                    const [language, region] = (v.lang || "").replace("_", "-").split("-");
                    return {
                        id: v.voiceURI, name: v.name, lang: (v.lang || "").replace("_", "-"), local: !!v.localService, isDefault: !!v.default,
                        language: of(languages, language) || language || "", region: of(regions, region && region.length === 2 ? region.toUpperCase() : ""),
                    };
                });
                note("voices", { count: list.length });
                callback(JSON.stringify(list));
            };
            if (synth.getVoices().length) return answer();
            synth.addEventListener("voiceschanged", answer, { once: true });
            setTimeout(answer, 2000); // a browser with no voices never fires the event
        },
    };
    return engine;
}

export function installParrotSpeech() {
    if (globalThis.parrotSpeech || !globalThis.speechSynthesis) return;
    globalThis.parrotSpeech = createReadAloud(globalThis.speechSynthesis, globalThis.SpeechSynthesisUtterance, () => performance.now());
    // A page that goes away while speaking would otherwise leave the browser talking.
    globalThis.addEventListener("pagehide", () => globalThis.speechSynthesis.cancel());
}
