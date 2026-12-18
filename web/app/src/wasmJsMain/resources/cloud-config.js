// Which Parrot Cloud the web app talks to. Read once at start by the app
// (PlatformCloudModule.wasmJs.kt) from globalThis.parrotCloud.
//
// A release (built with -Pweb.release, web/app/build.gradle.kts) knows only the real Parrot
// project: the build sets `release` true and leaves out every line marked "not in a release".
// Any other build: the default is the local Supabase stack on this machine (`supabase start`; the
// key is the standard local development one that `supabase status` prints). The real Parrot
// project is used only after the app has been opened once with ?cloud=parrot; the choice is
// remembered for this browser. ?cloud=local goes back, and so does ?reset (it clears
// localStorage). The aids work only on localhost (address-aids.js).
// Both keys are publishable keys, public by design.
// Self-check: node web/tools/release-check.mjs
(() => {
    const release = false;
    globalThis.parrotRelease = release;
    // The app's version, written here by every build from gradle.properties (Settings shows it).
    globalThis.parrotVersion = { name: "unset", code: 0 };
    const settings = {
        local: { url: "http://127.0.0.1:54321", key: "sb_publishable_ACJWlzQHlZjBrEguHvfOxg_3BJgxAaH" }, // not in a release
        // The address and key of the Android app (androidApp/src/main/AndroidManifest.xml).
        parrot: { url: "https://your-project.supabase.co", key: "YOUR_SUPABASE_PUBLISHABLE_KEY" },
    };
    let name = release ? "parrot" : "local";
    if (!release) {
        const asked = new URLSearchParams(location.search).get("cloud");
        try {
            if (asked !== null && Object.hasOwn(settings, asked)) localStorage.setItem("parrot-cloud", asked);
            name = localStorage.getItem("parrot-cloud") ?? name;
        } catch (_) { /* no storage: the default */ }
        if (!Object.hasOwn(settings, name)) name = "local";
    }
    // "Continue with Google" sends the tab to the cloud, and the cloud sends it back to returnTo:
    // this page's own address without its query, wherever the app is served. That exact address
    // has to be on the cloud project's list of allowed return addresses.
    const returnTo = location.origin + location.pathname;
    // The tab comes back as an ordinary load with ?code=... (or ?error=...). The code is taken
    // out of the address bar here, before the app starts: the Supabase library would otherwise
    // use it up by itself, past the app's own sign-in. Without the verifier the same browser
    // stored when it left, a code cannot be used, so then it is only removed. ?error, or a code
    // with no verifier, is a sign-in that did not complete: the app says so once it shows (Main.kt).
    let returned = null;
    let googleFailed = false;
    // GoTrue's answer when the database refused to create the account (closed sign-up): "Database error saving new user".
    let googleNewUserRefused = false;
    const query = new URLSearchParams(location.search);
    // Only a load that follows our own "Continue with Google" press is a Google return: the press
    // leaves a marker in sessionStorage (PlatformCloudModule.wasmJs.kt), read and cleared here.
    // A ?code from another flow (reset, confirmation) is left alone for the library.
    let googlePending = false;
    try {
        googlePending = sessionStorage.getItem("parrot-google-pending") === "1";
        sessionStorage.removeItem("parrot-google-pending");
    } catch (_) { /* no storage: not a Google return */ }
    if (googlePending && (query.has("code") || query.has("error"))) {
        googleNewUserRefused = query.get("error") === "server_error" && /saving new user/i.test(query.get("error_description") ?? "");
        const verifiers = {};
        try {
            for (const [key, value] of Object.entries(localStorage)) if (key.endsWith("supabase_code_verifier")) verifiers[key] = value;
        } catch (_) { /* no storage: no verifier */ }
        if (query.has("code") && Object.keys(verifiers).length) returned = { query: location.search.slice(1), verifiers };
        else googleFailed = true;
        for (const name of ["code", "error", "error_code", "error_description"]) query.delete(name);
        history.replaceState(null, "", location.pathname + (query.size ? "?" + query : "") + location.hash);
    }
    // A password reset link lands here (the app's "Forgot password?" asks with this page as its
    // return address) with #access_token=...&type=recovery, or #error_code=... once it has expired
    // or been used. Taken out of the address bar before the app starts, like the code above, so the
    // Supabase library does not sign in with it; the app shows "Set a new password" (Main.kt).
    // The token is a JWT; its email lets the password manager tie the new password to the saved login.
    const tokenEmail = (token) => {
        try { return JSON.parse(atob(token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/"))).email || ""; } catch (_) { return ""; }
    };
    let recovery = null;
    const hash = new URLSearchParams(location.hash.slice(1));
    if (hash.get("type") === "recovery" && hash.get("access_token")) recovery = { token: hash.get("access_token"), expired: false, email: tokenEmail(hash.get("access_token")) };
    else if (hash.has("error_code")) recovery = { token: "", expired: true };
    if (recovery) history.replaceState(null, "", location.pathname + location.search);
    globalThis.parrotCloud = { name, ...settings[name], returnTo, returned, googleFailed, googleNewUserRefused, recovery };
    // The app reads the recovery once; the token is then gone from the global (Main.kt).
    globalThis.parrotCloud.takeRecovery = () => { const taken = globalThis.parrotCloud.recovery; globalThis.parrotCloud.recovery = null; return taken; };
    // Dropbox sign-in (PlatformDropboxModule.wasmJs.kt; docs/web-dropbox-signin-plan.md). Dropbox sends
    // the browser back to dropbox-callback.html on this origin, and only to an address on the Dropbox
    // app console's list, matched exactly. On any other origin the key stays blank: Dropbox is off.
    // The key is the phones' debug app key (androidApp/src/debug/AndroidManifest.xml), public under
    // PKCE; like the phones' release builds, a release has none yet.
    const dropboxPublicOrigin = ""; // the web app's https origin, once the owner names the host
    const dropboxOrigins = [dropboxPublicOrigin];
    dropboxOrigins.push("http://localhost:8771", "http://127.0.0.1:8771", "http://localhost:8772"); // not in a release
    let dropboxKey = "";
    dropboxKey = "YOUR_DROPBOX_APP_KEY"; // not in a release
    const dropboxOn = dropboxKey !== "" && dropboxOrigins.includes(location.origin);
    globalThis.parrotDropbox = dropboxOn
        ? { key: dropboxKey, redirect: location.origin + "/dropbox-callback.html" }
        : { key: "", redirect: "" };
})();
