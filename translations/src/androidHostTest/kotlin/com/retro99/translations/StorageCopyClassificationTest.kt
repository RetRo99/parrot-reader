package com.retro99.translations

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

/**
 * With Parrot Cloud's book storage off ("sync only") no text may suggest books or audio are stored in
 * Parrot Cloud. Any string that sounds like it must be classified in [storageCopyDecisions], so a
 * new one has to be thought about: SYNC-OK, HIDE, VARIANT or UNREACHABLE-OFF.
 */
class StorageCopyClassificationTest {
    private val soundsLikeStorage =
        Regex("parrot cloud|cloud|upload|back ?up|storage|store|stored|quota|in your account", RegexOption.IGNORE_CASE)

    private fun strings(): Map<String, String> {
        val file = File("src/commonMain/composeResources/values/strings.xml")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val out = LinkedHashMap<String, String>()
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            if (name.isNotEmpty()) out[name] = node.textContent.trim()
        }
        return out
    }

    @Test
    fun everyStorageSoundingStringIsClassified() {
        val all = strings()
        val unclassified = all.filter { (key, text) ->
            (soundsLikeStorage.containsMatchIn(key) || soundsLikeStorage.containsMatchIn(text)) &&
                key !in storageCopyDecisions
        }.keys
        assertEquals(
            emptyList(),
            unclassified.toList(),
            "Strings that mention Parrot Cloud, cloud, upload, backup, storage, quota or \"in your account\" " +
                "need a decision in StorageCopyDecisions.kt (SYNC-OK, HIDE, VARIANT or UNREACHABLE-OFF)",
        )
    }

    @Test
    fun noDecisionNamesAStringThatIsGone() {
        assertEquals(emptyList(), storageCopyDecisions.keys.filter { it !in strings() })
    }

    @Test
    fun aVariantPointsAtAStringThatExists() {
        val all = strings()
        val missing = storageCopyDecisions.filterValues { it is StorageCopyDecision.Variant }
            .map { (key, decision) -> key to (decision as StorageCopyDecision.Variant).target }
            .filter { (_, target) -> target !in all }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun everyDecisionGivesItsReason() {
        val blank = storageCopyDecisions.filterValues { decision ->
            when (decision) {
                is StorageCopyDecision.SyncOk -> decision.reason.isBlank()
                is StorageCopyDecision.Hide -> decision.gate.isBlank()
                is StorageCopyDecision.Variant -> decision.target.isBlank()
                is StorageCopyDecision.UnreachableOff -> decision.reason.isBlank()
            }
        }.keys
        assertEquals(emptyList(), blank.toList())
    }

    @Test
    fun theSyncOnlyWordingNamesNoUploadBackupOrStorage() {
        val forbidden = Regex(
            "upload|back ?up|backup|storage|stored|store\\b|quota|your library",
            RegexOption.IGNORE_CASE,
        )
        val shown = strings().filterKeys { it.contains("_sync_only") }
        assertTrue(shown.isNotEmpty(), "no _sync_only strings found")
        val offending = shown.filterValues { forbidden.containsMatchIn(it) }
        assertEquals(emptyMap(), offending)
    }

    @Test
    fun everyVariantTargetIsAnAddedSyncOnlyString() {
        val targets = storageCopyDecisions.values.filterIsInstance<StorageCopyDecision.Variant>().map { it.target }
        assertEquals(emptyList(), targets.filterNot { it.contains("_sync_only") })
    }
}
