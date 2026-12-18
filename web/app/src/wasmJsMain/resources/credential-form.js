// Real HTML sign-in inputs for browser password managers (docs/web-password-manager-plan.md).
// Compose draws its text fields on a canvas, so a password manager finds no input to fill or save.
// base-ui CredentialForm.wasmJs.kt puts one <form> with a username and a password input under the
// part of the screen holding the two fields; each input sits where the Compose field's text would
// be, and the canvas is cleared there so it shows through. Compose still draws the field's border,
// focus and error outline around it, so it looks like every other Ember field.
// Presses: the canvas takes every press. While Compose sees the pointer over an input's place
// (nothing of Compose's is on top there), the canvas lets presses through (hover), until the
// pointer leaves the input, or the input is disabled, unplaced or removed (a disabled input may send
// no pointerleave).
(() => {
    // Compose's resource paths are relative to the app's folder (this script's); Res.getUri puts the
    // page's route in front ("/settings/servers./composeResources/..."), so only its own part is kept.
    const base = document.currentScript?.src || location.href;
    let styled = false;
    function style(fontUrl) {
        if (styled) return;
        styled = true;
        try { document.fonts.add(new FontFace("ParrotFigtree", `url(${new URL(fontUrl.slice(Math.max(0, fontUrl.indexOf("composeResources/"))), base)})`)); } catch (_) {}
        const css = document.createElement("style");
        css.textContent = `
form.parrot-credentials { position: absolute; inset: 0; margin: 0; padding: 0; pointer-events: none; }
form.parrot-credentials input { position: absolute; box-sizing: border-box; margin: 0; padding: 0; border: 0;
  outline: none; background: transparent; font-family: ParrotFigtree, system-ui, sans-serif; pointer-events: auto;
  display: none; }
form.parrot-credentials input.placed { display: block; }
form.parrot-credentials input.hidden-username { display: block; left: 0; top: 0; width: 1px; height: 1px; opacity: 0; pointer-events: none; }
form.parrot-credentials input:disabled { pointer-events: none; }
form.parrot-credentials input::placeholder { color: var(--placeholder); font-size: var(--placeholder-size, 1em); opacity: 1; }
form.parrot-credentials input::-ms-reveal { display: none; }`;
        document.head.append(css);
    }

    // The canvas and the container Compose keeps around it, as reader-glue.mjs finds them.
    // shortcut: relies on how Compose 1.13 nests the HTML layer (element > box > layer), as
    // reader-glue.mjs underCanvas does; recheck both on a Compose update.
    function canvasFor(form) {
        const layer = form.parentElement && form.parentElement.parentElement;
        if (!layer) return null;
        layer.style.zIndex = "-1";
        if (layer.parentElement) layer.parentElement.style.isolation = "isolate";
        const host = layer.parentElement && layer.parentElement.firstElementChild;
        return (host && host.shadowRoot && host.shadowRoot.querySelector("canvas")) || null;
    }

    function create(fontUrl, onInput, onSubmit, onFocus) {
        style(fontUrl);
        const form = document.createElement("form");
        form.className = "parrot-credentials";
        form.method = "post"; // never a GET: a submit that got through would put the password in the address
        form.noValidate = true;
        form.setAttribute("autocomplete", "on");
        // An input is made when its field first shows (a new-password form has no username input), in
        // that order; until then the app's value and the form's mode wait here for it.
        const inputs = {}, values = {};
        const mode = { newPassword: false, email: false };
        const NAMES = { username: "username", password: "password", repeat: "confirm-password" };
        const applyMode = () => {
            if (inputs.username) inputs.username.type = mode.email ? "email" : "text";
            if (inputs.password) inputs.password.autocomplete = mode.newPassword ? "new-password" : "current-password";
        };
        let canvas = null;
        const passThrough = (on) => {
            canvas = canvas || canvasFor(form);
            if (!canvas) return;
            canvas.style.pointerEvents = on ? "none" : "";
            const around = canvas.getRootNode().host;
            if (around) around.style.pointerEvents = on ? "none" : "";
        };
        const get = (kind) => inputs[kind] || make(kind);
        function make(kind) {
            const input = document.createElement("input");
            input.type = kind === "username" ? "text" : "password";
            input.name = NAMES[kind];
            input.autocomplete = kind === "username" ? "username" : "new-password";
            input.spellcheck = false;
            input.setAttribute("autocapitalize", "none");
            input.setAttribute("autocorrect", "off");
            if (values[kind] !== undefined) input.value = values[kind];
            form.append(input);
            inputs[kind] = input;
            applyMode();
            listen(kind, input);
            return input;
        }
        function listen(kind, input) {
            // A password manager sets the value and fires input and change, sometimes without focus.
            const changed = () => onInput(kind, input.value);
            input.addEventListener("input", changed);
            input.addEventListener("change", changed);
            input.addEventListener("focus", () => onFocus(kind, true));
            input.addEventListener("blur", () => onFocus(kind, false));
            // Straight onto the other input (the canvas saw no move in between): it keeps the presses.
            input.addEventListener("pointerleave", (event) => {
                if (!Object.values(inputs).includes(event.relatedTarget)) passThrough(false);
            });
            // A wheel turned over the input scrolls the screen: give the canvas the presses back.
            input.addEventListener("wheel", () => passThrough(false), { passive: true });
            input.addEventListener("keydown", (event) => {
                if (event.key === "Enter" && !event.isComposing) {
                    event.preventDefault();
                    form.requestSubmit();
                } else if (event.key === "Tab") {
                    return; // Compose moves its focus to the next slot or field, and the page's follows
                } else if (event.key === "Escape") {
                    return; // a sheet or dialog around the form still closes
                }
                // Typing is the input's: Compose does not see it as a key for its own focused node.
                event.stopPropagation();
            });
            for (const type of ["keyup", "keypress"]) input.addEventListener(type, (event) => { if (event.key !== "Escape") event.stopPropagation(); });
        }
        form.addEventListener("submit", (event) => {
            event.preventDefault();
            onSubmit();
        }, { capture: true });
        form.parrot = {
            // Where the input goes, in CSS pixels from the form's corner, and how it looks.
            place(kind, x, y, width, height, look) {
                const input = get(kind);
                Object.assign(input.style, { left: x + "px", top: y + "px", width: width + "px", height: height + "px",
                    fontSize: look.fontSize + "px", color: look.color, caretColor: look.caret, background: look.background,
                    lineHeight: height + "px" });
                input.style.setProperty("--placeholder", look.placeholderColor);
                if (look.placeholderSize) input.style.setProperty("--placeholder-size", look.placeholderSize + "px");
                else input.style.removeProperty("--placeholder-size");
                input.classList.remove("hidden-username");
                input.classList.add("placed");
                canvas = canvas || canvasFor(form); // under the canvas from the start, not at the first hover
            },
            // A form with no visible username (set a new password) still gives the manager one to pair with.
            hiddenUsername() {
                if (inputs.username) return;
                const input = make("username");
                input.classList.add("hidden-username");
                input.tabIndex = -1;
                input.setAttribute("aria-hidden", "true");
            },
            unplace(kind) { inputs[kind]?.classList.remove("placed"); passThrough(false); },
            set(kind, value) { values[kind] = value; if (inputs[kind] && inputs[kind].value !== value) inputs[kind].value = value; },
            // A new password (a manager offers to make one) and an email username; the values stay.
            mode(newPassword, email) { mode.newPassword = newPassword; mode.email = email; applyMode(); },
            attrs(kind, label, placeholder, enabled, invalid, visible) {
                const input = get(kind);
                input.setAttribute("aria-label", label);
                if (placeholder) input.placeholder = placeholder; else input.removeAttribute("placeholder");
                input.disabled = !enabled;
                if (!enabled) passThrough(false);
                if (invalid) input.setAttribute("aria-invalid", "true"); else input.removeAttribute("aria-invalid");
                if (kind !== "username") input.type = visible ? "text" : "password";
            },
            focus(kind) { if (inputs[kind] && document.activeElement !== inputs[kind]) inputs[kind].focus({ preventScroll: true }); },
            // Only over an input that can take the press: not a disabled or unplaced one.
            hover(kind, on) { passThrough(on && !!inputs[kind] && inputs[kind].classList.contains("placed") && !inputs[kind].disabled); },
            // A form not on the page (its fields not showing) fires no submit event: sign in directly.
            submit() { if (form.isConnected) form.requestSubmit(); else onSubmit(); },
            // The form is in a popup (a dialog or sheet): screen-reader.mjs keeps its inputs in Tab's order there.
            popup(on) { if (on) form.dataset.popup = "1"; else delete form.dataset.popup; },
            close() { passThrough(false); },
        };
        return form;
    }

    globalThis.parrotCredentialForm = { create };
})();
