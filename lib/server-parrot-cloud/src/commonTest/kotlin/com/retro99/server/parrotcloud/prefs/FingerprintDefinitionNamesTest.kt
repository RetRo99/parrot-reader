package com.retro99.server.parrotcloud.prefs

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Ask and speech rows are named by a row id (`ask:service:<id>`), so the name carries a suffix. */
class FingerprintDefinitionNamesTest {
    @Test
    fun anAskRowAndASpeechRowWithAFingerprintAreDefinitionRows() {
        assertTrue(AppPreferenceSyncPolicy.isDefinitionName("ask:service:0123456789abcdef"))
        assertTrue(AppPreferenceSyncPolicy.isDefinitionName("tts:endpoint:0123456789abcdef"))
        assertTrue(AppPreferenceSyncPolicy.knows("ask:service:0123456789abcdef"))
        assertTrue(AppPreferenceSyncPolicy.knows("tts:endpoint:0123456789abcdef"))
    }

    @Test
    fun theFixedNamesOfAnOlderVersionAreNoDefinitionRowsAndNoRowThisBuildSyncs() {
        // QA-BUG-3401: the server deletes them and drops any later write; this build neither lists, pushes nor takes them
        assertFalse(AppPreferenceSyncPolicy.isDefinitionName("ask:service"))
        assertFalse(AppPreferenceSyncPolicy.isDefinitionName("tts:endpoint"))
        assertFalse(AppPreferenceSyncPolicy.knows("ask:service"))
        assertFalse(AppPreferenceSyncPolicy.knows("tts:endpoint"))
    }

    @Test
    fun aNameThatOnlyLooksSimilarIsNotADefinitionRow() {
        assertFalse(AppPreferenceSyncPolicy.isDefinitionName("ask:servicex"))
        assertFalse(AppPreferenceSyncPolicy.isDefinitionName("tts:endpointx:1"))
        assertFalse(AppPreferenceSyncPolicy.isDefinitionName("ask:other:1"))
    }
}
