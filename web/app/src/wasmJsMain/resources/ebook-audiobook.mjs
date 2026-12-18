const byId = (id) => document.getElementById(id);
const file = byId("ebook");
const options = byId("options");
const chapter = byId("chapter");
const voiceToggle = byId("voice-toggle");
const voiceChoices = byId("voice-choices");
const voiceGroups = byId("voice-groups");
const voicePacks = [...voiceChoices.querySelectorAll("button")];
const voiceTerms = byId("voice-terms");
const preview = byId("preview");
const convert = byId("convert");
const work = byId("work");
const progress = byId("progress");
const cancel = byId("cancel");
const status = byId("status");
const sample = byId("sample");
const download = byId("download");

let runtime;
let operation;
let bookName;
let selectedVoice;

const voicePack = (id) => id.startsWith("supertonic:") ? "supertonic" : "kokoro";

function showVoicePack(pack) {
    for (const button of voicePacks) button.setAttribute("aria-pressed", String(button.dataset.voicePack === pack));
    for (const group of voiceGroups.children) group.hidden = group.dataset.voicePack !== pack;
    voiceGroups.scrollTop = 0;
}

function setVoicePickerOpen(open) {
    voiceChoices.hidden = !open;
    voiceToggle.setAttribute("aria-expanded", String(open));
    if (open) {
        showVoicePack(voicePack(selectedVoice));
        voiceGroups.querySelector(":checked").focus();
    } else voiceToggle.focus();
}

function showVoices(api) {
    const updateTerms = () => {
        const required = api.needsTerms(selectedVoice);
        voiceTerms.hidden = !required;
        preview.disabled = required;
        convert.disabled = required;
    };
    byId("accept-voice-terms").addEventListener("click", () => {
        api.acceptTerms();
        updateTerms();
        preview.focus();
    });
    const groups = new Map();
    for (const { id, name } of api.voices) {
        const match = name.match(/^(.+) \((?:(US|UK) )?(female|male)\)$/);
        const label = match ? match[1] : name;
        const pack = match?.[2] === "UK" ? "British English" : match?.[2] === "US" ? "American English" : "Supertonic";
        const description = match ? pack + " · " + (match[3] === "female" ? "Female" : "Male") : "Other voices";
        if (!groups.has(description)) {
            const group = document.createElement("fieldset");
            group.dataset.voicePack = voicePack(id);
            const heading = document.createElement("legend");
            heading.textContent = description;
            group.append(heading);
            voiceGroups.append(group);
            groups.set(description, group);
        }
        const choice = document.createElement("label");
        const radio = document.createElement("input");
        radio.type = "radio";
        radio.name = "chapter-voice";
        radio.value = id;
        choice.append(radio, label);
        groups.get(description).append(choice);
        const selectVoice = () => {
            selectedVoice = id;
            byId("voice-name").textContent = label;
            byId("voice-description").textContent = description;
            voiceToggle.setAttribute("aria-label", "Change voice, " + label + ", " + description);
            updateTerms();
        };
        radio.addEventListener("change", () => {
            selectVoice();
            clearResults();
        });
        if (!selectedVoice) {
            radio.checked = true;
            selectVoice();
        }
    }
}

voiceToggle.addEventListener("click", () => setVoicePickerOpen(voiceChoices.hidden));
for (const button of voicePacks) button.addEventListener("click", () => showVoicePack(button.dataset.voicePack));
document.addEventListener("keydown", (event) => {
    if (event.key !== "Escape" || voiceChoices.hidden) return;
    // WebKit can leave focus on the body after a pointer selects a radio.
    if (event.target === document.body || event.target === voiceToggle || voiceChoices.contains(event.target)) {
        event.preventDefault();
        setVoicePickerOpen(false);
    }
});

