package com.retro99.base.ui.lookup

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidTextHandoffTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val handoff = AndroidTextHandoff(app)

    private fun register(action: String, pkg: String, cls: String, mime: String? = null) {
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg; name = cls; exported = true
                applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = pkg }
            }
            nonLocalizedLabel = "$pkg label"
        }
        val query = Intent(action).also { if (mime != null) it.setType(mime) }
        shadowOf(app.packageManager).addResolveInfoForIntent(query, info)
    }

    @Test fun `the process text intent is a read only plain text hand over`() {
        val intent = HandoffIntents.processText("serendipity")
        assertEquals(Intent.ACTION_PROCESS_TEXT, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("serendipity", intent.getStringExtra(Intent.EXTRA_PROCESS_TEXT))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false))
        assertNull(intent.component)
    }

    @Test fun `a chosen app gets an explicit component`() {
        val intent = HandoffIntents.processText("word", ComponentName("a.b", "a.b.C"))
        assertEquals(ComponentName("a.b", "a.b.C"), intent.component)
    }

    @Test fun `define and translate carry the text as EXTRA_TEXT`() {
        assertEquals("word", HandoffIntents.define("word").getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(HandoffIntents.ACTION_DEFINE, HandoffIntents.define("word").action)
        assertEquals("hola", HandoffIntents.translate("hola").getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(HandoffIntents.ACTION_TRANSLATE, HandoffIntents.translate("hola").action)
    }

    @Test fun `target ids round trip to a component`() {
        assertEquals(ComponentName("a.b", "a.b.C"), HandoffIntents.componentOf("process:a.b/a.b.C"))
        assertNull(HandoffIntents.componentOf("process:"))
    }

    @Test fun `with no app installed lookup says NoApp and does not crash`() {
        assertEquals(HandoffResult.NoApp, handoff.lookUp("word", LookupChoice.Ask, "en"))
        assertEquals(HandoffResult.NoApp, handoff.lookUp("word", LookupChoice.Parrot, null))
    }

    @Test fun `with no app installed translate says NoApp and does not crash`() {
        assertEquals(HandoffResult.NoApp, handoff.translate("hola", null))
    }

    @Test fun `installed text apps are listed as lookup targets`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.livio.dict", "com.livio.dict.Define", "text/plain")
        val targets = handoff.lookupTargets()
        assertEquals(listOf("process:com.livio.dict/com.livio.dict.Define"), targets.map { it.id })
    }

    @Test fun `asking opens the system chooser`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.livio.dict", "com.livio.dict.Define", "text/plain")
        assertEquals(HandoffResult.Opened, handoff.lookUp("word", LookupChoice.Ask, "en"))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
    }

    @Test fun `a chosen app is opened directly with the word`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.livio.dict", "com.livio.dict.Define", "text/plain")
        val choice = LookupChoice.Target("process:com.livio.dict/com.livio.dict.Define")
        assertEquals(HandoffResult.Opened, handoff.lookUp("word", choice, "en"))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(ComponentName("com.livio.dict", "com.livio.dict.Define"), started.component)
        assertEquals("word", started.getStringExtra(Intent.EXTRA_PROCESS_TEXT))
    }

    @Test fun `a chosen app that is gone falls back to the chooser`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.other", "com.other.X", "text/plain")
        assertEquals(HandoffResult.Opened, handoff.lookUp("word", LookupChoice.Target("process:gone/gone.X"), "en"))
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `Google Translate is used when it takes text`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.other", "com.other.X", "text/plain")
        register(Intent.ACTION_PROCESS_TEXT, HandoffIntents.GOOGLE_TRANSLATE, "com.google.TranslateActivity", "text/plain")
        assertEquals(HandoffResult.Opened, handoff.translate("hola", null))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(ComponentName(HandoffIntents.GOOGLE_TRANSLATE, "com.google.TranslateActivity"), started.component)
        assertEquals("hola", started.getStringExtra(Intent.EXTRA_PROCESS_TEXT))
    }

    @Test fun `without Google Translate the translate action is used`() {
        register(HandoffIntents.ACTION_TRANSLATE, "com.system.translate", "com.system.translate.Main")
        assertEquals(HandoffResult.Opened, handoff.translate("hola", null))
        assertEquals(HandoffIntents.ACTION_TRANSLATE, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `without either translate falls to the chooser of text apps`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.other", "com.other.X", "text/plain")
        assertEquals(HandoffResult.Opened, handoff.translate("hola", null))
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `the translate chooser is titled Translate with`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.other", "com.other.X", "text/plain")
        handoff.translate("hola", null)
        val chooser = shadowOf(app).nextStartedActivity
        assertEquals("Translate with", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString())
        assertNull(chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS))
    }

    @Test fun `the translate chooser keeps a real translator whose name does not say translate`() {
        register(Intent.ACTION_PROCESS_TEXT, "com.softissimo.reverso.ws", "com.softissimo.reverso.Main", "text/plain")
        register(Intent.ACTION_PROCESS_TEXT, "com.acme.translator", "com.acme.T", "text/plain")
        handoff.translate("hola", null)
        assertNull(shadowOf(app).nextStartedActivity.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS))
    }

    @Test fun `the translate chooser title follows the app language`() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMAN)
            register(Intent.ACTION_PROCESS_TEXT, "com.other", "com.other.X", "text/plain")
            handoff.translate("hola", null)
            assertEquals("Übersetzen mit", shadowOf(app).nextStartedActivity.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString())
        } finally {
            java.util.Locale.setDefault(old)
        }
    }

    @Test fun `Parrot's own activities are never listed`() {
        register(Intent.ACTION_PROCESS_TEXT, app.packageName, "x.Y", "text/plain")
        assertFalse(handoff.lookupTargets().any { it.id.contains(app.packageName) })
        assertNotNull(handoff)
    }
}
