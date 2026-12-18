package com.retro99.parrot.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager

/**
 * Installing an update force-stops Parrot, and Android drops its scheduled jobs with it:
 * nothing ran while charging until Parrot was opened once. This broadcast starts the process
 * after an update; WorkManager, starting with it, finds its work without jobs and schedules
 * it again.
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) WorkManager.getInstance(context)
    }
}
