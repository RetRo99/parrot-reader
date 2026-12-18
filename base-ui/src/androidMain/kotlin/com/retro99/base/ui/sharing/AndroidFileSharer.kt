package com.retro99.base.ui.sharing

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.provider.MediaStore
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.retro99.base.AppInitializer
import android.widget.Toast
import com.retro99.translations.StringRes
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import resources.translations.saved_export_save_failed

/**
 * Android implementation of FileSharer.
 * Uses Intent.ACTION_SEND with FileProvider to share files securely.
 */
class AndroidFileSharer(
    private val context: Context,
) : FileSharer, AppInitializer {

    /** The Parrot screen in front, for the save dialog's result; cleared when it pauses. */
    private var resumed: Activity? = null

    /** Run at app start, before the first screen resumes. */
    override fun initialize() {
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { resumed = activity }
            override fun onActivityPaused(activity: Activity) { if (resumed === activity) resumed = null }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = saveScreenCreated(activity, savedInstanceState)
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = saveScreenStateSaved(activity, outState)
            override fun onActivityDestroyed(activity: Activity) = saveScreenDestroyed(activity)
        })
    }

    override fun shareFile(filePath: String, mimeType: String, title: String?) {
        context.startActivity(fileChooserIntent(filePath, mimeType, title, chosenCallback = null))
    }

    /**
     * The chooser fires the callback when an app is chosen, before that app starts. A Parrot
     * activity paused by the chooser and resumed with no callback means it was closed without
     * choosing. The PendingIntent is immutable, so the chosen app's identity never reaches us.
     * On API 35+ Copy and Edit also fire the callback and count as chosen; on API 34 and older
     * Copy fires nothing and is recorded as closed without choosing.
     */
    override suspend fun shareFileAwaitingChoice(
        filePath: String,
        mimeType: String,
        title: String?,
        onLaunched: () -> Unit,
    ): FileShareChoice {
        val application = context.applicationContext as Application
        val choice = CompletableDeferred<FileShareChoice>()
        val handler = Handler(Looper.getMainLooper())
        val closedWithoutChoosing = Runnable { choice.complete(FileShareChoice.ClosedWithoutChoosing) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                choice.complete(FileShareChoice.AppChosen)
            }
        }
        val lifecycle = object : Application.ActivityLifecycleCallbacks {
            var pausedByChooser = false

            override fun onActivityPaused(activity: Activity) {
                pausedByChooser = true
            }

            override fun onActivityResumed(activity: Activity) {
                // A quick app can finish before the chooser's broadcast arrives; give it a moment.
                if (pausedByChooser) handler.postDelayed(closedWithoutChoosing, CHOSEN_BROADCAST_GRACE_MS)
            }

            // The save's screen events come from the app-wide callbacks in initialize(); handling them here too registered a save twice.
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        val callback = PendingIntent.getBroadcast(
            application,
            0,
            Intent(ACTION_SHARE_APP_CHOSEN).setPackage(application.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        ContextCompat.registerReceiver(
            application,
            receiver,
            IntentFilter(ACTION_SHARE_APP_CHOSEN),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        application.registerActivityLifecycleCallbacks(lifecycle)
        try {
            context.startActivity(fileChooserIntent(filePath, mimeType, title, callback.intentSender))
            onLaunched()
            // Bounded: someone who leaves with Home and stays away gets no result.
            return withTimeoutOrNull(CHOICE_WAIT) { choice.await() } ?: FileShareChoice.Unknown
        } finally {
            handler.removeCallbacks(closedWithoutChoosing)
            application.unregisterActivityLifecycleCallbacks(lifecycle)
            application.unregisterReceiver(receiver)
            callback.cancel()
        }
    }

    private fun fileChooserIntent(
        filePath: String,
        mimeType: String,
        title: String?,
        chosenCallback: IntentSender?,
    ): Intent {
        val file = File(filePath)
        check(file.isFile) { "Diagnostic log file is unavailable" }

        val uri = uriForFile(file)

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return Intent.createChooser(shareIntent, title, chosenCallback).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    override fun shareText(text: String, title: String?) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            title?.let { subject -> putExtra(Intent.EXTRA_SUBJECT, subject) }
        }
        context.startActivity(
            Intent.createChooser(shareIntent, title).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
        )
    }

    override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) {
        // Under filesDir, which the FileProvider exposes.
        val directory = File(context.filesDir, "exports").apply { mkdirs() }
        val file = File(directory, fileName)
        file.writeText(text)
        shareFile(file.absolutePath, mimeType, title)
    }

    /** The system's save dialog (Downloads, Drive, an Obsidian vault folder...); shares if no screen is in front. */
    override fun saveTextAsFile(fileName: String, text: String, mimeType: String, title: String?) {
        val activity = resumed as? ComponentActivity ?: return shareTextAsFile(fileName, text, mimeType, title)
        var launcher: ActivityResultLauncher<String>? = null
        launcher = activity.activityResultRegistry.register("parrot-save-${System.nanoTime()}", ActivityResultContracts.CreateDocument(mimeType)) { uri ->
            launcher?.unregister()
            if (uri != null) runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
                .onSaveFailure { error ->
                    android.util.Log.w("AndroidFileSharer", "Saving $fileName failed", error)
                    // The notes stay in Parrot, so a short message is enough.
                    MainScope().launch {
                        Toast.makeText(context, getString(StringRes.saved_export_save_failed), Toast.LENGTH_LONG).show()
                    }
                }
        }
        launcher.launch(fileName)
    }

    /** A save whose system picker is open; kept here, not in the screen, so a recreated screen can finish it. */
    private class PendingSave(
        val fileName: String,
        val filePath: String,
        val mimeType: String,
        val onFinished: (saved: Boolean) -> Unit,
        /** Null while the screen is destroyed for recreation: nothing then keeps the old screen alive. */
        var owner: ComponentActivity?,
        var launcher: ActivityResultLauncher<String>? = null,
    )

    private val pendingSaves = mutableMapOf<String, PendingSave>()

    /** A key of a save an earlier process made, still answered by the picker; its key travels in the screen's saved state like a pending save's. */
    private class Stray(val owner: ComponentActivity, val launcher: ActivityResultLauncher<String>)

    private val strays = mutableMapOf<String, Stray>()

    /** Test seams: registrations with a screen's result registry, the screens a pending save holds, the Uri of a shared file. */
    internal var attachCount = 0
    internal fun heldScreens(): List<Any> = pendingSaves.values.flatMap { listOfNotNull(it.owner, it.launcher) } + strays.values.flatMap { listOf(it.owner, it.launcher) }
    internal var uriForFile: (File) -> android.net.Uri = { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }

    /**
     * The system's save dialog with the file's bytes copied in; shares if no screen is in front. The picker's result
     * is delivered to the launcher registered under the save's own key. A recreated screen (rotation) restores that
     * key from its saved state and [saveScreenCreated] registers it again, so the result still arrives and the copy
     * happens. A screen destroyed for good (finishing, or not changing configuration) ends the save as not saved and
     * removes its cache file. Parrot never deletes a document the picker made: a result with no save is only logged.
     */
    override fun saveFileAs(fileName: String, filePath: String, mimeType: String, title: String?, onFinished: (saved: Boolean) -> Unit) {
        val activity = resumed as? ComponentActivity ?: return super.saveFileAs(fileName, filePath, mimeType, title, onFinished)
        // Unique across process lives: a result the registry kept for an earlier life's save must not match this one.
        val key = "parrot-save-${UUID.randomUUID()}"
        val save = PendingSave(fileName, filePath, mimeType, onFinished, activity)
        pendingSaves[key] = save
        attachSave(key, save, activity)
        try {
            save.launcher!!.launch(fileName)
        } catch (error: Exception) {
            // No document picker (ActivityNotFoundException): nothing may stay to be re-attached on every rotation. The caller shows "couldn't save".
            pendingSaves.remove(key)
            save.launcher?.unregister()
            save.launcher = null
            save.owner = null
            throw error
        }
    }

    private fun attachSave(key: String, save: PendingSave, activity: ComponentActivity) {
        attachCount++
        save.owner = activity
        save.launcher = activity.activityResultRegistry.register(key, ActivityResultContracts.CreateDocument(save.mimeType)) { uri ->
            finishSave(key, uri)
        }
    }

    private fun finishSave(key: String, uri: android.net.Uri?) {
        val save = pendingSaves.remove(key) ?: return
        save.launcher?.unregister()
        if (uri == null) {
            save.onFinished(false)
            return
        }
        // The copy can be hundreds of MB: off the main thread, streamed. The caller keeps the file until onFinished.
        MainScope().launch(Dispatchers.IO) {
            val saved = copyFileTo({ context.contentResolver.openOutputStream(uri, "wt") }, File(save.filePath)) { error ->
                android.util.Log.w("AndroidFileSharer", "Saving ${save.fileName} failed", error)
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, getString(StringRes.saved_export_save_failed), Toast.LENGTH_LONG).show()
                }
            }
            save.onFinished(saved)
        }
    }

    /** The saves this screen owns travel in its saved state, so only its recreation (not any screen of its class) takes them over. */
    private fun saveScreenStateSaved(activity: Activity, outState: Bundle) {
        val keys = pendingSaves.filterValues { it.owner === activity }.keys + strays.filterValues { it.owner === activity }.keys
        if (keys.isNotEmpty()) outState.putStringArrayList(SAVE_KEYS_STATE, ArrayList(keys))
    }

    private fun saveScreenCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity !is ComponentActivity) return
        savedInstanceState?.getStringArrayList(SAVE_KEYS_STATE)?.forEach { key ->
            val save = pendingSaves[key]
            if (save != null) attachSave(key, save, activity)
            else {
                // A key of a save this process no longer has (killed, or its screen was destroyed): the picker still answers it. Only log the result.
                var done = false
                var stray: ActivityResultLauncher<String>? = null
                stray = activity.activityResultRegistry.register(key, ActivityResultContracts.CreateDocument("*/*")) { uri ->
                    done = true
                    strays.remove(key)
                    stray?.unregister()
                    android.util.Log.i("AndroidFileSharer", "Orphan save result $uri kept")
                }
                if (done) stray.unregister() else strays[key] = Stray(activity, stray)
            }
        }
    }

    private fun saveScreenDestroyed(activity: Activity) {
        strays.entries.filter { it.value.owner === activity }.forEach { (key, stray) ->
            // The key travelled in the saved state; the next screen registers it again.
            stray.launcher.unregister()
            strays.remove(key)
        }
        pendingSaves.entries.filter { it.value.owner === activity }.forEach { (key, save) ->
            if (activity.isFinishing || !activity.isChangingConfigurations) {
                // Destroyed for good: the result can no longer be delivered to a screen that holds this save.
                pendingSaves.remove(key)
                save.launcher?.unregister()
                File(save.filePath).delete()
                save.onFinished(false)
            } else {
                // Destroyed for recreation: the new screen gets the result (see saveScreenCreated); hold nothing of the old one.
                save.owner = null
                save.launcher = null
            }
        }
    }

    /** Pictures/Parrot through MediaStore: no permission from Android 10 (Parrot's minimum). */
    override suspend fun saveImage(fileName: String, png: ByteArray): Unit = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Parrot")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("MediaStore refused $fileName")
        try {
            resolver.openOutputStream(uri)!!.use { out -> out.write(png) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) {
        // Under filesDir, which the FileProvider exposes.
        val file = File(File(context.filesDir, "exports").apply { mkdirs() }, fileName)
        file.writeBytes(png)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            clipData = ClipData.newRawUri(null, uri) // the chooser's preview
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, title).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }
}

private const val SAVE_KEYS_STATE = "parrot-pending-save-keys"
private const val ACTION_SHARE_APP_CHOSEN = "com.retro99.parrot.action.SHARE_APP_CHOSEN"
private const val CHOSEN_BROADCAST_GRACE_MS = 1_000L
private val CHOICE_WAIT = 10.minutes

/** [onFailure] for a save: a cancelled coroutine is rethrown, never reported as a failed save (QA-BUG-0872). */
internal inline fun <T> Result<T>.onSaveFailure(report: (Throwable) -> Unit): Result<T> = onFailure { error ->
    if (error is CancellationException) throw error
    report(error)
}

/** The file's bytes to the stream [open] gives; false (after [report]) when it fails, a cancellation is rethrown. The call site of [onSaveFailure] for a file save. */
internal inline fun copyFileTo(open: () -> java.io.OutputStream?, source: File, report: (Throwable) -> Unit): Boolean =
    runCatching { open()!!.use { out -> source.inputStream().use { it.copyTo(out) } } }.onSaveFailure(report).isSuccess
