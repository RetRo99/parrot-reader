// X1: every call Parrot makes to stock Storyteller, through the extension, all readable.
import { calls, wrongCalls } from "./calls.mjs";

export default async ({ openTest, log, pw, book }) => {
    const page = await openTest();
    const out = await page.eval(`(${calls})("http://localhost:8796", ${JSON.stringify(pw)}, ${JSON.stringify(book)})`);
    await page.close();
    log("http://localhost:8788 -> http://localhost:8796", out);
    const wrong = wrongCalls(out);
    return { pass: wrong.length === 0, summary: wrong.length ? "wrong: " + wrong.map((k) => `${k}=${out[k]}`).join("; ") : Object.entries(out).map(([k, v]) => `${k} ${v}`).join(" | ") };
};
