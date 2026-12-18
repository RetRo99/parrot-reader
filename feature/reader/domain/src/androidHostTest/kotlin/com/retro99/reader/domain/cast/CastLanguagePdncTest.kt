package com.retro99.reader.domain.cast

import org.junit.Assume.assumeNotNull
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Every chapter of every PDNC novel is English: [CastLanguage.isEnglish] should say so. Skipped where the corpus is not checked out. */
class CastLanguagePdncTest {
    @Test fun `no english chapter of the corpus novels is read as not english`() {
        val dir = PdncEval.dataDir()
        assumeNotNull(dir)
        val novels = dir!!.listFiles { f -> File(f, "novel_text.txt").isFile }.orEmpty().sortedBy { it.name }
        assumeNotNull(novels.takeIf { it.isNotEmpty() })
        var total = 0
        var wrongDeclared = 0
        var wrongUndeclared = 0
        var wrongUndeclaredWithBook = 0
        val bad = ArrayList<String>()
        for (n in novels) {
            val text = PdncEval.unwrap(PdncEval.load(dir, n.name).text)
            val book = CastLanguage.reads(CastText.paragraphs(text))
            for (r in PdncEval.chapters(text)) {
                val chapter = CastText.paragraphs(text.substring(r.first, r.last + 1))
                total++
                if (!CastLanguage.isEnglish("en", chapter)) { wrongDeclared++; bad += "${n.name}@${r.first}" }
                if (!CastLanguage.isEnglish(null, chapter)) wrongUndeclared++
                if (!CastLanguage.isEnglish(null, chapter, book)) wrongUndeclaredWithBook++
            }
        }
        println("CAST-LANGUAGE-PDNC novels=${novels.size} chapters=$total notEnglish(en)=$wrongDeclared notEnglish(none)=$wrongUndeclared notEnglish(none+book)=$wrongUndeclaredWithBook bad=${bad.take(10)}")
        assertTrue(wrongDeclared == 0 && wrongUndeclaredWithBook <= total / 1000, "false negatives: $wrongDeclared / $wrongUndeclaredWithBook of $total")
    }
}
