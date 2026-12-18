package com.retro99.parrot.di

import com.retro99.server.api.ServerType
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.server.api.ServerRegistry
import com.retro99.sync.domain.ProgressAccountResolver
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The app's graph holds one answer to [ProgressAccountResolver], and it is the one that knows
 * Dropbox: a second definition (the plain Parrot Cloud one) could win and no Dropbox place would
 * ever be sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProgressAccountResolverGraphTest {
    @Test
    fun `exactly one definition answers the progress account resolver`() {
        RealAppGraph().use { graph ->
            assertEquals(1, graph.koin.getAll<ProgressAccountResolver>().size)
        }
    }

    @Test
    fun `a Dropbox server id answers the cloud user from the real app graph`() {
        RealAppGraph().use { graph ->
            runBlocking {
                val koin = graph.koin
                val users = koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val dropbox = koin.get<ServerRegistry>()
                    .addServer("Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", listOf("dbid:one"))
                koin.get<ProfileDatabaseSession>().withProfile("a") {
                    koin.get<CloudProfileLinkRepository>().link("a", "cloud-user")
                    assertEquals("cloud-user", koin.get<ProgressAccountResolver>().accountId(dropbox.id))
                }
            }
        }
    }
}
