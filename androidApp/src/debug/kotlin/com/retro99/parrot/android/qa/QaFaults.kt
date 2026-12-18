package com.retro99.parrot.android.qa

import android.database.sqlite.SQLiteDiskIOException
import java.io.File

/**
 * Debug-only fault switch for QA (docs/qa-fault-fixture.md). Faults are armed by lines in the
 * app's `files/qa-faults`, which only `adb shell run-as` can write, so only on a debuggable build:
 * `prefs.read|prefs.write <part of a preference key>` or `db.read|db.write <table>`; `*` is any.
 * The file is re-read whenever it changes, so arming and disarming need no restart.
 */
internal class QaFaults(
    private val file: File,
    private val log: (String) -> Unit,
) {
    private var stamp: Pair<Long, Long>? = null
    private var armed: List<QaFault> = emptyList()

    /** A preference key fails when it contains the armed target. */
    fun checkPreference(point: String, key: String) {
        val fault = armed().firstOrNull { it.point == point && (it.target == "*" || key.contains(it.target)) }
            ?: return
        log("fault fired: $fault")
        // What EncryptedSharedPreferences throws when the Keystore cannot encrypt or decrypt.
        throw SecurityException("QA fault: $point")
    }

    /** A statement fails when it names the armed table as a whole word. */
    fun checkStatement(point: String, sql: String) {
        val fault = armed().firstOrNull { it.point == point && it.matchesTable(sql) } ?: return
        log("fault fired: $fault")
        throw SQLiteDiskIOException("QA fault: $point ${fault.target}")
    }

    @Synchronized
    private fun armed(): List<QaFault> {
        val current = file.lastModified() to file.length()
        if (current != stamp) {
            stamp = current
            armed = parseQaFaults(if (file.isFile) file.readText() else "")
            log("armed: ${armed.ifEmpty { "nothing" }}")
        }
        return armed
    }
}

internal data class QaFault(val point: String, val target: String) {
    private val table = Regex("\\b${Regex.escape(target)}\\b", RegexOption.IGNORE_CASE)

    fun matchesTable(sql: String): Boolean = target == "*" || table.containsMatchIn(sql)

    override fun toString() = "$point $target"
}

internal val QA_FAULT_POINTS = setOf("prefs.read", "prefs.write", "db.read", "db.write")

/** Unknown points and lines without a target are ignored; `#` starts a comment. */
internal fun parseQaFaults(text: String): List<QaFault> = text.lineSequence()
    .map { it.substringBefore('#').trim().split(Regex("\\s+")) }
    .filter { it.size == 2 && it[0] in QA_FAULT_POINTS }
    .map { QaFault(it[0], it[1]) }
    .toList()
