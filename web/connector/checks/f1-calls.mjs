// F1: the protocol through the Firefox relay, from the plain test page on 8783 to stock
// Storyteller on 8786 (approved in the checks build): hello, then the six calls Parrot makes.
import { calls, wrongCalls } from "./calls.mjs";
export default async ({ open, within, ev, log, pw, book, ST }) => {
    const page = await open();
    const hello = await within(page, `connector.hello()`);
    log("hello", hello);
    const approved = await within(page, `connector.approved("http://localhost:${ST}")`);
    log("approved", approved);
    const out = await ev(page, `(${calls})("http://localhost:${ST}", ${JSON.stringify(pw)}, ${JSON.stringify(book)})`);
    log("calls", out);
    const wrong = wrongCalls(out);
    const ok = hello?.protocol === 1 && approved?.approved === true && wrong.length === 0;
    return { pass: ok, summary: `hello ${JSON.stringify(hello)}; approved ${approved?.approved}; ` + Object.entries(out).map(([k, v]) => `${k}: ${v}`).join("; ") };
};
