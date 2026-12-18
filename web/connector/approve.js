// The extension's own approval window: one server, the Parrot page that asked.
// Allow calls chrome.permissions.request (needs this click); Chromium then shows its own dialog.
const q = new URLSearchParams(location.search);
const origin = originOf(q.get("origin")) === q.get("origin") ? q.get("origin") : null;
const page = originOf(q.get("page") || "");
const $ = (id) => document.getElementById(id);
$("server").textContent = origin || "(not a server address)";
$("page").textContent = page || "(unknown)";
$("allow").disabled = !origin;

const answer = async (result) => {
    $("allow").disabled = $("deny").disabled = true;
    if (origin) await chrome.runtime.sendMessage({ t: "decided", origin, result }).catch(() => {});
    window.close();
};
$("allow").onclick = async () => {
    $("allow").disabled = $("deny").disabled = true;
    $("status").textContent = "Waiting for your browser's permission prompt...";
    let granted = false;
    try {
        granted = await chrome.permissions.request({ origins: [patternOf(origin)] });
        if (granted && PER_HOST) await setApprovedList([...(await approvedList()), origin]);
    }
    catch (e) { $("status").textContent = "Not allowed: " + e.message; $("status").className = "error"; }
    await answer(granted ? "granted" : "denied");
};
$("deny").onclick = () => answer("denied");
// Keeps the worker awake while the window is open, so the page's question is still waiting.
setInterval(() => chrome.runtime.sendMessage({ t: "ping" }).catch(() => {}), 20000);
