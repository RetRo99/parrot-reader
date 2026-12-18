// Self-check of common.js leavesPage (QA-BUG-0353): node web/connector/checks/leaves-page-check.mjs
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const source = readFileSync(new URL("../common.js", import.meta.url), "utf8") + ";globalThis.leavesPage = leavesPage;";
const c = vm.createContext({ URL, chrome: { runtime: { getManifest: () => ({}) }, storage: { local: {} } } });
vm.runInContext(source, c);
// The main page loads another address: Chromium and Firefox report the new url with the status.
assert.equal(c.leavesPage({ status: "loading", url: "https://parrotapp.dev/other" }), true);
// A subframe (an ad, an embed) starts loading: the tab reports a status with no url; the page stays.
assert.equal(c.leavesPage({ status: "loading" }), false, "subframe load must not cancel the page's approval");
assert.equal(c.leavesPage({ status: "complete" }), false);
assert.equal(c.leavesPage({ title: "x" }), false);
console.log("leaves-page-check: ok");
