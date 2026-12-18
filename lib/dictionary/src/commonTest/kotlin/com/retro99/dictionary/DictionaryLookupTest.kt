package com.retro99.dictionary

import kotlin.test.*

class DictionaryLookupTest {
    private fun entry(word: String) = DictionaryEntry(word, groups = listOf(DictionaryGroup("noun", listOf(DictionarySense("a meaning")))))

    @Test fun selectionRulesKeepNamesContractionsAndHyphens() {
        assertEquals("can't", dictionaryWord(" “can’t!” "))
        assertEquals("empty", dictionaryWord("\u00adempty\u00ad"))
        assertEquals("well-known", dictionaryWord("(well-known)"))
        assertEquals("well-known", dictionaryWord("well‑known"))
        assertEquals("cafe\u0301", dictionaryWord("“cafe\u0301”"))
        assertEquals("B2B", dictionaryWord("B2B"))
        assertEquals("Jane Austen", dictionaryWord("“Jane\n Austen”"))
        assertEquals("St. Louis", dictionaryWord("St. Louis"))
        listOf("1984", "a/b", "a_b").forEach { assertNull(dictionaryWord(it)) }
    }

    @Test fun exactEntriesWinOverInflectionAliases() {
        val entries = mapOf("running" to entry("running"), "run" to entry("run"))
        assertEquals("running", lookupDictionary("RUNNING", entries::get) { listOf("run") }?.headword)
    }

    @Test fun terminalPeriodsInWordNetNamesSurviveReaderSelection() {
        val names = listOf("D.C.", "Arthur Schlesinger Jr.", "Jane Austen").associateBy { it.lowercase() }
        fun lookup(selection: String, language: String) = lookupSelection(dictionaryWord(selection)!!, language,
            word = { if (it.lowercase() == "reader") entry("reader") else null },
            name = { names[it]?.let(::entry) }, places = { _, _ -> null }, people = { _, _ -> null })
        assertEquals("D.C.", lookup("“D.C.”", "en")?.headword)
        assertEquals("Arthur Schlesinger Jr.", lookup("Arthur Schlesinger Jr.", "de")?.headword)
        assertEquals("Jane Austen", lookup("Jane Austen.", "en")?.headword)
        assertEquals("reader", lookup("reader.", "en")?.headword)
        assertNull(lookup("a reader.", "en"))
    }

    @Test fun slovenePrepositionsOnlyFallBackAfterTheFullNameMisses() {
        val town = entry("Na Bon")
        val person = entry("Marta Bon")
        fun lookup(text: String, language: String) = lookupSelection(text, language, word = { null }, name = { null },
            places = { key, _ -> if (key == "na bon") town else null },
            people = { key, _ -> if (key.lowercase() == "bon") person else null })
        assertEquals(town, lookup("Na Bon", "sl"))
        assertEquals(town, lookup("Na Bon", "en"))
        assertEquals(person, lookup("v Bon", "sl"))
        assertNull(lookup("V bon", "sl"))
        assertNull(lookup("na bon", "sl"))
    }

    @Test fun irregularFormsAndRulesResolveToDictionaryHeadwords() {
        val entries = listOf("mouse", "go", "run", "bake", "try", "can", "will", "reader").associateWith(::entry)
        val forms = mapOf("mice" to listOf("mouse"), "went" to listOf("go"))
        val expected = mapOf("mice" to "mouse", "went" to "go", "running" to "run", "baking" to "bake",
            "tried" to "try", "can't" to "can", "won't" to "will", "reader's" to "reader", "readers" to "reader")
        expected.forEach { (word, headword) -> assertEquals(headword, lookupDictionary(word, entries::get) { forms[it].orEmpty() }?.headword) }
    }

    @Test fun formsOfBeReturnTheVerbAndKeepTheExactSymbolEntry() {
        val beryllium = DictionaryGroup("noun", listOf(DictionarySense("The chemical element beryllium.")))
        val verb = DictionaryGroup("verb", listOf(DictionarySense("To exist.")))
        val entry = DictionaryEntry("Be", groups = listOf(beryllium, verb))
        val entries = mapOf("be" to entry)
        val forms = mapOf("was" to listOf("be"), "were" to listOf("be"))

        for (word in forms.keys) {
            assertEquals(DictionaryEntry("be", groups = listOf(verb)), lookupDictionary(word, entries::get) { forms[it].orEmpty() })
        }
        assertEquals(entry, lookupDictionary("Be", entries::get) { forms[it].orEmpty() })
    }

