package com.retro99.parrot.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.retro99.base.ownvoice.OWN_VOICE
import com.retro99.reader.ui.tts.AndroidOwnVoiceFeature
import com.retro99.reader.ui.tts.OwnVoiceBackground
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.context.GlobalContext

/**
 * Retries a sync of "Your own voice" that did not finish, when a network is there, with the same backoff as the other
 * sync work. It exists only while a change is waiting for the cloud; the feature asks for it after a failed pass.
 */
class OwnVoiceSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    override suspend fun doWork(): Result {
        if (!OWN_VOICE) return Result.success()
        return try {
            if (get<AndroidOwnVoiceFeature>().syncInBackground()) Result.success() else Result.retry()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Result.retry()
        }
    }
}

object OwnVoiceSyncWorkScheduler {
    internal const val UNIQUE_WORK_NAME = "parrot-own-voice-sync"
    private const val BACKOFF_SECONDS = 30L

    internal fun request() = oneTimeOnNetwork<OwnVoiceSyncWorker>(BACKOFF_SECONDS)

    fun enqueue(context: Context) = context.enqueueKept(UNIQUE_WORK_NAME, request())

    /** On app start, and after every pass that left a change waiting: nothing is scheduled while the flag is off or nothing waits. */
    fun start(context: Context) {
        if (!OWN_VOICE) return
        OwnVoiceBackground.keepSyncing = { enqueue(context) }
        val feature = GlobalContext.getOrNull()?.getOrNull<AndroidOwnVoiceFeature>() ?: return
        CoroutineScope(Dispatchers.Default).launch { if (feature.waitingForCloud()) enqueue(context) }
    }
}
