package com.retro99.parrot.android.qa

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.retro99.reader.ui.align.AlignRunner
import com.retro99.reader.ui.align.PairSpec
import com.retro99.reader.ui.align.PairTrack
import com.retro99.reader.ui.align.writePairSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.io.File

/**
 * Debug builds only: runs a pairing from adb without the screen, for the speed measurement. It runs inside the app's
 * process with no notification, so Parrot must stay in front.
 * `adb shell am broadcast -n <pkg>/com.retro99.parrot.android.qa.AlignDevReceiver --es ebook <epub> --es audio <folder of audio files> [--es pair <id>] [--ez gaps false]`
 * Paths must be readable by the app (its own `Android/data/<pkg>/files/`).
 */
class AlignDevReceiver : BroadcastReceiver(), KoinComponent {
    override fun onReceive(context: Context, intent: Intent) {
        val ebook = intent.getStringExtra("ebook") ?: return
        val audio = File(intent.getStringExtra("audio") ?: return).listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
        val pairId = intent.getStringExtra("pair") ?: "dev"
        val runner = get<AlignRunner>()
        val spec = PairSpec(pairId, ebook, audio.map { PairTrack(it.path, it.name) }, ctcGaps = intent.getBooleanExtra("gaps", true))
        runner.writePairSpec(spec)
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { runner.run(spec) }
    }
}
