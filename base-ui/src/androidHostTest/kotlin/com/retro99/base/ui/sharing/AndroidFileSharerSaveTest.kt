package com.retro99.base.ui.sharing

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import kotlinx.coroutines.async
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The system Save picker's result can be lost with its screen (QA-BUG-0887 review): the dialog must still end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidFileSharerSaveTest {
    private val application = RuntimeEnvironment.getApplication()
    private val sharer = AndroidFileSharer(application).also { it.initialize() }
    private val results = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

    private fun openPicker(): Pair<org.robolectric.android.controller.ActivityController<ComponentActivity>, Int> {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", "/nowhere/a.m4a", "audio/mp4", null) { results += it }
        return controller to shadowOf(controller.get()).peekNextStartedActivityForResult().requestCode
    }

    @Test
    fun `the screen being closed with the picker open ends the save as not saved`() {
        val (controller, _) = openPicker()

        controller.get().finish()
        controller.pause().stop().destroy()

        assertEquals(listOf(false), results)
    }

    @Test
    fun `a picker result after the screen was recreated copies the file`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(5000) { it.toByte() }) }
        val target = File.createTempFile("picked", ".m4a")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }
        val code = shadowOf(controller.get()).peekNextStartedActivityForResult().requestCode

        controller.recreate()
        // The system creates the (empty) file and returns its Uri to the screen that is now in front.
        controller.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(Uri.fromFile(target)))
        waitForResult()

        assertEquals(listOf(true), results)
        assertEquals(source.length(), target.length())
        assertEquals(source.readBytes().toList(), target.readBytes().toList())
    }

    @Test
    fun `a picker closed after the screen was recreated reports not saved`() {
        val (controller, code) = openPicker()

        controller.recreate()
        controller.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_CANCELED, Intent())

        assertEquals(listOf(false), results)
    }

    @Test
    fun `a screen of the same class that is not the owner's recreation neither ends nor takes the save`() {
        val (owner, code) = openPicker()

        Robolectric.buildActivity(ComponentActivity::class.java).setup()
        Robolectric.buildActivity(ComponentActivity::class.java).setup(android.os.Bundle())

        assertEquals(emptyList<Boolean>(), results)
        owner.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_CANCELED, Intent())
        assertEquals(listOf(false), results)
    }

    @Test
    fun `a fresh screen leaves a save waiting for its recreated screen`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(50) { it.toByte() }) }
        val target = File.createTempFile("picked", ".m4a")
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }
        val code = shadowOf(owner.get()).peekNextStartedActivityForResult().requestCode
        val state = android.os.Bundle()
        rotateOut(owner, state)

        Robolectric.buildActivity(ComponentActivity::class.java).setup()
        assertEquals(emptyList<Boolean>(), results)
        Robolectric.buildActivity(ComponentActivity::class.java).setup(state)
            .get().activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(Uri.fromFile(target)))
        waitForResult()

        assertEquals(listOf(true), results)
    }

    private val created = Uri.parse("content://docs/document/1")

    /** A provider standing for the document picker's: records every query and delete a screen makes on it. */
    class DocsProvider : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = android.database.MatrixCursor(arrayOf("_size")).apply { addRow(arrayOf(0L)) }
        override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle? { calls += "call $method"; return null }
        override fun delete(u: Uri, s: String?, a: Array<String>?): Int { calls += "delete"; return 0 }
        override fun getType(u: Uri): String? = null
        override fun insert(u: Uri, v: android.content.ContentValues?): Uri? = null
        override fun update(u: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        companion object { val calls = mutableListOf<String>() }
    }

    /** The picker's answer for a key of a save this process never made, in a screen recreated `recreations` times. */
    private fun orphanResult(recreations: Int) {
        DocsProvider.calls.clear()
        Robolectric.setupContentProvider(DocsProvider::class.java, "docs")
        org.robolectric.shadows.ShadowLog.clear()
        var screen = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        // The earlier life's save: its launcher was registered in the picker's screen, which the system then killed.
        val old = screen.get().activityResultRegistry.register("parrot-save-dead", ActivityResultContracts.CreateDocument("audio/mp4")) { }
        old.launch("old.m4a")
        val code = shadowOf(screen.get()).peekNextStartedActivityForResult().requestCode
        var state = android.os.Bundle()
        screen.pause().saveInstanceState(state).stop().destroy()
        state.putStringArrayList("parrot-pending-save-keys", arrayListOf("parrot-save-dead"))
        repeat(recreations) {
            screen = Robolectric.buildActivity(ComponentActivity::class.java).setup(state)
            if (it < recreations - 1) {
                state = android.os.Bundle()
                screen.pause().saveInstanceState(state).stop()
                setChangingConfigurations(screen.get())
                screen.destroy()
            }
        }
        screen.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(created))
        assertEquals(emptyList<Boolean>(), results)
    }

    private fun orphanLogs() = org.robolectric.shadows.ShadowLog.getLogsForTag("AndroidFileSharer").map { it.msg }

    @Test
    fun `an orphan save result is logged and deletes nothing`() {
        orphanResult(1)

        assertEquals(emptyList<String>(), DocsProvider.calls)
        assertEquals(listOf("Orphan save result $created kept"), orphanLogs())
    }

    @Test
    fun `an orphan key survives two recreations and still deletes nothing`() {
        orphanResult(2)

        assertEquals(emptyList<String>(), DocsProvider.calls)
        assertEquals(listOf("Orphan save result $created kept"), orphanLogs())
    }

    private fun setChangingConfigurations(activity: Activity) {
        Activity::class.java.getDeclaredField("mChangingConfigurations").apply { isAccessible = true }.setBoolean(activity, true)
    }

    /** What a rotation does to the screen: state saved, then destroyed while changing configuration. */
    private fun rotateOut(controller: org.robolectric.android.controller.ActivityController<ComponentActivity>, state: android.os.Bundle) {
        controller.pause().saveInstanceState(state).stop()
        setChangingConfigurations(controller.get())
        controller.destroy()
    }

    @Test
    fun `a screen destroyed without finishing or a configuration change ends the save and removes its cache file`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(10)) }
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }

        owner.pause().stop().destroy()

        assertEquals(listOf(false), results)
        assertEquals(false, source.exists())
    }

    @Test
    fun `a finishing screen ends the save as not saved and removes its cache file`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(10)) }
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }

        owner.get().finish()
        owner.pause().stop().destroy()

        assertEquals(listOf(false), results)
        assertEquals(false, source.exists())
    }

    @Test
    fun `a rotation keeps the save and its cache file`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(10)) }
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }

        owner.recreate()

        assertEquals(emptyList<Boolean>(), results)
        assertEquals(true, source.exists())
    }

    @Test
    fun `with Don't keep activities the save ends and the later picker result is an orphan that deletes nothing`() {
        DocsProvider.calls.clear()
        Robolectric.setupContentProvider(DocsProvider::class.java, "docs")
        org.robolectric.shadows.ShadowLog.clear()
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", "/nowhere/a.m4a", "audio/mp4", null) { results += it }
        val code = shadowOf(owner.get()).peekNextStartedActivityForResult().requestCode
        val state = android.os.Bundle()
        owner.pause().saveInstanceState(state).stop().destroy()
        assertEquals(listOf(false), results)

        Robolectric.buildActivity(ComponentActivity::class.java).setup(state)
            .get().activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(created))

        assertEquals(listOf(false), results)
        assertEquals(emptyList<String>(), DocsProvider.calls)
        assertEquals(listOf("Orphan save result $created kept"), orphanLogs())
    }

    @Test
    fun `a screen that owns no save being destroyed does not end another screen's save`() {
        val (owner, _) = openPicker()
        val other = Robolectric.buildActivity(ComponentActivity::class.java).setup()

        other.pause().stop().destroy()

        assertEquals(emptyList<Boolean>(), results)
        owner.get().finish()
        owner.pause().stop().destroy()
        assertEquals(listOf(false), results)
    }

    @Test
    fun `a stray key holds no screen once its screen is destroyed`() {
        val before = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        before.get().activityResultRegistry.register("parrot-save-dead", ActivityResultContracts.CreateDocument("audio/mp4")) { }.launch("old.m4a")
        val state = android.os.Bundle()
        before.pause().saveInstanceState(state).stop().destroy()
        state.putStringArrayList("parrot-pending-save-keys", arrayListOf("parrot-save-dead"))

        val after = Robolectric.buildActivity(ComponentActivity::class.java).setup(state)
        assertEquals(2, sharer.heldScreens().size)
        after.pause().stop().destroy()

        assertEquals(emptyList<Any>(), sharer.heldScreens())
    }

    @Test
    fun `a result kept by the registry from an earlier life of the app is not taken by a new save`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(5000) { it.toByte() }) }
        val stale = File.createTempFile("stale", ".m4a")
        val first = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        // A save of the earlier life: its key was the first one, and the picker answered after the app was gone.
        val old = first.get().activityResultRegistry.register("parrot-save-1", ActivityResultContracts.CreateDocument("audio/mp4")) { }
        old.launch("old.m4a")
        val code = shadowOf(first.get()).peekNextStartedActivityForResult().requestCode
        old.unregister()
        first.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(Uri.fromFile(stale)))
        first.recreate()

        first.get().let { sharer.saveFileAs("new.m4a", source.absolutePath, "audio/mp4", null) { results += it } }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        Thread.sleep(300)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals(emptyList<Boolean>(), results)
        assertEquals(0L, stale.length())
    }

    @Test
    fun `a save waiting for its recreated screen holds no screen`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(5000) { it.toByte() }) }
        val target = File.createTempFile("picked", ".m4a")
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }
        val code = shadowOf(owner.get()).peekNextStartedActivityForResult().requestCode
        val state = android.os.Bundle()

        rotateOut(owner, state)

        assertEquals(emptyList<Any>(), sharer.heldScreens())
        val back = Robolectric.buildActivity(ComponentActivity::class.java).setup(state)
        back.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(Uri.fromFile(target)))
        waitForResult()
        assertEquals(listOf(true), results)
    }

    @Test
    fun `the chooser wait does not register a recreated screen's save a second time`() {
        val source = File.createTempFile("export", ".m4a").apply { writeBytes(ByteArray(10)) }
        sharer.uriForFile = { Uri.fromFile(it) }
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        sharer.saveFileAs("a.m4a", source.absolutePath, "audio/mp4", null) { results += it }
        val attachedAtStart = sharer.attachCount
        val waiting = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async {
            sharer.shareFileAwaitingChoice(source.absolutePath, "audio/mp4", null) { }
        }

        owner.recreate()

        assertEquals(attachedAtStart + 1, sharer.attachCount)
        waiting.cancel()
    }

    /** The copy runs on the IO dispatcher; wait for it. */
    private fun waitForResult() {
        val end = System.currentTimeMillis() + 10_000
        while (results.isEmpty() && System.currentTimeMillis() < end) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test
    fun `a picker closed without a file reports once, even if the screen is destroyed later`() {
        val (controller, code) = openPicker()

        controller.get().activityResultRegistry.dispatchResult(code, Activity.RESULT_CANCELED, Intent())
        controller.pause().stop().destroy()

        assertEquals(listOf(false), results)
    }

    /** A phone with no document picker: starting it throws ActivityNotFoundException. */
    class NoPickerActivity : ComponentActivity() {
        override fun startActivityForResult(intent: Intent, requestCode: Int, options: android.os.Bundle?) {
            throw android.content.ActivityNotFoundException("no document picker")
        }
    }

    @Test
    fun `a picker that cannot open leaves nothing behind and the error reaches the caller`() {
        val owner = Robolectric.buildActivity(NoPickerActivity::class.java).setup()
        val before = sharer.attachCount

        val thrown = runCatching { sharer.saveFileAs("a.m4a", "/nowhere/a.m4a", "audio/mp4", null) { results += it } }.exceptionOrNull()

        assertEquals(android.content.ActivityNotFoundException::class.java, thrown?.javaClass)
        assertEquals(emptyList<Any>(), sharer.heldScreens())
        owner.recreate()
        assertEquals(before + 1, sharer.attachCount)
        assertEquals(emptyList<Boolean>(), results)
    }
}
