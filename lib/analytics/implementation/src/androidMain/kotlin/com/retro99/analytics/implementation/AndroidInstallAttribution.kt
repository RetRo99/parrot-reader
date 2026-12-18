package com.retro99.analytics.implementation

import android.content.Context
import android.os.Build
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener
import com.huawei.hms.ads.installreferrer.api.InstallReferrerClient as HuaweiClient
import com.huawei.hms.ads.installreferrer.api.InstallReferrerStateListener as HuaweiListener
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.InstallAttribution
import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Reads where this install came from, once (see [InstallAttributionReporter]); never throws into start-up. */
@Single(binds = [AppInitializer::class])
class AndroidInstallAttributionInitializer(
    @Provided private val context: Context,
    @Provided private val preferences: Preferences,
    @Provided private val analytics: Analytics,
    private val postHog: PostHogClient,
) : AppInitializer {
    override fun initialize() {
        runCatching {
            val installer = installerWord(context)
            // One reader per store, picked by installer. A sideload or unknown store has no referrer.
            val source = pickReferrerSource(
                installer,
                mapOf(
                    "play" to PlayInstallReferrerSource(context),
                    // Samsung's own referrer library is behind a Samsung developer login (not on a public Maven
                    // repository), so a Galaxy Store install is reported by its installer alone.
                    "galaxy_store" to InstallReferrerSource { it(ReferrerResult.NotSupported) },
                    "appgallery" to HuaweiInstallReferrerSource(context),
                ),
            )
            InstallAttributionReporter(preferences, analytics, source, postHog::whenCollecting) { InstallAttribution.parse(it, installer) }.reportOnce()
        }
    }
}

private fun installerWord(context: Context): String = runCatching {
    val pm = context.packageManager
    val installer = if (Build.VERSION.SDK_INT >= 30) {
        pm.getInstallSourceInfo(context.packageName).installingPackageName
    } else {
        @Suppress("DEPRECATION")
        pm.getInstallerPackageName(context.packageName)
    }
    InstallAttribution.installerWord(installer)
}.getOrDefault("other")

/** The Google Play Install Referrer; [InstallReferrerClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED] is final, the rest are retried next launch. */
private class PlayInstallReferrerSource(private val context: Context) : InstallReferrerSource {
    override fun read(onResult: (ReferrerResult) -> Unit) {
        val client = InstallReferrerClient.newBuilder(context).build()
        client.startConnection(object : InstallReferrerStateListener {
            override fun onInstallReferrerSetupFinished(responseCode: Int) {
                val result = runCatching {
                    when (responseCode) {
                        InstallReferrerClient.InstallReferrerResponse.OK ->
                            ReferrerResult.Found(client.installReferrer.installReferrer)
                        InstallReferrerClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED -> ReferrerResult.NotSupported
                        else -> ReferrerResult.Unavailable
                    }
                }.getOrDefault(ReferrerResult.Unavailable)
                runCatching { client.endConnection() }
                onResult(result)
            }

            override fun onInstallReferrerServiceDisconnected() = Unit // retried next launch
        })
    }
}

/**
 * Huawei's install referrer (HMS Ads, same shape as Play's), used only for AppGallery installs. Phones without HMS answer
 * "not supported" or "unavailable", and anything it throws (a missing service, a missing class) is "unavailable": the app
 * never depends on HMS being there.
 */
private class HuaweiInstallReferrerSource(private val context: Context) : InstallReferrerSource {
    override fun read(onResult: (ReferrerResult) -> Unit) {
        try {
            val client = HuaweiClient.newBuilder(context).build()
            client.startConnection(object : HuaweiListener {
                override fun onInstallReferrerSetupFinished(responseCode: Int) {
                    val result = try {
                        when (responseCode) {
                            HuaweiClient.InstallReferrerResponse.OK -> ReferrerResult.Found(client.installReferrer.installReferrer)
                            HuaweiClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED -> ReferrerResult.NotSupported
                            else -> ReferrerResult.Unavailable
                        }
                    } catch (_: Throwable) {
                        ReferrerResult.Unavailable
                    }
                    runCatching { client.endConnection() }
                    onResult(result)
                }

                override fun onInstallReferrerServiceDisconnected() = Unit // retried next launch
            })
        } catch (_: Throwable) {
            onResult(ReferrerResult.Unavailable)
        }
    }
}
