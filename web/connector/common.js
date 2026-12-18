// Shared by the service worker and the extension's own pages.
const PROTOCOL = 1;

// "scheme://host:port" of an http or https address, or null. A "*" host ("http://*" parses) would be a
// wildcard in its host-permission pattern (patternOf), covering every host: never an origin.
function originOf(url) {
    try { const u = new URL(url); return /^https?:$/.test(u.protocol) && !u.hostname.includes("*") ? u.origin : null; } catch (_) { return null; }
}

// Firefox match patterns never match when they name a port (measured, Firefox 158): there a host
// permission covers every port of its host, and the exact origins the user approved are kept in
// storage ("approved"). Chromium: the permission itself is per origin.
const PER_HOST = !chrome.runtime.getManifest().externally_connectable;
const approvedList = async () => PER_HOST ? (await chrome.storage.local.get("approved")).approved || [] : [];
const setApprovedList = (list) => chrome.storage.local.set({ approved: [...new Set(list)] });

// The host-permission pattern for exactly one origin (Chromium). The port is always written out: a
// pattern without one matches every port of that host. Firefox: the host's pattern, no port.
function patternOf(origin) {
    const u = new URL(origin);
    if (PER_HOST) return `${u.protocol}//${u.hostname}/*`;
    return `${u.protocol}//${u.hostname}:${u.port || (u.protocol === "https:" ? 443 : 80)}/*`;
}

// Back from a granted pattern to an origin; null for wide patterns such as "http://*/*".
function originOfPattern(pattern) {
    return pattern.includes("*.") || /^\w+:\/\/\*/.test(pattern) ? null : originOf(pattern.replace(/\/\*$/, "/"));
}

// Whether a tabs.onUpdated change means the tab's page is being left (QA-BUG-0353).
// shortcut: a reload of the same address carries no url, so it keeps a pending question; the old page is gone anyway.
const leavesPage = (info) => info.status === "loading" && !!info.url;
