import { Mp3Encoder } from "./lamejs-1.2.7/dist/lamejs.js";
import { createMp3Parts } from "./ebook-audiobook-parts.mjs";

// Both models emit mono PCM16. A chapter uses one model's sample rate throughout.
let encoder;
let sampleRate;
const encoded = createMp3Parts();

self.onmessage = ({ data }) => {
    try {
        if (data === "finish") {
            if (!encoder) throw new Error("No audio to encode");
            encoded.add(encoder.flush());
            self.postMessage(encoded.finish());
            return;
        }
        const header = new DataView(data);
        if (data.byteLength <= 44 || data.byteLength % 2 || header.getUint32(0) !== 0x52494646 ||
            header.getUint16(20, true) !== 1 || header.getUint16(22, true) !== 1 ||
            header.getUint16(34, true) !== 16 || header.getUint32(36) !== 0x64617461 ||
            header.getUint32(40, true) !== data.byteLength - 44) {
            throw new Error("Unexpected voice audio format");
        }
        const rate = header.getUint32(24, true);
        if ((rate !== 24_000 && rate !== 44_100) || (encoder && rate !== sampleRate)) {
            throw new Error("Unexpected voice sample rate");
        }
        sampleRate = rate;
        encoder ??= new Mp3Encoder(1, rate, 64);
        const pcm = new Int16Array(data, 44);
        for (let at = 0; at < pcm.length; at += 1152) encoded.add(encoder.encodeBuffer(pcm.subarray(at, at + 1152)));
        self.postMessage(null);
    } catch (error) {
        self.postMessage({ error: error.message });
    }
};
