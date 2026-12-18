package com.retro99.server.parrotcloud.prefs

import com.retro99.preferences.api.PreferencesKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A new [PreferencesKey] cannot be forgotten: it must be listed as synced or local in [AppPreferenceSyncPolicy.treatment].
 * Only this test is JVM-only (it lists the sealed class's nested classes by reflection, which common code cannot do);
 * what each class does in a snapshot is checked in commonTest by `PreferencesKeySnapshotTest`, whose tables must name
 * the same classes as the map.
 */
class PreferencesKeyClassificationTest {
    private val keyClasses = PreferencesKey::class.java.declaredClasses.map { it.simpleName }.toSet()

    @Test
    fun everyPreferencesKeyIsClassifiedAsSyncedOrLocal() {
        val missing = keyClasses - AppPreferenceSyncPolicy.treatment.keys
        assertEquals(emptySet(), missing, "classify these in AppPreferenceSyncPolicy.treatment")
    }

    @Test
    fun theClassificationNamesNoKeyThatDoesNotExist() {
        assertEquals(emptySet(), AppPreferenceSyncPolicy.treatment.keys - keyClasses)
    }

    @Test
    fun secretsAreNeverClassifiedAsSynced() {
        listOf("OpdsCredentials", "ServerCredentials", "AskService", "SpeechEndpoint", "CloudSession", "SyncCursor", "HardcoverPush").forEach { secret ->
            assertTrue(AppPreferenceSyncPolicy.treatment[secret] is PrefTreatment.Local, secret)
        }
    }

    @Test
    fun everySyncedStaticKeyHasADefinition() {
        val synced = AppPreferenceSyncPolicy.treatment.filterValues { it is PrefTreatment.Synced }.keys
        // A dynamic key (per book, per scope, per profile queue) is handled by name pattern, the rest by the static list.
        val dynamic = setOf("CastEnabled", "HardcoverLink", "BookLanguageMode", "ComicRightToLeft", "PronunciationRules", "AudiobookQueue")
        (synced - dynamic).forEach { name ->
            assertTrue(AppPreferenceSyncPolicy.knows(name), "no static definition for $name")
        }
    }
}
