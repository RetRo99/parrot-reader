// Self-check of common.js originOf and patternOf, Chromium and Firefox builds: node web/connector/checks/origin-check.mjs
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const source = readFileSync(new URL("../common.js", import.meta.url), "utf8") + ";globalThis.originOf = originOf; globalThis.patternOf = patternOf;";
for (const manifest of [{ externally_connectable: { matches: [] } }, {}]) {
    const c = vm.createContext({ URL, chrome: { runtime: { getManifest: () => manifest }, storage: { local: {} } } });
    vm.runInContext(source, c);
    assert.equal(c.originOf("http://nas.home:5000/opds?x=1"), "http://nas.home:5000");
    assert.equal(c.originOf("https://parrotapp.dev/"), "https://parrotapp.dev");
    for (const bad of ["ftp://nas.home/", "file:///etc/hosts", "not a url"]) assert.equal(c.originOf(bad), null, bad);
    // A "*" host parses, and its pattern would be a wildcard host permission: every host on that port.
    for (const wild of ["http://*", "http://*:80/", "https://*:8443", "http://*.example.com", "http://nas*.home"]) assert.equal(c.originOf(wild), null, wild);
    for (const origin of ["http://nas.home:5000", "http://192.168.1.10", "https://[::1]:8443"]) assert.doesNotMatch(c.patternOf(c.originOf(origin)), /\*[^/]*\//, origin);
}
console.log("origin-check: ok");
