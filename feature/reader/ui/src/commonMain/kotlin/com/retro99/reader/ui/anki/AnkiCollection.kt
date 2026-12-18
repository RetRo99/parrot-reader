package com.retro99.reader.ui.anki

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okio.ByteString.Companion.encodeUtf8

/**
 * The rows of an Anki collection (`collection.anki2`) for one package, in the oldest schema every
 * Anki since 2.0 imports (schema 11, "legacy"): current Anki and AnkiDroid upgrade it as they
 * import. The SQLite file itself is written by the platform ([AnkiCollectionWriter]).
 */
internal class AnkiCollection(
    val createdSeconds: Long,
    val modifiedMs: Long,
    val conf: String,
    val models: String,
    val decks: String,
    val dconf: String,
    val notes: List<Note>,
    val cards: List<Card>,
) {
    class Note(
        val id: Long,
        val guid: String,
        val modelId: Long,
        val modifiedSeconds: Long,
        val tags: String,
        /** The fields joined by U+001F. */
        val fields: String,
        /** The sort field: the first field as plain text. */
        val sortField: String,
        val checksum: Long,
    )

    class Card(val id: Long, val noteId: Long, val deckId: Long, val modifiedSeconds: Long, val due: Int)

    companion object {
        /** The note type's id never changes, so a later export lands in the same note type. */
        const val MODEL_ID = 1_731_542_400_001L
        const val DEFAULT_DECK_ID = 1L
        const val FIELD_SEPARATOR = '\u001f'
        const val MODEL_NAME = "Parrot word"

        /** Front, Back, Sentence, Book, SentenceAudio: the order of a note's fields. */
        val FIELD_NAMES = listOf("Front", "Back", "Sentence", "Book", "SentenceAudio")

        private const val TEMPLATE_MODIFIED_SECONDS = 1_731_542_400L

        /**
         * Builds the rows. Notes and cards get ids from [nowMs] upward (unique, ascending); the
         * guid is the note's identity across exports, so importing a newer export updates the
         * card it made before instead of adding a second one.
         */
        fun build(notes: List<AnkiNote>, nowMs: Long): AnkiCollection {
            val modifiedSeconds = nowMs / 1000
            val deckIds = notes.map { note -> note.deckKey }.distinct().associateWith { key -> deckId(key) }
            val deckNames = notes.associate { note -> note.deckKey to note.deck }
            val rows = notes.mapIndexed { index, note ->
                Note(
                    id = nowMs + index,
                    guid = guid(note.guidSeed),
                    modelId = MODEL_ID,
                    modifiedSeconds = modifiedSeconds,
                    tags = " parrot ",
                    fields = listOf(note.front, note.back, note.sentence, note.book, note.audioField())
                        .joinToString(FIELD_SEPARATOR.toString()),
                    sortField = note.sortText,
                    checksum = checksum(note.sortText),
                )
            }
            val cards = notes.mapIndexed { index, note ->
                Card(nowMs + index, nowMs + index, deckIds.getValue(note.deckKey), modifiedSeconds, due = index + 1)
            }
            return AnkiCollection(
                createdSeconds = modifiedSeconds - modifiedSeconds % 86_400,
                modifiedMs = nowMs,
                conf = conf().toString(),
                models = models().toString(),
                decks = decks(deckIds, deckNames, modifiedSeconds).toString(),
                dconf = dconf().toString(),
                notes = rows,
                cards = cards,
            )
        }

        /** The deck's id from the book's key, so the same book is the same deck in every export and a book of the same title is another. */
        fun deckId(deckKey: String): Long = 1_000_000_000_000L + (deckKey.encodeUtf8().sha256().hex().take(11).toLong(16) % 1_000_000_000_000L)

        /** The sub-deck's name: the title with no `::` (which would nest decks), and a name when the book has no title. */
        fun deckName(title: String): String = "Parrot::" + title.trim().replace("::", ":").ifEmpty { "Untitled" }

        /** Anki's note guid: the first eight bytes of a SHA-256 as base 91, with Anki's alphabet. */
        fun guid(seed: String): String {
            var value = seed.encodeUtf8().sha256().toByteArray().take(8).fold(0uL) { acc, byte -> (acc shl 8) or byte.toUByte().toULong() }
            if (value == 0uL) return BASE91[0].toString()
            return buildString {
                while (value > 0uL) {
                    insert(0, BASE91[(value % 91uL).toInt()])
                    value /= 91uL
                }
            }
        }

        /** Anki's field checksum: the first four bytes of the SHA-1 of the first field's text. */
        fun checksum(sortText: String): Long =
            sortText.encodeUtf8().sha1().hex().take(8).toLong(16)

        private const val BASE91 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#$%&()*+,-./:;<=>?@[]^_`{|}~"

        private fun conf() = buildJsonObject {
            put("nextPos", 1)
            put("estTimes", true)
            putJsonArray("activeDecks") { add(JsonPrimitive(DEFAULT_DECK_ID)) }
            put("sortType", "noteFld")
            put("timeLim", 0)
            put("sortBackwards", false)
            put("addToCur", true)
            put("curDeck", DEFAULT_DECK_ID)
            put("newBury", true)
            put("newSpread", 0)
            put("dueCounts", true)
            put("curModel", MODEL_ID.toString())
            put("collapseTime", 1200)
        }

        private fun models() = buildJsonObject {
            putJsonObject(MODEL_ID.toString()) {
                put("id", MODEL_ID)
                put("name", MODEL_NAME)
                put("type", 0)
                // Fixed: changing it would tell Anki the note type is newer and overwrite the person's edits.
                put("mod", TEMPLATE_MODIFIED_SECONDS)
                put("usn", -1)
                put("sortf", 0)
                put("did", DEFAULT_DECK_ID)
                putJsonArray("vers") {}
                putJsonArray("tags") {}
                put("latexPre", LATEX_PRE)
                put("latexPost", "\\end{document}")
                put("css", CARD_CSS)
                putJsonArray("req") {
                    add(buildJsonArray { add(JsonPrimitive(0)); add(JsonPrimitive("all")); add(buildJsonArray { add(JsonPrimitive(0)) }) })
                }
                putJsonArray("flds") {
                    FIELD_NAMES.forEachIndexed { ord, name ->
                        add(buildJsonObject {
                            put("name", name)
                            put("ord", ord)
                            put("sticky", false)
                            put("rtl", false)
                            put("font", "Arial")
                            put("size", 20)
                            putJsonArray("media") {}
                        })
                    }
                }
                putJsonArray("tmpls") {
                    add(buildJsonObject {
                        put("name", "Word and sentence")
                        put("ord", 0)
                        put("qfmt", QUESTION)
                        put("afmt", ANSWER)
                        put("bqfmt", "")
                        put("bafmt", "")
                        put("did", JsonNull)
                    })
                }
            }
        }

        private fun decks(deckIds: Map<String, Long>, deckNames: Map<String, String>, modifiedSeconds: Long): JsonElement = buildJsonObject {
            putJsonObject(DEFAULT_DECK_ID.toString()) { deck(DEFAULT_DECK_ID, "Default", modifiedSeconds) }
            deckIds.forEach { (key, id) -> putJsonObject(id.toString()) { deck(id, deckName(deckNames.getValue(key)), modifiedSeconds) } }
        }

        private fun kotlinx.serialization.json.JsonObjectBuilder.deck(id: Long, name: String, modifiedSeconds: Long) {
            put("id", id)
            put("name", name)
            put("mod", modifiedSeconds)
            put("usn", -1)
            put("desc", "")
            put("dyn", 0)
            put("conf", 1)
            put("collapsed", false)
            put("browserCollapsed", false)
            put("extendNew", 10)
            put("extendRev", 50)
            for (counter in listOf("newToday", "revToday", "lrnToday", "timeToday")) {
                putJsonArray(counter) { add(JsonPrimitive(0)); add(JsonPrimitive(0)) }
            }
        }

        private fun dconf() = buildJsonObject {
            putJsonObject("1") {
                put("id", 1)
                put("name", "Default")
                put("mod", 0)
                put("usn", 0)
                put("maxTaken", 60)
                put("timer", 0)
                put("autoplay", true)
                put("replayq", true)
                putJsonObject("new") {
                    putJsonArray("delays") { add(JsonPrimitive(1)); add(JsonPrimitive(10)) }
                    putJsonArray("ints") { add(JsonPrimitive(1)); add(JsonPrimitive(4)); add(JsonPrimitive(7)) }
                    put("initialFactor", 2500)
                    put("order", 1)
                    put("perDay", 20)
                    put("bury", true)
                    put("separate", true)
                }
                putJsonObject("rev") {
                    put("perDay", 200)
                    put("ease4", 1.3)
                    put("fuzz", 0.05)
                    put("ivlFct", 1)
                    put("maxIvl", 36500)
                    put("minSpace", 1)
                    put("bury", true)
                }
                putJsonObject("lapse") {
                    putJsonArray("delays") { add(JsonPrimitive(10)) }
                    put("leechAction", 1)
                    put("leechFails", 8)
                    put("minInt", 1)
                    put("mult", 0)
                }
            }
        }

        private const val QUESTION = "<div class=\"word\">{{Front}}</div>"
        private const val ANSWER = "{{FrontSide}}<hr id=\"answer\"><div class=\"back\">{{Back}}</div>" +
            "{{#Sentence}}<div class=\"sentence\">{{Sentence}}</div>{{/Sentence}}{{SentenceAudio}}" +
            "{{#Book}}<div class=\"book\">{{Book}}</div>{{/Book}}"

        private const val CARD_CSS = ".card{font-family:-apple-system,\"Segoe UI\",Roboto,sans-serif;font-size:22px;text-align:center;" +
            "color:#2b2118;background-color:#fbf6ee}.nightMode .card{color:#f3ebe0;background-color:#1d1916}" +
            ".word{font-size:34px;font-weight:700}.back{margin:14px 0}.sentence{font-style:italic;margin:14px 0}" +
            ".book{font-size:14px;opacity:.6;margin-top:18px}"

        private const val LATEX_PRE = "\\documentclass[12pt]{article}\n\\special{papersize=3in,5in}\n\\usepackage[utf8]{inputenc}\n" +
            "\\usepackage{amssymb,amsmath}\n\\pagestyle{empty}\n\\setlength{\\parindent}{0in}\n\\begin{document}\n"
    }
}

/** One card's content for [AnkiCollection.build]. Fields are HTML already (see `SavedItemsExport.ankiField`). */
internal class AnkiNote(
    /** What makes this note the same note in a later export. */
    val guidSeed: String,
    /** What makes the book this book in every export: its deck's id comes from it. */
    val deckKey: String,
    /** The book's title: each book is a sub-deck of "Parrot". */
    val deck: String,
    val front: String,
    val back: String,
    val sentence: String,
    val book: String,
    /** The sentence's media file name in the package, or null when it has no audio. */
    val audio: String?,
    /** The front as plain text: Anki's sort field and checksum. */
    val sortText: String,
) {
    /** `[sound:name]`, or an empty field: Anki treats a field with no text as absent in `{{#Field}}`. */
    fun audioField(): String = audio?.let { name -> "[sound:$name]" }.orEmpty()
}
