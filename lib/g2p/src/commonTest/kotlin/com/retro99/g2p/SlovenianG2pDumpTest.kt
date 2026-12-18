package com.retro99.g2p

import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.test.Test

/**
 * Measurement hook, not a check: when `build/sl-artur-dump/jobs.tsv` exists (lines `in TAB out`),
 * phonemizes every line of `in` with our phonemizer into `out` (`text TAB phonemes`). tools/sl-artur/espeak_compare.py
 * and the golden fixture come from it; without the file it does nothing.
 */
class SlovenianG2pDumpTest {
    @Test
    fun dumpWhenAsked() {
        val jobs = G2P_FIXTURES_DIR.toPath().parent!!.parent!!.parent!! / "build/sl-artur-dump/jobs.tsv"
        val fs = systemFileSystem
        if (!fs.exists(jobs)) return
        for (job in fs.read(jobs) { readUtf8() }.lines().filter { it.isNotBlank() }) {
            val (input, output) = job.split('\t')
            val g2p = SlovenianG2p()
            val lines = fs.read(input.toPath()) { readUtf8() }.lines().filter { it.isNotBlank() }
            fs.write(output.toPath()) { writeUtf8(lines.joinToString("\n") { it + "\t" + g2p.phonemize(it) } + "\n") }
        }
    }
}
