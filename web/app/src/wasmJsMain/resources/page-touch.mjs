// Whether an event is the reader's own hand on the page (read-aloud then takes the page move after it for a swipe,
// QA-BUG-0724). A press or wheel turn that a Compose control took (Contents, Play, the slider) is not; keys count
// only when they turn pages and are not typed into a text field.
const PAGE_KEYS = new Set(["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "PageUp", "PageDown", "Home", "End", " "]);

export function isPageTouch(event, composeTookIt = false) {
    if (event.type === "pointerdown" || event.type === "wheel") return !composeTookIt;
    if (event.type !== "keydown" || !PAGE_KEYS.has(event.key)) return false;
    const target = event.target;
    return !(target && (target.isContentEditable || target.tagName === "INPUT" || target.tagName === "TEXTAREA"));
}
