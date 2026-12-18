// The start of raw DEFLATE data that may end early (the first bytes of a large ZIP entry), at most `limit` bytes of it, with no
// dependencies: `Inflate` is fflate's streaming class, handed in so web/tools/inflate-prefix-check.mjs can run this in node.
// The data goes in 16 KiB at a time and stops once `limit` is reached, so a bomb costs one piece of it, not its whole output.
// Throws when the data is not DEFLATE data.
export function inflatePrefixWith(Inflate, data, limit) {
    const out = new Uint8Array(limit);
    let at = 0;
    const inflate = new Inflate((chunk) => {
        const n = Math.min(chunk.length, limit - at);
        out.set(chunk.subarray(0, n), at);
        at += n;
    });
    for (let from = 0; from < data.length && at < limit; from += 16384) inflate.push(data.subarray(from, from + 16384), false);
    return new Int8Array(out.buffer, 0, at);
}
