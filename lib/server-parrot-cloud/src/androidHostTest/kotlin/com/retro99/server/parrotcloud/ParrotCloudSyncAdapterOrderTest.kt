package com.retro99.server.parrotcloud

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The adapter cannot be built in a unit test (about twenty collaborators), so its order is read from its source:
 * whose pen ink the phone holds is settled before the shared pass pulls, or the strokes pulled for the signing-in
 * account are taken for another account's and kept local (round 3 item B; the pen sync tests call adoptAccount
 * themselves, so they cannot see the adapter drop it).
 */
class ParrotCloudSyncAdapterOrderTest {
    private val source = File("src/commonMain/kotlin/com/retro99/server/parrotcloud/ParrotCloudSyncAdapter.kt").readText()

    @Test
    fun `the adapter adopts the account before the shared pass pulls`() {
        val adopt = source.indexOf("penStrokeSync.adoptAccount(cloudUserId)")
        val pass = source.indexOf("syncBoundedPass.execute(")

        assertTrue(adopt >= 0, "ParrotCloudSyncAdapter must call penStrokeSync.adoptAccount(cloudUserId)")
        assertTrue(pass >= 0, "ParrotCloudSyncAdapter must run syncBoundedPass.execute(")
        assertTrue(adopt < pass, "adoptAccount must come before syncBoundedPass.execute, which pulls first")
    }
}
