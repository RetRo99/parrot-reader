// wasmJsBrowserTest of this module (copied from feature/books/data): the shared code pulls in Compose's skiko, whose './skiko.mjs' is not shipped
// with a test bundle and whose functions the .wasm imports by name. A browser unit test never draws, so write a
// stub module with a no-op for every name the test .wasm imports from it. __dirname is <repo>/build/wasm/packages/<module>-test.
;(function () {
    const fs = require("fs");
    const path = require("path");
    const webpack = require("webpack");
    const kotlinDir = path.resolve(__dirname, "kotlin");
    const wasmFile = fs.readdirSync(kotlinDir).find((name) => name.endsWith(".wasm"));
    if (!wasmFile) return;
    const names = WebAssembly.Module.imports(new WebAssembly.Module(fs.readFileSync(path.resolve(kotlinDir, wasmFile))))
        .filter((entry) => entry.module === "./skiko.mjs")
        .map((entry) => entry.name);
    const stub = path.resolve(__dirname, "skiko-stub.mjs");
    fs.writeFileSync(stub, names.map((name) => `export const ${name} = () => {};`).join("\n") + "\nexport const skikoApi = {};\nexport const GL = {};\n");
    config.plugins.push(new webpack.NormalModuleReplacementPlugin(/^\.\/skiko\.mjs$/, stub));
})();