function startRuntime() {
    // Keep the landing page small. A file selection starts the existing WebAssembly runtime
    // in converter mode. That mode has no account, library database or analytics.
    return runtime ??= new Promise((resolve, reject) => {
        const script = document.createElement("script");
        const fail = (retry) => {
            clearTimeout(timer);
            script.onerror = null;
            script.remove();
            if (retry) {
                runtime = undefined;
                delete globalThis.parrotAudiobookReady;
            }
            reject(new Error(retry
                ? "The converter couldn’t start. Check your connection and choose the EPUB again."
                : "The converter couldn’t start in time. Reload the page to try again."));
        };
        const timer = setTimeout(() => fail(false), 90_000);
        globalThis.parrotAudiobookReady = (api) => {
            clearTimeout(timer);
            delete globalThis.parrotAudiobookReady;
            resolve(api);
        };
        script.src = "/parrot.js";
        script.onerror = () => fail(true);
        document.head.append(script);
    });
}

function stopSample() {
    if (sample.hidden) return;
    sample.pause();
    URL.revokeObjectURL(sample.getAttribute("src"));
    sample.removeAttribute("src");
    sample.load();
    sample.hidden = true;
}

function clearResults() {
    stopSample();
    if (!download.hidden) URL.revokeObjectURL(download.href);
    download.removeAttribute("href");
    download.hidden = true;
    status.textContent = "";
}

file.disabled = !globalThis.isSecureContext;
if (file.disabled) status.textContent = "Open this page over HTTPS to convert an EPUB.";
file.addEventListener("change", async () => {
    const picked = file.files[0];
    if (!picked) return;
    clearResults();
    options.hidden = true;
    file.disabled = true;
    progress.setAttribute("aria-label", "Opening EPUB");
    cancel.hidden = true;
    work.hidden = false;
    showProgress("Checking your EPUB…", -1);
    try {
        // File pickers can ignore accept. An EPUB starts with a ZIP local file header.
        const header = await picked.slice(0, 4).arrayBuffer();
        if (header.byteLength !== 4 || new DataView(header).getUint32(0, true) !== 0x04034b50) {
            throw new Error("This file isn’t an EPUB. Choose an .epub file.");
        }
        showProgress("Starting the converter…", -1);
        const api = await startRuntime();
        showProgress("Reading the EPUB…", -1);
        const labels = await api.openBook(picked);
        if (labels === "protected") throw new Error("This EPUB is copy-protected. Choose another file.");
        if (labels === "invalid") throw new Error("This file couldn’t be opened as an EPUB. Choose another file.");
        const chapters = JSON.parse(labels);
        if (!chapters.length) throw new Error("This EPUB has no readable chapters.");
        bookName = picked.name.replace(/\.epub$/i, "");
        const items = document.createDocumentFragment();
        chapters.forEach((label, i) => items.append(new Option(label, i)));
        chapter.replaceChildren(items);
        if (!selectedVoice) showVoices(api);
        options.hidden = false;
        status.textContent = chapters.length === 1 ? "1 chapter ready." : chapters.length + " chapters ready.";
    } catch (error) {
        status.textContent = error instanceof Error ? error.message : "This EPUB couldn’t be opened.";
        file.value = "";
    } finally {
        work.hidden = true;
        file.disabled = false;
        if (document.activeElement === document.body) (options.hidden ? file : chapter).focus();
    }
});

chapter.addEventListener("change", clearResults);

function showProgress(label, done, total = 100) {
    if (status.textContent !== label) status.textContent = label;
    if (done < 0) progress.removeAttribute("value");
    else {
        progress.max = total;
        progress.value = done;
    }
}

function encode(worker, input, signal) {
    return new Promise((resolve, reject) => {
        signal.throwIfAborted();
        const finish = (action, value) => {
            signal.removeEventListener("abort", abort);
            worker.onmessage = null;
            worker.onerror = null;
            action(value);
        };
        const abort = () => finish(reject, signal.reason);
        signal.addEventListener("abort", abort, { once: true });
        worker.onerror = (event) => {
            event.preventDefault();
            finish(reject, new Error("The MP3 encoder couldn’t start. Try again in a recent browser."));
        };
        worker.onmessage = ({ data }) => {
            if (data?.error) finish(reject, new Error("The voice audio couldn’t be encoded."));
            else finish(resolve, data);
        };
        worker.postMessage(input, input instanceof ArrayBuffer ? [input] : []);
    });
}

