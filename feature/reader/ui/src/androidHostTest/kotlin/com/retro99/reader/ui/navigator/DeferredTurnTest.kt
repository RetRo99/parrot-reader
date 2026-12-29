package com.retro99.reader.ui.navigator

import com.retro99.server.api.InstallationDeviceIdentity
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertNotEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeferredTurnTest {
    @Test
    fun `a non touch page turn invalidates a deferred landing`() {
        val controller = AndroidBookController(mockk<InstallationDeviceIdentity>(relaxed = true))
        val nav = mockk<EpubNavigatorFragment>(relaxed = true)
        every { nav.settings } returns MutableStateFlow(mockk { every { scroll } returns false })
        val navigatorField = controller.javaClass.getDeclaredField("_navigator").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (navigatorField.get(controller) as MutableStateFlow<EpubNavigatorFragment?>).value = nav
        val generation = controller.javaClass.getDeclaredField("pageTouchGeneration").apply { isAccessible = true }
        val before = generation.getLong(controller)

        controller.goToNextPage()

        assertNotEquals(before, generation.getLong(controller))
    }
}