    @Test fun hyphenatedWholeWordWinsBeforeParts() {
        val entries = listOf("well-known", "well").associateWith(::entry)
        assertEquals("well-known", lookupDictionary("well-known", entries::get) { emptyList() }?.headword)
        assertEquals("well", lookupDictionary("well-missing", entries::get) { emptyList() }?.headword)
        assertNull(lookupDictionary("Tomas", entries::get) { emptyList() })
    }

    @Test fun nameRankingKeepsOrdinaryMeaningsAndMatchesForeignBooks() {
        val verb = entry("bleed")
        val town = entry("Bled").copy(groups = listOf(DictionaryGroup("place", listOf(DictionarySense("Town in Slovenia.")))))
        val city = town.copy(headword = "Ljubljana")
        val author = entry("Jane Austen")
        fun lookup(text: String, language: String?) = lookupSelection(text, language,
            word = { if (it.lowercase() == "bled") verb else null },
            name = { if (it == "jane austen") author else null },
            places = { key, _ -> mapOf("bled" to town, "ljubljana" to city)[key] },
            people = { _, _ -> null })
        assertEquals(listOf("place", "noun"), lookup("Bled", "en")?.groups?.map { it.partOfSpeech })
        assertEquals(listOf("noun", "place"), lookup("bled", "en-US")?.groups?.map { it.partOfSpeech })
        assertEquals(town, lookup("Bled", "fr"))
        assertNull(lookup("bled", "fr"))
        assertEquals(town, lookup("na Bledu", "sl"))
        assertEquals(city, lookup("v Ljubljani", "sl-SI"))
        assertEquals(author, lookup("Jane Austen", null))
        assertEquals(author, lookup("Jane Austen's", "en"))
        assertEquals(town, lookup("Bled's", "en"))
        assertEquals(author, lookup("Jane Austen", "de"))
        assertNull(lookup("some text", "en"))
        assertNull(lookup("Bledu", "en"))
    }

    @Test fun peopleUseTheBookLanguageAndDistinguishSharedNames() {
        val poet = PersonMatches("France Prešeren", "Slovene poet", "slovenski pesnik")
        val painter = PersonMatches("Jože Prešeren", null, "slovenski slikar")
        fun lookup(text: String, language: String) = lookupSelection(text, language,
            word = { null }, name = { null }, places = { _, _ -> null },
            people = { selected, sl ->
                val rows = when (selected.lowercase()) {
                    "prešeren" -> listOf(poet, painter)
                    "france prešeren" -> listOf(poet)
                    else -> emptyList()
                }
                wikidataEntry(selected, sl, rows)
            })
        val shared = lookup("Prešeren", "sl-SI")!!
        assertEquals("Prešeren", shared.headword)
        assertEquals(listOf("France Prešeren — slovenski pesnik", "Jože Prešeren — slovenski slikar"),
            shared.groups.single().senses.map { it.gloss })
        assertEquals("sl", shared.firstSense.language)
        assertEquals("Slovene poet", lookup("France Prešeren's", "en")?.firstSense?.gloss)
        assertEquals("en", wikidataEntry("France Prešeren", true, listOf(poet.copy(slovene = null)))?.firstSense?.language)
        assertEquals("sl", wikidataEntry("Jože Prešeren", false, listOf(painter))?.firstSense?.language)
        assertNull(lookup("Unknown Person", "sl"))
    }

    @Test fun oldPacksCannotShadowTheBundledNameIndexes() {
        assertTrue(dictionaryRevision("oewn-2025-2") < dictionaryRevision(ENGLISH_PACK.version))
        assertTrue(dictionaryRevision("oewn-2025-10") > dictionaryRevision("oewn-2025-2"))
        assertTrue(dictionaryRevision("oewn-2026-1") > dictionaryRevision("oewn-2025-10"))
        assertEquals(-1L, dictionaryRevision("unknown"))
    }
}
