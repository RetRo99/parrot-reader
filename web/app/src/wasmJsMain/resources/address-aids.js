// The address aids (?reset wipes this browser's books, settings and sign-in; ?import=<file>,
// repeatable, and &together import books; ?cloud=local|parrot picks the server; ?mobi-check=<file>
// runs the MOBI worker) are for this
// machine only. Anywhere else they are taken out of the address before any other script reads it
// (shell.js, cloud-config.js, Main.kt), so a link cannot carry them. Other parameters stay,
// ?code and ?error of the Google return among them. First script of index.html.
// Self-check: node web/tools/release-check.mjs
(() => {
    if (["localhost", "127.0.0.1", "[::1]"].includes(location.hostname)) return;
    const query = new URLSearchParams(location.search);
    const aids = ["reset", "import", "together", "cloud", "mobi-check"].filter((name) => query.has(name));
    if (!aids.length) return;
    for (const name of aids) query.delete(name);
    history.replaceState(history.state, "", location.pathname + (query.size ? "?" + query : "") + location.hash);
})();
