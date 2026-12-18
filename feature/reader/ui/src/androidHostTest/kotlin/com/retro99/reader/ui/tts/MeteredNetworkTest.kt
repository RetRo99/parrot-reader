package com.retro99.reader.ui.tts

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import kotlin.test.assertEquals

/** QA-BUG-0195: what read aloud calls a metered connection on Android. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MeteredNetworkTest {

    private fun meteredOn(transport: Int, notMetered: Boolean): Boolean {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(transport)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (notMetered) shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
        return isMeteredNetwork(context)
    }

    @Test fun `mobile data is metered`() =
        assertEquals(true, meteredOn(NetworkCapabilities.TRANSPORT_CELLULAR, notMetered = false))

    @Test fun `metered Wi-Fi such as a hotspot is metered`() =
        assertEquals(true, meteredOn(NetworkCapabilities.TRANSPORT_WIFI, notMetered = false))

    @Test fun `unmetered Wi-Fi is not metered`() =
        assertEquals(false, meteredOn(NetworkCapabilities.TRANSPORT_WIFI, notMetered = true))
}
