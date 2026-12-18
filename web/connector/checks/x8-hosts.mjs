// X8: closes the browser so its net log is complete, then counts every request by address:
// 0 to *.supabase.co, and the list of hosts contacted.
import { readFileSync } from "node:fs";

export default async ({ cdp, log, state, sleep }) => {
    await cdp.send("Browser.close").catch(() => {});
    await sleep(3000);
    const text = readFileSync(state.netlog, "utf8");
    const start = Number(/"URL_REQUEST_START_JOB":(\d+)/.exec(text)[1]);
    const counts = {};
    for (const line of text.split("\n")) {
        if (!line.includes(`"type":${start}`)) continue;
        let e; try { e = JSON.parse(line.replace(/,\s*$/, "")); } catch (_) { continue; }
        if (e.type !== start || !e.params?.url) continue;
        const u = new URL(e.params.url);
        const where = /^(data|blob|chrome|chrome-extension):$/.test(u.protocol) ? u.protocol : u.protocol + "//" + u.host;
        counts[where] = (counts[where] || 0) + 1;
    }
    const supabase = Object.entries(counts).filter(([h]) => /supabase\.co(:\d+)?$/.test(h)).reduce((n, [, c]) => n + c, 0);
    // The resolver rule names supabase.co on the command line; any request would still be listed above.
    log("hosts contacted (requests started, by address):", counts);
    return { pass: supabase === 0, summary: `*.supabase.co requests: ${supabase}; hosts: ` + Object.entries(counts).sort((a, b) => b[1] - a[1]).map(([h, c]) => `${h} ${c}`).join(", ") };
};
