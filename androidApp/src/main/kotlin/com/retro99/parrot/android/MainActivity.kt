package com.retro99.parrot.android

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.os.Handler
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.os.Looper
import android.view.ActionMode
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.retro99.books.ui.list.LocalReadLink
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.tooling.preview.Preview
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.retro99.base.StartupSignals
import com.retro99.books.ui.components.ImportingBookDialog
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.login.data.oauth.StorytellerOAuthCallbackRegistry
import com.retro99.parrot.App
import com.retro99.parrot.lifecycle.AppVisibilityReporter
import com.retro99.parrot.CloudOAuthCallbackBridge
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import com.retro99.parrot.RecapTriggerBridge
import com.retro99.parrot.SyncTriggerBridge
import com.retro99.reader.domain.tts.ChapterAudioQueueStatus
import com.retro99.reader.ui.fragment.EpubFragmentFactoryHelper
import com.retro99.reader.ui.playback.NotificationPermissionHandler
import com.retro99.reader.ui.playback.handMediaKeyToSession
import com.retro99.reader.ui.reader.BackPress
import com.retro99.reader.ui.reader.dispatchKeyEventKeepingBack
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.EXTRA_OPEN_CHAPTER_AUDIO_QUEUE
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class MainActivity : FragmentActivity() {

    private val appVisibilityReporter: AppVisibilityReporter by inject()
    private val notificationPermissionHandler: NotificationPermissionHandler by inject()
    private val deepLinkHandler: DeepLinkHandler by inject()
    private val chapterAudioQueue: ChapterAudioQueueStatus by inject()
    private val connectivityManager by lazy {
        getSystemService(ConnectivityManager::class.java)
    }
    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val wasUnavailable = !isNetworkAvailable
            isNetworkAvailable = true
            if (wasUnavailable && hasStarted) {
                // WorkManager retries a failed sync here, so the bridge asks once.
                SyncWorkScheduler.enqueue(this@MainActivity)
                SyncTriggerBridge.shared.onConnectivityRestored(retry = false)
            }
        }

        // ConnectivityManager reads inside a callback can be stale (Android's NetworkCallback docs):
        // checking activeNetwork here kept the app "online", so airplane mode off never synced.
        override fun onLost(network: Network) {
            isNetworkAvailable = false
        }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    // Fires 500 ms after the user is back from the browser with no redirect: the sign-in failed visibly now
    // instead of timing out minutes later (QA-BUG-3900).
    private val cancelOAuthRunnable = Runnable {
        Log.d("CloudOAuth", "return without redirect: cancelling pending Google sign-in")
        CloudOAuthCallbackBridge.cancelPending("Google sign-in was cancelled")
    }
    private var hasStarted = false
    private var isNetworkAvailable = false
    private var isConnectivityCallbackRegistered = false

    // A Play/Pause key pressed to this window never reached the media session; hand it on (RA-28).
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        handMediaKeyToSession(this, event) || dispatchKeyEventKeepingBack(event, primaryActionMode, backPress) { super.dispatchKeyEvent(it) }

    // A primary action mode (a text field's selection bar) is finished by Back in the view tree; the page's floating one is not.
    private val backPress = BackPress()
    private var primaryActionMode: ActionMode? = null

    override fun onActionModeStarted(mode: ActionMode) {
        super.onActionModeStarted(mode)
        if (mode.type == ActionMode.TYPE_PRIMARY) primaryActionMode = mode
    }

    override fun onActionModeFinished(mode: ActionMode) {
        super.onActionModeFinished(mode)
        if (mode === primaryActionMode) primaryActionMode = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        hasStarted = savedInstanceState?.getBoolean(HAS_STARTED_KEY) ?: false
        // Set a dummy fragment factory BEFORE super.onCreate() to prevent crashes when
        // Android tries to restore EpubNavigatorFragment after process death.
        // EpubNavigatorFragment requires factory instantiation (no default constructor),
        // so without this, the app would crash with Fragment$InstantiationException.
        // This is the official Readium approach used in their test app.
        supportFragmentManager.fragmentFactory = EpubFragmentFactoryHelper.createDummyFactory()

        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Remove any restored EpubNavigatorFragment BEFORE onResume is called.
        // The dummy fragment throws RestorationNotSupportedException in onResume,
        // so we must remove it immediately after restoration.
        EpubFragmentFactoryHelper.removeRestoredFragment(supportFragmentManager)

        // Start-up measurements: the "Fully drawn" line in logcat and our own, from process start
        // (reportFullyDrawn is dropped by the system when the shelf shows before the first frame).
        // Armed on the process's first Activity only, and holds the Activity weakly.
        val self = java.lang.ref.WeakReference(this)
        StartupSignals.armForColdStart {
            self.get()?.reportFullyDrawn()
            Log.i("ParrotStartup", "library shown ${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} ms after process start")
        }
        // Register permission handler before setContent
        notificationPermissionHandler.register(this)

        setContent {
            CompositionLocalProvider(LocalReadLink provides { link -> IncomingBook.importText(this@MainActivity, link) }) {
                // Test tags become view resource ids, which Maestro selects by (`id:`); a release build keeps them private.
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = exposesTestTags(applicationInfo.flags) }) {
                    App(
                        onRootWelcomeBack = { finish() },
                        overlay = { IncomingBook.importing.collectAsState().value.lastOrNull()?.let { ImportingBookDialog(it) } },
                    )
                }
            }
        }

        // Handle deep link if activity was started with one. A recreated activity, or one
        // reopened from Recents, gets the old intent again: its book was handled already.
        val isFreshIntent = savedInstanceState == null &&
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        if (isFreshIntent && handleIncomingBook(intent)) return
        handleDeepLinkIntent(intent, replayed = !isFreshIntent)
        handleOpenChapterAudioQueue(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Handle deep link when activity is already running (singleTask launch mode)
        if (handleIncomingBook(intent)) return
        handleDeepLinkIntent(intent)
        handleOpenChapterAudioQueue(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // A Back down whose up never arrives (focus taken away) must not decide a later lone up.
        if (!hasFocus) backPress.reset()
    }

    override fun onPause() {
        super.onPause()
        backPress.reset()
        CloudOAuthCallbackBridge.onAppPaused()
    }

    override fun onStart() {
        super.onStart()
        appVisibilityReporter.onActivityStarted()
        isNetworkAvailable = connectivityManager.activeNetwork != null
        if (!isConnectivityCallbackRegistered) {
            connectivityManager.registerDefaultNetworkCallback(connectivityCallback)
            isConnectivityCallbackRegistered = true
        }
    }

    override fun onStop() {
        if (isConnectivityCallbackRegistered) {
            connectivityManager.unregisterNetworkCallback(connectivityCallback)
            isConnectivityCallbackRegistered = false
        }
        if (!isChangingConfigurations) {
            SyncTriggerBridge.shared.onBackground()
            SyncWorkScheduler.enqueue(this)
            // Finish recaps of a session that just ended.
            RecapWorkScheduler.enqueue(this)
            // A reading session ends here: progress and streak may have changed.
            ContinueReadingWidget.refresh(this)
        }
        appVisibilityReporter.onActivityStopped(
            isChangingConfigurations = isChangingConfigurations,
            isFinishing = isFinishing,
        )
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        SyncWorkScheduler.enqueue(this)
        if (hasStarted) {
            SyncTriggerBridge.shared.onForeground()
        } else {
            hasStarted = true
            SyncTriggerBridge.shared.onStartup()
            RecapTriggerBridge.onForeground()
        }
        if (CloudOAuthCallbackBridge.consumeReturnFromBrowser()) {
            Log.d("CloudOAuth", "onResume: back from browser, cancel in ${OAUTH_RETURN_CANCEL_DELAY_MS}ms unless redirect arrives")
            mainHandler.removeCallbacks(cancelOAuthRunnable)
            mainHandler.postDelayed(cancelOAuthRunnable, OAUTH_RETURN_CANCEL_DELAY_MS)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(HAS_STARTED_KEY, hasStarted)
        super.onSaveInstanceState(outState)
    }

    /**
     * Handles deep link intents from notification clicks or external links.
     * Extracts the URI data and passes it to the DeepLinkHandler for navigation.
     */
    private fun handleDeepLinkIntent(intent: Intent?, replayed: Boolean = false) {
        val uri = intent?.data?.toString()
        if (uri != null) {
            // Ahead of the others; its address overlaps neither Cloud's nor Storyteller's.
            if (DropboxOAuthCallbackRegistry.shared.handleRedirect(uri, replayed)) return
            val handledByStorytellerOAuth = StorytellerOAuthCallbackRegistry.handleRedirect(uri)
            val handledByCloudOAuth = CloudOAuthCallbackBridge.handleRedirect(uri)
            if (handledByCloudOAuth) {
                Log.d("CloudOAuth", "redirect received")
                mainHandler.removeCallbacks(cancelOAuthRunnable)
            }
            if (!handledByStorytellerOAuth && !handledByCloudOAuth) {
                // Waits for the app's navigation, which a cold start (a widget or notification tap) has not built yet.
                lifecycleScope.launch { deepLinkHandler.handleDeepLinkWhenObserved(uri) }
            }
        }
    }

    /** An EPUB another app opened or shared with Parrot; false for any other intent. */
    private fun handleIncomingBook(intent: Intent?): Boolean {
        val uris = IncomingBook.urisOf(intent, packageName)
        if (uris.isNotEmpty()) {
            IncomingBook.import(this, uris, intent?.type)
            return true
        }
        // Text or a web address from the share sheet; an empty share is told so by importText.
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return false
        IncomingBook.importText(this, IncomingBook.sharedTextOf(intent).orEmpty())
        return true
    }

    /**
     * The preparation notification's "Open queue" action. The notification cannot name a
     * screen inside the app, so it opens the launcher with an extra; this is what reads it.
     * The ask goes to ChapterAudioQueueStatus, and ChapterAudioQueueHost — which sits at the
     * app's root, inside the theme — shows the sheet. The extra is removed once read, so a
     * configuration change or a return to this activity does not reopen the sheet.
     */
    private fun handleOpenChapterAudioQueue(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_CHAPTER_AUDIO_QUEUE, false) != true) return
        intent.removeExtra(EXTRA_OPEN_CHAPTER_AUDIO_QUEUE)
        chapterAudioQueue.requestOpen()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(cancelOAuthRunnable)
        super.onDestroy()
        // Only unregister when truly finishing, not during config changes
        // The handler survives config changes and will be re-registered in onCreate
        if (isFinishing) {
            notificationPermissionHandler.unregister()
        }
    }

    private companion object {
        private const val OAUTH_RETURN_CANCEL_DELAY_MS = 500L
        private const val HAS_STARTED_KEY = "sync_has_started"
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
