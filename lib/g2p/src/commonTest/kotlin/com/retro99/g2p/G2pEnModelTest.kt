package com.retro99.g2p

import com.retro99.base.file.systemFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals

class G2pEnModelTest {
    /** The Kotlin port gives the same phones as g2p_en's own numpy maths (tools/g2p/record_golden.py). */
    @Test
    fun matchesTheReferenceImplementation() {
        val model = G2pEnModel(systemFileSystem.read(TestData.dir / "g2p_en.bin") { readByteArray() })
        val rows = TestData.fixture("g2p-en-golden.tsv").lines().filter { it.isNotBlank() }.map { it.split('\t') }
        val wrong = rows.filter { (word, phones) -> model.predict(word).joinToString(" ") != phones }
            .map { (word, phones) -> "$word: expected $phones, got ${model.predict(word).joinToString(" ")}" }
        assertEquals(emptyList(), wrong)
        assertEquals(41, rows.size)
    }
}
