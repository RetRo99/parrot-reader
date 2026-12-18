// The options page: approved servers (the extension's granted host permissions), each with Remove.
const $ = (id) => document.getElementById(id);
$("version").textContent = chrome.runtime.getManifest().version;

// Firefox: the approved origins (each with its host's permission); Chromium: the granted permissions.
async function entries() {
    const { origins } = await chrome.permissions.getAll();
    if (!PER_HOST) return origins;
    const granted = new Set(origins);
    return (await approvedList()).filter((o) => granted.has(patternOf(o)));
}

// Firefox: forget the origin, and give back the host's permission when no other approved port uses it.
async function removeEntry(entry) {
    if (!PER_HOST) return chrome.permissions.remove({ origins: [entry] });
    const rest = (await approvedList()).filter((o) => o !== entry);
    await setApprovedList(rest);
    if (!rest.some((o) => patternOf(o) === patternOf(entry))) await chrome.permissions.remove({ origins: [patternOf(entry)] });
    return true;
}

async function show() {
    const origins = await entries();
    $("list").replaceChildren(...origins.map((pattern) => {
        const origin = PER_HOST ? pattern : originOfPattern(pattern), li = document.createElement("li"), name = document.createElement("span"), remove = document.createElement("button");
        li.dataset.origin = origin || pattern;
        name.className = "addr-inline"; name.textContent = origin || pattern;
        remove.textContent = "Remove"; remove.setAttribute("aria-label", "Remove " + (origin || pattern));
        remove.onclick = async () => {
            try {
                const removed = await removeEntry(pattern);
                $("status").className = ""; $("status").textContent = removed ? `Removed ${origin || pattern}.` : `${origin || pattern} was not removed.`;
            } catch (e) { $("status").className = "error"; $("status").textContent = `Could not remove ${origin || pattern}: ${e.message}`; }
            show();
        };
        li.append(name, remove);
        return li;
    }));
    $("empty").hidden = origins.length > 0;
}
chrome.permissions.onAdded.addListener(show);
chrome.permissions.onRemoved.addListener(show);
chrome.storage?.onChanged.addListener(show);
show();
