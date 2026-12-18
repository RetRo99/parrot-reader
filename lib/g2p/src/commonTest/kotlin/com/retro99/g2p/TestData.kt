package com.retro99.g2p

import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import okio.Path.Companion.toPath

/** The data tools/g2p/fetch_data.py puts in the shared cache (the build runs it before tests). */
internal object TestData {
    val dir = G2P_DATA_DIR.toPath()
    fun text(name: String): String = systemFileSystem.read(dir / name) { readUtf8() }
    fun fixture(name: String): String = systemFileSystem.read(G2P_FIXTURES_DIR.toPath() / name) { readUtf8() }

    val us: KokoroG2p by lazy { KokoroG2p.load(dir) }
    val usNoModel: KokoroG2p by lazy {
        KokoroG2p(text("lexicon-us-en.txt"), text("misaki-us-extra.tsv"), text("cmudict.dict"), null, british = false)
    }
    val tokens: KokoroTokens by lazy { KokoroTokens(text("tokens.txt")) }
}
