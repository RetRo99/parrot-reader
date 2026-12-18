// The page's side of WebExtras.kt: files dragged onto the window, the browser's offer to install
// the app, and the network going and coming back. Compose draws all of it; this only passes the
// events on (WebExtrasGlue.kt).

// --- Install ---
// The offer can come before the app has started, so it is kept from the first moment. The
// browser's own mini bar is held back: the app offers install in the footer and settings.
let offer = null, offerChanged = () => {};
addEventListener("beforeinstallprompt", (event) => {
    event.preventDefault();
    offer = event;
    offerChanged(true);
});
addEventListener("appinstalled", () => {
    offer = null;
    offerChanged(false);
});

export function watchInstall(changed) {
    offerChanged = changed;
    changed(offer !== null);
}

// Shows the browser's install dialog. An offer can be shown once; the browser makes a new one
// later if the user said no. Answers "accepted", "dismissed", or "" when there was none.
export async function install() {
    const shown = offer;
    if (!shown) return "";
    offer = null;
    offerChanged(false);
    await shown.prompt();
    return (await shown.userChoice).outcome;
}

// Where the app is installed from, for the card.
export function siteName() {
    return location.host;
}

// --- Online ---
export function watchOnline(changed) {
    const tell = () => changed(navigator.onLine);
    addEventListener("online", tell);
    addEventListener("offline", tell);
    tell();
}

// --- Dropped files ---
// Only drags that carry files: a dragged link or text is left to the browser. Every element the
// pointer crosses gives its own dragenter and dragleave, so the drag is over the window while
// more were entered than left. Names are hidden from the page until the drop; the count is not.
const carriesFiles = (event) => !!event.dataTransfer?.types.includes("Files");
export function watchDrops(over, gone, dropped) {
    let depth = 0;
    addEventListener("dragenter", (event) => {
        if (!carriesFiles(event)) return;
        event.preventDefault();
        if (depth++ === 0) over([...event.dataTransfer.items].filter((item) => item.kind === "file").length);
    });
    addEventListener("dragover", (event) => {
        if (!carriesFiles(event)) return;
        event.preventDefault();   // without this the browser opens the file instead of dropping it here
        event.dataTransfer.dropEffect = "copy";
    });
    addEventListener("dragleave", (event) => {
        if (carriesFiles(event) && depth > 0 && --depth === 0) gone();
    });
    addEventListener("drop", (event) => {
        if (!carriesFiles(event)) return;
        event.preventDefault();
        depth = 0;
        gone();
        dropped([...event.dataTransfer.files]);
    });
}

// --- Files the installed app is opened with ---
// The manifest's file_handlers make the installed app an "Open with" choice for book files
// (Chromium only); the browser hands them over through launchQueue. Files that come while no
// screen takes them (the front page) wait for one. Without launchQueue nothing happens.
let launched = [];
let takeLaunched = null;
if ("launchQueue" in globalThis) {
    globalThis.launchQueue.setConsumer(async (params) => {
        const files = await Promise.all((params.files ?? []).map((handle) => handle.getFile()));
        if (files.length === 0) return;
        if (takeLaunched) takeLaunched(files); else launched.push(...files);
    });
}
export function watchLaunches(opened) {
    takeLaunched = opened;
    if (launched.length > 0) opened(launched.splice(0));
}
export function stopLaunches() {
    takeLaunched = null;
}
