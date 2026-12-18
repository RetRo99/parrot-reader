package com.retro99.reader.ui.anki

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import okio.Path

/** Writes `collection.anki2` with the system's SQLite: Anki's schema 11 tables and indexes, one transaction. */
internal class AndroidAnkiCollectionWriter : AnkiCollectionWriter {

    override fun write(file: Path, collection: AnkiCollection) {
        val target = file.toFile()
        target.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(target, null)
        try {
            // One plain file in the package: a WAL database would keep its rows in a second file.
            db.disableWriteAheadLogging()
            // Android adds a locale table to every database; Anki has no use for it.
            db.execSQL("DROP TABLE IF EXISTS android_metadata")
            SCHEMA.forEach(db::execSQL)
            db.beginTransaction()
            try {
                db.insertOrThrow("col", null, ContentValues().apply {
                    put("id", 1)
                    put("crt", collection.createdSeconds)
                    put("mod", collection.modifiedMs)
                    put("scm", collection.modifiedMs)
                    put("ver", 11)
                    put("dty", 0)
                    put("usn", 0)
                    put("ls", 0)
                    put("conf", collection.conf)
                    put("models", collection.models)
                    put("decks", collection.decks)
                    put("dconf", collection.dconf)
                    put("tags", "{}")
                })
                val noteInsert = db.compileStatement(
                    "INSERT INTO notes (id, guid, mid, mod, usn, tags, flds, sfld, csum, flags, data) VALUES (?, ?, ?, ?, -1, ?, ?, ?, ?, 0, '')",
                )
                collection.notes.forEach { note ->
                    noteInsert.clearBindings()
                    noteInsert.bindLong(1, note.id)
                    noteInsert.bindString(2, note.guid)
                    noteInsert.bindLong(3, note.modelId)
                    noteInsert.bindLong(4, note.modifiedSeconds)
                    noteInsert.bindString(5, note.tags)
                    noteInsert.bindString(6, note.fields)
                    noteInsert.bindString(7, note.sortField)
                    noteInsert.bindLong(8, note.checksum)
                    noteInsert.executeInsert()
                }
                val cardInsert = db.compileStatement(
                    "INSERT INTO cards (id, nid, did, ord, mod, usn, type, queue, due, ivl, factor, reps, lapses, left, odue, odid, flags, data) " +
                        "VALUES (?, ?, ?, 0, ?, -1, 0, 0, ?, 0, 0, 0, 0, 0, 0, 0, 0, '')",
                )
                collection.cards.forEach { card ->
                    cardInsert.clearBindings()
                    cardInsert.bindLong(1, card.id)
                    cardInsert.bindLong(2, card.noteId)
                    cardInsert.bindLong(3, card.deckId)
                    cardInsert.bindLong(4, card.modifiedSeconds)
                    cardInsert.bindLong(5, card.due.toLong())
                    cardInsert.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            db.close()
        }
        // SQLite may leave a journal only after a crash; none must travel in the package.
        java.io.File(target.path + "-journal").delete()
    }

    private companion object {
        val SCHEMA = listOf(
            "CREATE TABLE col (id integer primary key, crt integer not null, mod integer not null, scm integer not null, " +
                "ver integer not null, dty integer not null, usn integer not null, ls integer not null, conf text not null, " +
                "models text not null, decks text not null, dconf text not null, tags text not null)",
            "CREATE TABLE notes (id integer primary key, guid text not null, mid integer not null, mod integer not null, " +
                "usn integer not null, tags text not null, flds text not null, sfld integer not null, csum integer not null, " +
                "flags integer not null, data text not null)",
            "CREATE TABLE cards (id integer primary key, nid integer not null, did integer not null, ord integer not null, " +
                "mod integer not null, usn integer not null, type integer not null, queue integer not null, due integer not null, " +
                "ivl integer not null, factor integer not null, reps integer not null, lapses integer not null, left integer not null, " +
                "odue integer not null, odid integer not null, flags integer not null, data text not null)",
            "CREATE TABLE revlog (id integer primary key, cid integer not null, usn integer not null, ease integer not null, " +
                "ivl integer not null, lastIvl integer not null, factor integer not null, time integer not null, type integer not null)",
            "CREATE TABLE graves (usn integer not null, oid integer not null, type integer not null)",
            "CREATE INDEX ix_notes_usn on notes (usn)",
            "CREATE INDEX ix_cards_usn on cards (usn)",
            "CREATE INDEX ix_revlog_usn on revlog (usn)",
            "CREATE INDEX ix_cards_nid on cards (nid)",
            "CREATE INDEX ix_cards_sched on cards (did, queue, due)",
            "CREATE INDEX ix_revlog_cid on revlog (cid)",
            "CREATE INDEX ix_notes_csum on notes (csum)",
        )
    }
}
