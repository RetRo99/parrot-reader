package com.retro99.reader.ui.fragment

import androidx.fragment.app.FragmentActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A PDF open while the activity is recreated (the system theme flips, the language or font size changes) or
 * the process died: the fragment manager restores the PDF navigator fragment through MainActivity's dummy
 * factory. QA-BUG-0490: Readium's dummy PDF navigator has an empty reading order and its view model
 * crashed in onCreate ("List is empty", seen on the Samsung S24 flipping dark mode with a PDF open).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoredPdfFragmentTest {
    @Test
    fun `a restored PDF navigator fragment is created and then removed without a crash`() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()
        val manager = activity.supportFragmentManager
        manager.fragmentFactory = EpubFragmentFactoryHelper.createDummyFactory()

        // What the fragment manager does on restore: instantiate by class name through the factory, then create.
        val restored = manager.fragmentFactory.instantiate(activity.classLoader, PdfNavigatorFragment::class.java.name)
        manager.beginTransaction().add(android.R.id.content, restored, "epub_navigator_pdf_book").commitNow()
        EpubFragmentFactoryHelper.removeRestoredFragment(manager)

        assertEquals(0, manager.fragments.size)
    }
}
