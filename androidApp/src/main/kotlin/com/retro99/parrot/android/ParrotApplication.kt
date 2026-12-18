package com.retro99.parrot.android

import android.app.Application
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.parrot.android.qa.qaFaultModules
import com.retro99.parrot.di.initKoin
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.ObserveCurrentlyReadingUseCase
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
import org.koin.android.ext.koin.androidContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidLogger

class ParrotApplication : Application() {
    private var autoPrepareSettingsObserver: TtsAutoPrepareSettingsObserver? = null

    override fun onCreate() {
        super.onCreate()

        val koinApplication = initKoin(additionalModules = qaFaultModules(this)) {
            androidLogger()
            androidContext(this@ParrotApplication)
        }
        autoPrepareSettingsObserver = TtsAutoPrepareSettingsObserver(
            this,
            koinApplication.koin.get<GetReaderSettingsUseCase>(),
            koinApplication.koin.get<TtsChapterAudioQueue>(),
        )
        autoPrepareSettingsObserver?.start()
        // A pairing the system killed leaves its files: clear what cannot be resumed (what can is offered on the book's pair sheet).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { koinApplication.koin.getOrNull<NarrationPairer>()?.cleanUp() } }
        com.retro99.reader.ui.tts.CastBackground.keepRunning = { bookId, filePath -> CastWorker.enqueue(this, bookId, filePath) }
        SyncWorkScheduler.enqueue(this)
        SyncWorkScheduler.ensurePeriodic(this)
        RecapWorkScheduler.ensurePeriodic(this)
        OwnVoiceSyncWorkScheduler.start(this)
        ContinueReadingWidget.followCurrentlyReading(this, koinApplication.koin.get<ObserveCurrentlyReadingUseCase>())
    }
}