async function run(isPreview) {
    if (operation) return;
    const api = await runtime;
    if (operation) return;
    stopSample();
    const aborter = new AbortController();
    const { signal } = aborter;
    operation = aborter;
    const controls = [file, chapter, voiceToggle, preview, convert, ...voicePacks, ...voiceGroups.children];
    for (const control of controls) control.disabled = true;
    progress.setAttribute("aria-label", "Conversion progress");
    cancel.hidden = false;
    cancel.disabled = false;
    work.hidden = false;
    cancel.focus();
    showProgress("Reading the chapter…", -1);
    let worker;
    let cancelling;
    const stop = () => {
        cancel.disabled = true;
        aborter.abort();
        status.textContent = "Cancelling…";
        cancelling = api.cancel().catch(() => {});
    };
    cancel.addEventListener("click", stop, { once: true });

    try {
        const units = JSON.parse(await api.chapter(Number(chapter.value)));
        signal.throwIfAborted();
        if (!units.length) throw new Error("This chapter has no text to read. Try another chapter.");
        showProgress("Getting the voice ready…", -1);
        const error = await api.prepare(selectedVoice, (percent) => {
            if (signal.aborted) return;
            showProgress(percent < 0 ? "Getting the voice ready…" : "Downloading the voice files…", percent);
        });
        signal.throwIfAborted();
        if (error) throw new Error(error);
        if (isPreview) {
            showProgress("Making a voice preview…", -1);
            const url = await api.synthesize(units[0], selectedVoice);
            if (signal.aborted && url) URL.revokeObjectURL(url);
            signal.throwIfAborted();
            if (!url) throw new Error("The voice couldn’t read this text. Try another chapter.");
            sample.src = url;
            sample.hidden = false;
            status.textContent = "Voice preview ready.";
            // Safari may require a second tap after the asynchronous synthesis.
            sample.play().catch(() => {});
            return;
        }

        for (const [index, words] of units.entries()) {
            signal.throwIfAborted();
            showProgress("Generating chapter audio…", index, units.length);
            const url = await api.synthesize(words, selectedVoice);
            if (!url) {
                signal.throwIfAborted();
                throw new Error("The voice stopped while reading this chapter. Try again.");
            }
            try {
                const wav = await fetch(url, { signal }).then((answer) => answer.arrayBuffer());
                worker ??= new Worker("/ebook-audiobook-encoder.mjs", { type: "module" });
                await encode(worker, wav, signal);
            } finally {
                URL.revokeObjectURL(url);
            }
        }
        showProgress("Finishing your MP3…", -1);
        const mp3 = await encode(worker, "finish", signal);
        signal.throwIfAborted();
        if (!mp3.size) throw new Error("The encoder didn’t return any audio. Try again.");
        if (!download.hidden) URL.revokeObjectURL(download.href);
        download.href = URL.createObjectURL(mp3);
        download.download = (bookName + " - " + chapter.selectedOptions[0].text).replace(/[\\/:*?"<>|\u0000-\u001f]/g, "_").slice(0, 150) + ".mp3";
        download.hidden = false;
        status.textContent = "Your MP3 is ready.";
    } catch (error) {
        status.textContent = signal.aborted ? "Cancelled." : error instanceof Error ? error.message : "This chapter couldn’t be converted. Try again.";
    } finally {
        worker?.terminate();
        await cancelling;
        // Cancelled work may have been between awaits when the action was stopped.
        if (signal.aborted) status.textContent = "Cancelled.";
        const restoreFocus = document.activeElement === cancel || document.activeElement === document.body;
        cancel.removeEventListener("click", stop);
        work.hidden = true;
        for (const control of controls) control.disabled = false;
        operation = null;
        if (restoreFocus) (isPreview ? preview : convert).focus();
    }
}

preview.addEventListener("click", () => run(true));
convert.addEventListener("click", () => run(false));
