@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AppleSearchAdsAttribution
import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import platform.AdServices.AAAttribution
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataUsingEncoding
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/**
 * iPhone: the App Store gives no referrer, but a Search Ads install can be attributed with the AdServices token
 * (no tracking prompt needed). One answer per install: `apple_search_ads` with the `install_asa_*` fields, or `app_store`.
 */
@Single(binds = [AppInitializer::class])
class IosInstallAttributionInitializer(
    @Provided private val preferences: Preferences,
    @Provided private val analytics: Analytics,
    private val postHog: PostHogClient,
) : AppInitializer {
    override fun initialize() {
        runCatching {
            InstallAttributionReporter(preferences, analytics, AppleAdServicesSource(), postHog::whenCollecting) {
                AppleSearchAdsAttribution.toInstallAttribution(it)
            }.reportOnce()
        }
    }
}

/** Token, then POST it to Apple: 404 means "not ready yet", retried 3 times 5 seconds apart, then next launch. */
private class AppleAdServicesSource : InstallReferrerSource {
    override fun read(onResult: (ReferrerResult) -> Unit) {
        // The token call can block, so it runs off the main thread.
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            val token = memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                AAAttribution.attributionTokenWithError(error.ptr)
            }
            // No token is an error that may pass (a simulator, attribution not ready): ask again next launch.
            if (token == null) onResult(ReferrerResult.Unavailable) else attempt(token, 1, onResult)
        }
    }

    private fun attempt(token: String, number: Int, onResult: (ReferrerResult) -> Unit) {
        val request = NSMutableURLRequest(NSURL(string = "https://api-adservices.apple.com/api/v1/")!!).apply {
            setHTTPMethod("POST")
            setValue("text/plain", forHTTPHeaderField = "Content-Type")
            setHTTPBody(NSString.create(string = token).dataUsingEncoding(NSUTF8StringEncoding))
        }
        NSURLSession.sharedSession.dataTaskWithRequest(request, completionHandler = { data, response, error ->
            val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt()
            when {
                error == null && status == 200 && data != null ->
                    onResult(ReferrerResult.Found(NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()))
                status == 404 && number < MAX_ATTEMPTS ->
                    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, RETRY_DELAY_NS), dispatch_get_main_queue()) {
                        attempt(token, number + 1, onResult)
                    }
                else -> onResult(ReferrerResult.Unavailable) // still not ready, or offline: next launch
            }
        }).resume()
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY_NS = 5_000_000_000L
    }
}
