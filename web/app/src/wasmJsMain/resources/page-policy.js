// The app page's content policy (docs/web-page-policy-plan.txt), put in by the page's first script.
// Blob chapters inherit it from the page they are made in, so it is in force before a chapter is
// parsed: no event attribute or inline script of a book runs, even where the chapter's own meta
// policy comes too late (Firefox: attributes on <html>, or before a late <head>).
// It is a meta policy (no host headers needed) but not written in index.html, because it names a
// nonce made on every load, which reader-glue.mjs run() needs for its script in a chapter (the
// chapter's policy names the same nonce: book-files.mjs). Policies only add up, so a static one
// could not let that script in.
// Left open on purpose: connect, image, font, media and style addresses (the person's own servers;
// also PostHog's https://eu.i.posthog.com in a release).
// PostHog's script host https://eu-assets.i.posthog.com: posthog-js loads its exception
// autocapture (and its remote settings, config.js) from there in a release; everything else it
// could load from there is turned off before it starts (web/analytics PostHogJsLockDown.kt).
// A blob chapter keeps its own stricter policy on top (book-files.mjs), so no chapter can load it.
(() => {
    const nonce = crypto.randomUUID().replace(/-/g, "");
    // The development build's webpack output wraps each module in eval (build.gradle.kts turns this on there only).
    const development = false;
    Object.defineProperty(globalThis, "parrotPageNonce", { value: nonce });
    const meta = document.createElement("meta");
    meta.httpEquiv = "Content-Security-Policy";
    meta.content = `script-src 'self' https://eu-assets.i.posthog.com blob: 'wasm-unsafe-eval'${development ? " 'unsafe-eval'" : ""} 'nonce-${nonce}'; object-src 'none'; base-uri 'self'`;
    document.head.append(meta);
})();
