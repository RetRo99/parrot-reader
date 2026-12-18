import { inflateRaw, inflateRawPrefix } from "./book-import.mjs";
import { installParrotVoices } from "./voice-pack.mjs";

// The converter never opens the shelf, settings database or account.
export function installAudiobookRuntime() {
    globalThis.parrotBooks = { inflateRaw, inflateRawPrefix };
    installParrotVoices(true);
}
