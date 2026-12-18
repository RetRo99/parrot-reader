// Spike aid: keep uncaught errors as short lines in window.__errs. (Was inline in index.html; a
// file, so the page policy needs no 'unsafe-inline': page-policy.js.)
window.__errs = [];
function __rec(err) {
    const text = String((err && err.stack) || err);
    const lines = text.split('\n').map(l => l.trim()).filter(l => /^(Caused by|Uncaught|[A-Za-z.]*(Exception|Error)\b)/.test(l));
    window.__errs.push((lines.length ? lines.map(l => l.slice(0, 260)).join(' | ') : text.slice(0, 400)));
}
const __origError = console.error;
// Compose's skiko runtime reads `wasmExports.memory` once at start-up, which Kotlin/Wasm logs as deprecated
// (QA-BUG-0403); nothing of ours reads it. That one message is dropped until skiko is updated.
const __deprecatedMemory = /^Accessing `memory` via `wasmExports` is deprecated/;
console.error = function (...args) { if (__deprecatedMemory.test(String(args[0]))) return; try { __rec(args.join(' ')); } catch (_) {} __origError.apply(console, args); };
window.addEventListener('error', e => __rec(e.error || e.message));
window.addEventListener('unhandledrejection', e => __rec(e.reason));
