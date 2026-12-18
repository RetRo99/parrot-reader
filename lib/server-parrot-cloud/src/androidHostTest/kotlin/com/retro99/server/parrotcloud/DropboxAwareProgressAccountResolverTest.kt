package com.retro99.server.parrotcloud

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.ServerType
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerRegistry
import com.retro99.user.api.UserRegistry
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DropboxAwareProgressAccountResolverTest {
    private var linked = true
    private val servers = mapOf(
        "dropbox-device" to ServerConfig("dropbox-device", "Dropbox", ServerType.Dropbox, "u", 0L),
        "storyteller-1" to ServerConfig("storyteller-1", "Storyteller", ServerType.Storyteller, "u", 0L),
    )
    private val resolver = DropboxAwareProgressAccountResolver(
        ParrotCloudProgressAccountResolver(
            stub<CloudProfileLinkRepository> { name, _ ->
                check(name == "getForLocalProfile")
                CloudProfileLink("profile", "account-a", syncEnabled = true).takeIf { linked }
            },
            stub<UserRegistry> { _, _ -> "profile" },
        ),
        stub<ServerRegistry> { name, args ->
            check(name == "getServer")
            servers[args!![0] as String]
        },
    )

    @Test
    fun `a Dropbox server answers the cloud account like the library`() = runTest {
        assertEquals("account-a", resolver.accountId("dropbox-device"))
        assertEquals("account-a", resolver.accountId(LOCAL_SERVER_ID))
    }

    @Test
    fun `a Dropbox server has no account while Parrot Cloud is not linked`() = runTest {
        linked = false

        assertNull(resolver.accountId("dropbox-device"))
    }

    @Test
    fun `other servers keep their own destination`() = runTest {
        assertEquals("storyteller-1", resolver.accountId("storyteller-1"))
        assertEquals("unknown-server", resolver.accountId("unknown-server"))
    }

    private inline fun <reified T> stub(crossinline result: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { proxy, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> T::class.java.simpleName
                else -> result(method.name, args)
            }
        } as T
}
