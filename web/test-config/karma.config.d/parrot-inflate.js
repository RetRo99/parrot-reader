// The web ZIP reader inflates through globalThis.parrotBooks.inflateRaw, which the web app's book-import.mjs defines. A bare
// test page has none, so every DEFLATE entry failed (QA-BUG-0133). This is the part of it that tests need: inflate (the same fflate lines) and a no-op finishStaged.
;(function () {
    const fs = require("fs");
    const path = require("path");
    const glue = path.resolve(__dirname, "parrot-inflate-glue.mjs");
    fs.writeFileSync(glue, `import { Inflate, inflateSync } from "fflate";
import { inflatePrefixWith } from "../../../../web/app/src/wasmJsMain/resources/inflate-prefix.mjs";
globalThis.parrotBooks = Object.assign(globalThis.parrotBooks || {}, {
    // A test download writes nothing to the browser's cache, so there is nothing to finish.
    async finishStaged() {},
    inflateRaw(data, size) {
        const out = inflateSync(data, { out: new Uint8Array(size) });
        return new Int8Array(out.buffer, out.byteOffset, out.length);
    },
    inflateRawPrefix(data, limit) {
        return inflatePrefixWith(Inflate, data, limit);
    },
});
`);
    config.files.splice(1, 0, glue);
    config.preprocessors[glue] = ["webpack"];
})();

// Mocha's 2 s default is too short for "more entries than the limit is rejected", which builds and checks a ZIP of MAX_ENTRIES entries in wasm.
config.client = config.client || {};
config.client.mocha = Object.assign({}, config.client.mocha, { timeout: 30000 });

// Test classes that read or write files on a disk (feature/books/data TestFiles: "No disk on web"; lib/g2p reads
// ~/.cache/parrot-g2p and its fixtures through okio): they are Android and iPhone tests and run there.
// feature/reader/ui's tts classes use okio's FileSystem.SYSTEM, which a browser lacks (okio.IOException).
const needsDisk = ["TtsPreparedChapterArchiveTest", "PreparedChapterDropboxDownloadQueueTest", "PreparedChapterDownloadQueueTest", "TtsModelStoreTest", "TtsPreparedAudioEncoderTest", "TtsPreparedAacPumpTest", "TtsAudioCacheStoreTest", "DropboxArchiveIdentityTest", "TtsPreparedStoreTest", "TtsAutomaticPreparationStatusTest", "PreparedChapterBackupQueueTest", "PreparedChapterDropboxQueueTest", "CatalogueStagingFilesTest", "MobiImportTest", "StagedBookImporterTest", "KokoroPunctuationTest", "TokenIdsTest", "GoldenTest", "OovTest", "G2pEnModelTest"];
// Tests that name a time zone (kotlinx-datetime IllegalTimeZoneException): the browser build has no tz database and
// kotlinx-datetime-zoneinfo 0.8.0 has no wasm variant. They run on Android and iPhone.
const needsTzdb = ["CalendarDateLabelTest", "ReadingGoalsCalculatorTest", "StatisticsCalculationRegressionTest", "StatisticsSessionCalendarTest"];
config.client.mocha.grep = `/^(?!.*(${needsDisk.concat(needsTzdb).join("|")}))/`;
