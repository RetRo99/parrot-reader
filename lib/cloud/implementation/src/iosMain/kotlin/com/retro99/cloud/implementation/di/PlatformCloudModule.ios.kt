package com.retro99.cloud.implementation.di

import com.retro99.cloud.implementation.CloudConfiguration
import com.retro99.cloud.implementation.CloudOAuthCallbackRegistry
import com.retro99.cloud.implementation.CloudOAuthUrlLauncher
import com.retro99.cloud.implementation.transfer.TusLocalFileSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import org.koin.core.annotation.Module
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.Foundation.NSBundle
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.seekToFileOffset
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.convert
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import platform.Foundation.readDataOfLength
import platform.UIKit.UIApplication
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@Module
actual class PlatformCloudModule {
    @Single
    fun provideCloudConfiguration(): CloudConfiguration {
        val bundle = NSBundle.mainBundle
        return CloudConfiguration(
            supabaseUrl = (
                bundle.objectForInfoDictionaryKey(CloudConfiguration.SUPABASE_URL_INFO_KEY) as? String
            ).orEmpty(),
            publishableKey = (
                bundle.objectForInfoDictionaryKey(
                    CloudConfiguration.SUPABASE_PUBLISHABLE_KEY_INFO_KEY,
                ) as? String
            ).orEmpty(),
        )
    }

    @Single
    fun provideCloudOAuthUrlLauncher(): CloudOAuthUrlLauncher {
        return IosCloudOAuthUrlLauncher()
    }

    @Single
    fun provideTusLocalFileSource(): TusLocalFileSource = IosTusLocalFileSource()

    /**
     * Dedicated unqualified-free upload client. Qualified so it never collides with the
     * shared app HttpClient binding (see TusUploadClient).
     */
    @Single
    @Named("tus")
    fun provideTusHttpClient(): HttpClient = HttpClient(Darwin)
}

internal actual fun platformCloudHttpEngine(): HttpClientEngine? = null

private class IosTusLocalFileSource : TusLocalFileSource {
    @OptIn(ExperimentalForeignApi::class)
    override suspend fun size(path: String): Long {
        val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
            ?: error("Could not inspect upload file")
        return (attributes.get("NSFileSize") as? Long)
            ?: error("Could not read upload file size")
    }

    @OptIn(ExperimentalForeignApi::class)
    override suspend fun read(path: String, offset: Long, length: Int): ByteArray {
        val handle = NSFileHandle.fileHandleForReadingAtPath(path)
            ?: error("Could not open upload file")
        return try {
            handle.seekToFileOffset(offset.toULong())
            val data = handle.readDataOfLength(length.convert())
            if (data.length == 0UL) return byteArrayOf()
            data.bytes?.reinterpret<kotlinx.cinterop.ByteVar>()?.readBytes(data.length.toInt())
                ?: error("Could not read upload file")
        } finally {
            handle.closeFile()
        }
    }
}

private class IosCloudOAuthUrlLauncher : CloudOAuthUrlLauncher {
    // The session holds its presentation provider weakly: keep both until the sheet ends.
    private var session: ASWebAuthenticationSession? = null
    private var anchorProvider: CloudAnchorProvider? = null
    private var attempt = 0

    override fun open(url: String) {
        // Callers may be on any dispatcher; UIKit and our fields stay on the main queue.
        if (NSThread.isMainThread) openOnMain(url) else dispatch_async(dispatch_get_main_queue()) { openOnMain(url) }
    }

    private fun openOnMain(url: String) {
        val current = ++attempt
        // The old sheet's late completion carries an old attempt number and is ignored.
        session?.cancel()
        session = null
        anchorProvider = null
        val oauthUrl = NSURL.URLWithString(url) ?: run {
            CloudOAuthCallbackRegistry.cancelPending(CANCEL_MESSAGE)
            return
        }
        val provider = CloudAnchorProvider()
        val newSession = ASWebAuthenticationSession(uRL = oauthUrl, callbackURLScheme = "parrot") { callbackUrl, _ ->
            if (current != attempt) return@ASWebAuthenticationSession
            val uri = callbackUrl?.absoluteString
            if (uri == null || !CloudOAuthCallbackRegistry.handleRedirect(uri)) {
                CloudOAuthCallbackRegistry.cancelPending(CANCEL_MESSAGE)
            }
            session = null
            anchorProvider = null
        }
        // Shared cookies keep an existing Google session working.
        newSession.prefersEphemeralWebBrowserSession = false
        newSession.presentationContextProvider = provider
        session = newSession
        anchorProvider = provider
        if (!newSession.start()) {
            session = null
            anchorProvider = null
            CloudOAuthCallbackRegistry.cancelPending(CANCEL_MESSAGE)
        }
    }
}

private const val CANCEL_MESSAGE = "Google sign-in was cancelled"

private class CloudAnchorProvider : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
    override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor {
        val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
        val scene = scenes.firstOrNull { it.activationState == UISceneActivationStateForegroundActive }
            ?: scenes.firstOrNull()
        scene?.keyWindow?.let { return it }
        scene?.windows?.filterIsInstance<UIWindow>()?.firstOrNull()?.let { return it }
        return scene?.let { UIWindow(windowScene = it) } ?: UIWindow()
    }
}
