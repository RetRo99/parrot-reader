package com.retro99.reader.ui.tts

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import com.retro99.base.ownvoice.OWN_VOICE
import com.retro99.base.ownvoice.OwnVoiceAvailability
import com.retro99.base.ownvoice.OwnVoiceAccountStores
import com.retro99.base.ownvoice.OwnVoiceCloudStore
import com.retro99.base.ownvoice.OwnVoiceLoadGuard
import com.retro99.base.ownvoice.OwnVoiceSampleStore
import com.retro99.base.ownvoice.ownVoiceAvailability
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File

/** What this phone can do for "Your own voice", and where its files live (all under `files/ownvoice`). */
@Single
open class OwnVoiceEnvironment(
    @Provided private val context: Context,
    @Provided private val cloud: OwnVoiceCloudStore,
) {
    private val fs = FileSystem.SYSTEM
    val root = File(context.filesDir, "ownvoice").toOkioPath()
    val modelDirectory = root / "pocket"

    /** The download lives here until it is unpacked, then it is deleted. */
    val archive = root / "pocket-model.tar.bz2"

    /** One folder per Parrot Cloud account (and one for signed out): a voice is never shared between accounts on a phone. */
    val accounts = OwnVoiceAccountStores(fs, root)

    /** The recording of whoever is signed in right now. Take it once per operation: an account switch must not split one. */
    open val samples: OwnVoiceSampleStore get() = accounts.forAccount(cloud.knownAccountId())

    /**
     * Notices a model load that took the app down (a native abort cannot be caught): made once per process, before
     * anything loads. The app's update time is the version: a new build may try the model again.
     */
    val loadGuard: OwnVoiceLoadGuard by lazy {
        val updated = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        OwnVoiceLoadGuard(fs, root, updated.toString()).also { it.start() }
    }

    /** Read again each time: "Try again" on the card clears the load guard and the next read sees it. */
    val availability: OwnVoiceAvailability get() {
        // Flag off: nothing is loaded, not even the native library.
        if (!OWN_VOICE) return OwnVoiceAvailability.Hidden
        val memory = ActivityManager.MemoryInfo().also { info ->
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        }
        return ownVoiceAvailability(
            enabled = OWN_VOICE,
            // A phone where the guard says a load crashed does not load the library again just to ask.
            platformSupported = Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a") && (loadGuard.disabled || libraryLoads),
            totalRamBytes = memory.totalMem,
            is64Bit = Process.is64Bit(),
            loadCrashed = loadGuard.disabled,
        )
    }

    /** Free memory right now, for the check before the model loads. */
    fun availableMemoryBytes(): Long = ActivityManager.MemoryInfo().also { info ->
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
    }.availMem

    fun freeDiskBytes(): Long = context.filesDir.usableSpace

    /** The model is installed when the install finished (its marker is there) and no file has changed size since. */
    open fun modelInstalled(): Boolean = ownVoiceModelComplete(fs, modelDirectory)

    /** The full check, hashing every file: made once before the engine loads them. */
    fun modelVerified(): Boolean = verifyOwnVoiceModelHashes(fs, modelDirectory)

    private val libraryLoads: Boolean by lazy {
        // The JNI library is only packed for arm64-v8a (androidApp/build.gradle.kts); other builds say no here.
        try {
            // Inside the guard: the library's own start-up runs native code that can also take the process down.
            loadGuard.loading(provesTheModel = false) { System.loadLibrary("sherpa-onnx-jni") }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
