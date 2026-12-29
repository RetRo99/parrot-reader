package com.retro99.server.api

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * QA-BUG-3417: the one table of names that decides which display names the app and the server both refuse. The table is the
 * `address_names` insert in the server test (`supabase/tests/server_address_name_test.sql`), which pushes each of its rows and expects
 * the name blanked or kept; here the app's rule is checked against the same lines, so the two cannot drift apart.
 */
class SourceDefinitionRevealsAddressTableTest {
    private val row = Regex("""^\('(.*)', '(.*)', (true|false)\)[,;]$""")

    private fun table(): List<Triple<String, String, Boolean>> {
        val lines = File("../../../supabase/tests/server_address_name_test.sql").readLines()
        val inside = lines.dropWhile { !it.contains("NAME TABLE BEGIN") }.drop(1).takeWhile { !it.contains("NAME TABLE END") }
        return inside.mapNotNull { line -> row.matchEntire(line.trim())?.destructured?.let { (name, url, revealed) -> Triple(name, url, revealed.toBoolean()) } }
    }

    @Test
    fun theAppRuleAgreesWithEveryRowOfTheServerTable() {
        val rows = table()
        assertTrue(rows.size >= 20, "the server's table of names was not found (${rows.size} rows)")
        for ((name, url, revealed) in rows) {
            assertEquals(revealed, SourceDefinition.revealsAddress(name, url), "name '$name' at $url")
        }
    }
}
