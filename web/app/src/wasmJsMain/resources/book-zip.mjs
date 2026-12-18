// Reads a packed .epub where it lies (a Blob: a picked file, or a download kept in Cache Storage)
// a slice at a time, so a book never has to be in the page's memory whole: the central directory
// first, then one entry at a time (book-import.mjs). And the file's SHA-256 a piece at a time,
// which WebCrypto cannot do. No dependencies: web/tools/book-zip-check.mjs runs it in node.

// The entries of the zip as fflate's unzipSync (0.8.2) reads them, directories left out:
// name -> { method, size (as stored), originalSize, header (offset of its local header) }.
// The same errors for a file that is not a zip (fflate's messages).
export async function zipIndex(blob) {
    const at = (from, to) => blob.slice(from, to).arrayBuffer().then((buffer) => new DataView(buffer));
    const tailStart = Math.max(0, blob.size - 65558);
    const tail = await at(tailStart, blob.size);
    let e = tail.byteLength - 22;
    for (; e < 0 || tail.getUint32(e, true) !== 0x06054b50; --e) {
        if (e <= 0) throw new Error("invalid zip data");
    }
    let count = tail.getUint16(e + 8, true);
    const entries = new Map();
    if (!count) return entries;
    let offset = tail.getUint32(e + 16, true);
    let end = tailStart + e; // the central directory ends before the end record (or its zip64 ones)
    let zip64 = offset === 0xffffffff || count === 0xffff;
    if (zip64) {
        const record = e >= 12 ? Number(tail.getBigUint64(e - 12, true)) : -1;
        const z = record >= 0 && await at(record, record + 56);
        zip64 = !!z && z.byteLength === 56 && z.getUint32(0, true) === 0x06064b50;
        if (zip64) {
            count = z.getUint32(32, true);
            offset = Number(z.getBigUint64(48, true));
            end = record;
        }
    }
    const cd = await at(offset, Math.max(offset, end));
    const u8 = new Uint8Array(cd.buffer);
    let b = 0;
    for (let i = 0; i < count; i++) {
        if (b + 46 > cd.byteLength || cd.getUint32(b, true) !== 0x02014b50) throw new Error("invalid zip data");
        const nameLength = cd.getUint16(b + 28, true);
        const nameBytes = u8.subarray(b + 46, b + 46 + nameLength);
        const name = cd.getUint16(b + 8, true) & 2048 ? new TextDecoder().decode(nameBytes) : String.fromCharCode(...nameBytes);
        const extra = b + 46 + nameLength;
        let size = cd.getUint32(b + 20, true);
        let originalSize = cd.getUint32(b + 24, true);
        let header = cd.getUint32(b + 42, true);
        if (zip64 && size === 0xffffffff) {
            // As fflate: the zip64 extra field holds all three.
            let x = extra;
            while (cd.getUint16(x, true) !== 1) x += 4 + cd.getUint16(x + 2, true);
            originalSize = Number(cd.getBigUint64(x + 4, true));
            size = Number(cd.getBigUint64(x + 12, true));
            header = Number(cd.getBigUint64(x + 20, true));
        }
        const method = cd.getUint16(b + 10, true);
        b = extra + cd.getUint16(b + 30, true) + cd.getUint16(b + 32, true);
        if (name.endsWith("/")) continue;
        if (method !== 0 && method !== 8) throw new Error("unknown compression type " + method);
        entries.delete(name); // a name given twice: the later entry, as fflate keeps it
        entries.set(name, { method, size, originalSize, header });
    }
    return entries;
}

// Where an entry's data starts: after its local header, whose name and extra field may differ
// in length from the central directory's.
export async function entryStart(blob, entry) {
    const local = new DataView(await blob.slice(entry.header, entry.header + 30).arrayBuffer());
    if (local.byteLength < 30) throw new Error("invalid zip data");
    return entry.header + 30 + local.getUint16(26, true) + local.getUint16(28, true);
}

// SHA-256 fed a piece at a time (FIPS 180-4).
const K = new Uint32Array([
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);
export class Sha256 {
    h = new Uint32Array([0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]);
    w = new Uint32Array(64);
    block = new Uint8Array(64);
    filled = 0; // bytes waiting in block
    length = 0; // bytes fed in all

    update(bytes) {
        const data = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength);
        this.length += data.length;
        let i = 0;
        if (this.filled) {
            const take = Math.min(64 - this.filled, data.length);
            this.block.set(data.subarray(0, take), this.filled);
            this.filled += take;
            i = take;
            if (this.filled < 64) return this;
            this.compress(this.block, 0);
            this.filled = 0;
        }
        for (; i + 64 <= data.length; i += 64) this.compress(data, i);
        this.block.set(data.subarray(i), 0);
        this.filled = data.length - i;
        return this;
    }

    // The digest in hex; the hash cannot be fed after this.
    hex() {
        const bits = this.length * 8;
        const pad = new Uint8Array((this.filled < 56 ? 56 : 120) - this.filled + 8);
        pad[0] = 0x80;
        const view = new DataView(pad.buffer);
        view.setUint32(pad.length - 8, Math.floor(bits / 0x100000000));
        view.setUint32(pad.length - 4, bits >>> 0);
        this.update(pad);
        return [...this.h].map((word) => word.toString(16).padStart(8, "0")).join("");
    }

    compress(data, at) {
        const w = this.w, h = this.h;
        for (let t = 0; t < 16; t++, at += 4) w[t] = (data[at] << 24) | (data[at + 1] << 16) | (data[at + 2] << 8) | data[at + 3];
        for (let t = 16; t < 64; t++) {
            const x = w[t - 15], y = w[t - 2];
            const s0 = ((x >>> 7) | (x << 25)) ^ ((x >>> 18) | (x << 14)) ^ (x >>> 3);
            const s1 = ((y >>> 17) | (y << 15)) ^ ((y >>> 19) | (y << 13)) ^ (y >>> 10);
            w[t] = (w[t - 16] + s0 + w[t - 7] + s1) | 0;
        }
        let a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], k = h[7];
        for (let t = 0; t < 64; t++) {
            const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7));
            const t1 = (k + S1 + ((e & f) ^ (~e & g)) + K[t] + w[t]) | 0;
            const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10));
            const t2 = (S0 + ((a & b) ^ (a & c) ^ (b & c))) | 0;
            k = g; g = f; f = e; e = (d + t1) | 0; d = c; c = b; b = a; a = (t1 + t2) | 0;
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += k;
    }
}

// The SHA-256 of a whole blob in hex, read 8 MiB at a time.
export async function blobSha256(blob) {
    const hash = new Sha256();
    for (let at = 0; at < blob.size; at += 1 << 23) hash.update(new Uint8Array(await blob.slice(at, at + (1 << 23)).arrayBuffer()));
    return hash.hex();
}
