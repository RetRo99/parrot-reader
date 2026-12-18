package com.retro99.books.ui.list

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import kotlin.test.assertEquals

/** The "You're on mobile data" note follows the prepared-chapter backup: metered, not cellular. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MobileDataStatusTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun costlyOn(transport: Int, notMetered: Boolean): Boolean {
        val manager = RuntimeEnvironment.getApplication().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(transport)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (notMetered) shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
        var costly: Boolean? = null
        compose.setContent { costly = rememberIsOnMobileData() }
        compose.waitForIdle()
        return costly!!
    }

    @Test fun `metered Wi-Fi such as a hotspot is costly`() =
        assertEquals(true, costlyOn(NetworkCapabilities.TRANSPORT_WIFI, notMetered = false))

    @Test fun `unmetered Wi-Fi is not costly`() =
        assertEquals(false, costlyOn(NetworkCapabilities.TRANSPORT_WIFI, notMetered = true))

    @Test fun `mobile data is costly`() =
        assertEquals(true, costlyOn(NetworkCapabilities.TRANSPORT_CELLULAR, notMetered = false))
}
