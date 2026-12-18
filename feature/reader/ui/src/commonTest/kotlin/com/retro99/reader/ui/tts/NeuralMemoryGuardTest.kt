package com.retro99.reader.ui.tts

import com.retro99.reader.ui.navigator.TtsVoiceFallback
import com.retro99.reader.ui.tts.NeuralVoiceMemoryPolicy.Pressure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeuralMemoryGuardTest {
    private val mb = 1024L * 1024

    private class FakeProbe(var available: Long?) : NeuralMemoryProbe {
        override fun availableBytes() = available
        override fun footprintBytes(): Long? = 300L * 1024 * 1024
    }

    private val probe = FakeProbe(available = 1_000 * mb)
    private var busy = false
    private var paused = false
    private val guard = NeuralMemoryGuard(
        probe, isReading = { busy }, isPreparing = { preparing }, policy = NeuralVoiceMemoryPolicy(200 * mb), isPlaying = { busy && !paused },
    )

    private var kokoroLoaded = true
    private var kokoroReleases = 0

    private fun registerKokoro() = guard.register(NeuralVoicePackage.KOKORO, { kokoroLoaded }) {
        kokoroReleases++
        kokoroLoaded = false
    }

    @Test fun admitsALoadThatFitsAndRecordsNothing() {
        assertTrue(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        assertFalse(guard.hasFallenBack("kokoro:0"))
    }

    @Test fun refusesALoadThatDoesNotFitAndRemembersTheFallback() = runTest {
        probe.available = 500 * mb
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        job.cancel()
        assertEquals(listOf(NeuralFallback(NeuralVoicePackage.KOKORO, TtsVoiceFallback.LOW_MEMORY)), seen)
        assertTrue(guard.hasFallenBack(kokoroVoiceId()))
        assertFalse(guard.hasFallenBack(supertonicVoiceId()))
        assertFalse(guard.hasFallenBack(null))
    }

    @Test fun aRetryThatFallsBackForTheSameReasonAgainRaisesNoSecondNotice() = runTest {
        // QA-BUG-0292: under memory that stays low every chapter start asks again; the person is told once.
        probe.available = 100 * mb
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        repeat(3) {
            guard.retryAtChapterStart(NeuralVoicePackage.KOKORO)
            assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
            runCurrent()
        }
        assertEquals(1, seen.size)
        // Reading in the neural voice again ends it: a later fallback is news.
        registerKokoro()
        guard.retryAtChapterStart(NeuralVoicePackage.KOKORO)
        assertEquals(NeuralMemoryGuard.Admission.LOADED, guard.acquire(NeuralVoicePackage.KOKORO, 400 * mb))
        guard.retryAtChapterStart(NeuralVoicePackage.KOKORO)
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        job.cancel()
        assertEquals(2, seen.size)
    }

    @Test fun aNewBookIsToldAgainForTheSameReasonAndForAnother() = runTest {
        // QA-BUG-0292 (decided: once per book): the remembered reason is forgotten when the book changes.
        probe.available = 100 * mb
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        assertEquals(listOf(TtsVoiceFallback.LOW_MEMORY), seen.map { it.reason })

        guard.bookChanged("book-2")
        guard.retryAtChapterStart(NeuralVoicePackage.KOKORO)
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        assertEquals(listOf(TtsVoiceFallback.LOW_MEMORY, TtsVoiceFallback.LOW_MEMORY), seen.map { it.reason })

        // Same book, a different reason is news too: LOW_MEMORY followed by LOAD_FAILED.
        guard.bookChanged("book-3")
        guard.retryAtChapterStart(NeuralVoicePackage.KOKORO)
        guard.loadFailed(NeuralVoicePackage.KOKORO, IllegalStateException("bad model"))
        runCurrent()
        job.cancel()
        assertEquals(listOf(TtsVoiceFallback.LOW_MEMORY, TtsVoiceFallback.LOW_MEMORY, TtsVoiceFallback.LOAD_FAILED), seen.map { it.reason })
    }

    @Test fun theSameBookOpenedAgainOrByASecondReaderIsNotToldAgain() = runTest {
        // QA-BUG-0337: a rebuilt controller, or two readers on one book, must not reset the remembered reason.
        probe.available = 100 * mb
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        guard.bookChanged("server/book-1")
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        assertEquals(1, seen.size)

        guard.bookChanged("server/book-1") // the book reopened, or a second reader built on it
        guard.retryAtChapterStart(NeuralVoicePackage.KOKORO)
        assertFalse(guard.admit(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        job.cancel()
        assertEquals(1, seen.size)
    }

    @Test fun aLoadThatThrowsFallsBackWithItsOwnMessage() = runTest {
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { supertonicVoiceId() }.collect { seen += it } }
        guard.loadFailed(NeuralVoicePackage.SUPERTONIC, IllegalStateException("onnxruntime: bad model"))
        runCurrent()
        job.cancel()
        assertEquals(listOf(NeuralFallback(NeuralVoicePackage.SUPERTONIC, TtsVoiceFallback.LOAD_FAILED)), seen)
        assertTrue(guard.hasFallenBack(supertonicVoiceId()))
    }

    @Test fun aVoicePickedAgainGetsAnotherTry() {
        probe.available = 100 * mb
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        guard.clearFallback(NeuralVoicePackage.KOKORO)
        assertFalse(guard.hasFallenBack(kokoroVoiceId()))
    }

    @Test fun anIdleModelIsReleasedOnAMemoryWarningAndOnBackgrounding() = runTest {
        registerKokoro()
        guard.onPressure(Pressure.MEMORY_WARNING)
        assertEquals(1, kokoroReleases)
        kokoroLoaded = true
        guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(2, kokoroReleases)
    }

    @Test fun aModelInUseSurvivesBackgroundingAndAMemoryWarning() = runTest {
        registerKokoro()
        busy = true
        guard.onPressure(Pressure.BACKGROUNDED)
        guard.onPressure(Pressure.MEMORY_WARNING)
        assertEquals(0, kokoroReleases)
        assertTrue(kokoroLoaded)
    }

    @Test fun aModelThatIsNotLoadedIsLeftAlone() = runTest {
        kokoroLoaded = false
        registerKokoro()
        guard.onPressure(Pressure.MEMORY_WARNING)
        assertEquals(0, kokoroReleases)
    }

    @Test fun measuredReturnsTheBlocksResult() = runTest {
        assertEquals(42, guard.measured("test") { 42 })
    }



    private var supertonicLoaded = true
    private var supertonicReleases = 0

    private fun registerSupertonic() = guard.register(NeuralVoicePackage.SUPERTONIC, { supertonicLoaded }) {
        supertonicReleases++
        supertonicLoaded = false
    }

    @Test fun aLoadFreesAnIdleOtherEngineFirst() = runTest {
        registerSupertonic()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        assertEquals(1, supertonicReleases)
        assertFalse(supertonicLoaded)
    }

    @Test fun aLoadIsRefusedWhileTheOtherEngineIsInUseAndItStaysLoaded() = runTest {
        registerSupertonic()
        busy = true
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        assertEquals(0, supertonicReleases)
        assertTrue(supertonicLoaded)
    }

    @Test fun aMemoryWarningDuringALoadKeepsAModelThatIsInUse() = runTest {
        registerKokoro()
        kokoroLoaded = false
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        busy = true
        guard.onPressure(Pressure.MEMORY_WARNING)
        kokoroLoaded = true
        assertTrue(guard.loadFinished(NeuralVoicePackage.KOKORO))
        assertEquals(0, kokoroReleases)
    }

    @Test fun aLoadWithoutAWarningIsKept() = runTest {
        registerKokoro()
        kokoroLoaded = false
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        kokoroLoaded = true
        assertTrue(guard.loadFinished(NeuralVoicePackage.KOKORO))
        assertEquals(0, kokoroReleases)
    }

    @Test fun aSecondAskForTheSameEngineJoinsItsLoadInsteadOfBeingRefusedForTheMemoryItUses() = runTest {
        kokoroLoaded = false
        registerKokoro()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        probe.available = 100 * mb // the first load is eating the memory
        val joiner = async { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) }
        runCurrent()
        kokoroLoaded = true
        assertTrue(guard.loadFinished(NeuralVoicePackage.KOKORO))
        assertTrue(joiner.await())
        assertFalse(guard.hasFallenBack(kokoroVoiceId()))
    }

    @Test fun anEndedLoadFreesTheOtherEngineToLoad() = runTest {
        kokoroLoaded = false
        registerKokoro()
        supertonicLoaded = false
        registerSupertonic()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        assertFalse(guard.admitLoad(NeuralVoicePackage.SUPERTONIC, 300 * mb))
        guard.loadEnded(NeuralVoicePackage.KOKORO) // cancelled or failed
        guard.clearFallback(NeuralVoicePackage.SUPERTONIC)
        assertTrue(guard.admitLoad(NeuralVoicePackage.SUPERTONIC, 300 * mb))
    }

    @Test fun aFallbackConcernsOnlyTheReaderWhoseVoiceFellBack() {
        val event = NeuralFallback(NeuralVoicePackage.KOKORO, TtsVoiceFallback.LOW_MEMORY)
        assertTrue(event.concerns(kokoroVoiceId()))
        assertFalse(event.concerns(supertonicVoiceId()))
        assertFalse(event.concerns(null))
    }

    @Test fun theLastFallbackIsReplayedToAReaderThatOpensLater() = runTest {
        probe.available = 100 * mb
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        runCurrent()
        job.cancel()
        assertEquals(listOf(NeuralFallback(NeuralVoicePackage.KOKORO, TtsVoiceFallback.LOW_MEMORY)), seen)
    }

    // ---- Round 4 ----

    private var preparing = false

    @Test fun twoLoadsOfDifferentEnginesAreNeverBothAdmitted() = runTest {
        kokoroLoaded = false
        registerKokoro()
        supertonicLoaded = false
        registerSupertonic()
        val kokoro = async { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) }
        val supertonic = async { guard.admitLoad(NeuralVoicePackage.SUPERTONIC, 300 * mb) }
        assertEquals(1, listOf(kokoro.await(), supertonic.await()).count { it }, "Both loads were admitted: two models resident")
    }

    @Test fun aWarningBetweenAdmissionAndTheLoadIsRemembered() = runTest {
        kokoroLoaded = false
        registerKokoro()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        guard.onPressure(Pressure.MEMORY_WARNING)
        kokoroLoaded = true
        assertFalse(guard.loadFinished(NeuralVoicePackage.KOKORO), "The warning in the gap was lost")
        assertEquals(1, kokoroReleases)
    }

    @Test fun backgroundingDuringALoadKeepsTheFreshModel() = runTest {
        kokoroLoaded = false
        registerKokoro()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        guard.onPressure(Pressure.BACKGROUNDED)
        kokoroLoaded = true
        assertTrue(guard.loadFinished(NeuralVoicePackage.KOKORO), "Nothing is low: backgrounding must not drop the fresh model")
        assertEquals(0, kokoroReleases)
        assertFalse(guard.hasFallenBack(kokoroVoiceId()))
    }

    @Test fun aChapterStartInTheGapBetweenWarmUpAndPlayIsInUse() = runTest {
        registerKokoro()
        guard.chapterStarting()
        guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(0, kokoroReleases, "The model was dropped between warm-up and play")
        guard.chapterStarted()
        guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(1, kokoroReleases)
    }

    @Test fun theReaderMayReleaseItsOwnEngineWhenItSwitchesVoice() = runTest {
        registerSupertonic()
        busy = true
        assertTrue(guard.forReader { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) })
        assertEquals(1, supertonicReleases)
    }

    @Test fun theReadersSwitchStillWaitsForAPreparationInTheOtherEngine() = runTest {
        registerSupertonic()
        busy = true
        preparing = true
        assertFalse(guard.forReader { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) })
        assertEquals(0, supertonicReleases)
    }

    @Test fun pickingAVoiceClearsOnlyThatPackagesFallback() {
        probe.available = 100 * mb
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        guard.admit(NeuralVoicePackage.SUPERTONIC, 300 * mb)
        guard.clearFallback(NeuralVoicePackage.KOKORO)
        assertFalse(guard.hasFallenBack(kokoroVoiceId()))
        assertTrue(guard.hasFallenBack(supertonicVoiceId()), "Picking Kokoro cleared Supertonic's fallback too")
    }

    @Test fun clearingAFallbackAlsoClearsItsReplayAndANewRefusalIsSeenAgain() = runTest {
        probe.available = 100 * mb
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        guard.clearFallback(NeuralVoicePackage.KOKORO)
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        runCurrent()
        assertEquals(emptyList(), seen, "The old refusal was replayed after the voice was picked again")
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        runCurrent()
        job.cancel()
        assertEquals(1, seen.size)
    }

    @Test fun aRefusalIsRetriedAtTheNextChapterStartAndCanSucceed() = runTest {
        probe.available = 100 * mb
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        probe.available = 1_000 * mb
        // The restart the fallback itself causes keeps the system voice: no loop.
        guard.readerStart(kokoroVoiceId(), isUserStart = false) { }
        assertTrue(guard.hasFallenBack(kokoroVoiceId()))
        // The next chapter start or Play lets the memory be asked again.
        guard.readerStart(kokoroVoiceId(), isUserStart = true) { }
        assertFalse(guard.hasFallenBack(kokoroVoiceId()))
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
    }

    @Test fun onlyAMemoryRefusalIsReportedAsOneAndAnEarlierOneDoesNotLinger() = runTest {
        probe.available = 100 * mb
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        assertTrue(guard.refusedForMemory(NeuralVoicePackage.KOKORO))
        guard.clearLoadOutcome(NeuralVoicePackage.KOKORO)
        assertFalse(guard.refusedForMemory(NeuralVoicePackage.KOKORO))
        guard.loadFailed(NeuralVoicePackage.SUPERTONIC, IllegalStateException("bad model"))
        assertFalse(guard.refusedForMemory(NeuralVoicePackage.SUPERTONIC), "A model that did not load is not a memory refusal")
    }

    // ---- Round 5 ----

    /** C: a load that joined another's must ask again once that one ended; the first may have let the model go for a warning. */
    @Test fun aJoinerAsksAgainAfterTheFirstLoadReleasedItsModelForAWarning() = runTest {
        kokoroLoaded = false
        registerKokoro()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        val joiner = async { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) }
        runCurrent()
        guard.onPressure(Pressure.MEMORY_WARNING)
        probe.available = 100 * mb // the warning was real
        kokoroLoaded = true
        assertFalse(guard.loadFinished(NeuralVoicePackage.KOKORO))
        assertFalse(kokoroLoaded)
        assertFalse(joiner.await(), "The joiner was let in to load, unadmitted, the model the guard had just released")
    }

    /** D: two refusals of one package at the same moment report it once. */
    @Test fun aFallbackRecordedTwiceAtOnceIsReportedOnce() = runTest {
        withContext(Dispatchers.Default) {
            repeat(300) { round ->
                val racing = NeuralMemoryGuard(FakeProbe(available = 100 * mb), isReading = { false })
                val events = Channel<NeuralFallback>(Channel.UNLIMITED)
                val collector = launch(start = CoroutineStart.UNDISPATCHED) { racing.fallbacksFor { kokoroVoiceId() }.collect { events.send(it) } }
                val start = CompletableDeferred<Unit>()
                val racers = List(2) { async { start.await(); racing.admit(NeuralVoicePackage.KOKORO, 400 * mb) } }
                start.complete(Unit)
                racers.awaitAll()
                withTimeout(5_000) { events.receive() }
                delay(2)
                collector.cancel()
                assertNull(events.tryReceive().getOrNull(), "Round $round: one fallback was reported twice")
            }
        }
    }

    /** F: refused only because the other engine is busy: no sticky system voice, no low-memory message, and asked again when it is free. */
    @Test fun aLoadRefusedBecauseTheOtherVoiceIsInUseIsNotALowMemoryFallback() = runTest {
        registerSupertonic()
        busy = true
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        assertFalse(guard.hasFallenBack(kokoroVoiceId()), "The voice that only waited reads in the system voice for the session")
        assertFalse(guard.refusedForMemory(NeuralVoicePackage.KOKORO), "Reported as low memory")
        assertEquals(TtsVoiceFallback.OTHER_VOICE_IN_USE, guard.loadRefusal(NeuralVoicePackage.KOKORO))
        assertEquals(TtsVoiceFallback.OTHER_VOICE_IN_USE, guard.fallenBack.value[NeuralVoicePackage.KOKORO])

        busy = false
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb), "Not asked again once the other voice was free")
        assertNull(guard.fallenBack.value[NeuralVoicePackage.KOKORO])
        assertNull(guard.loadRefusal(NeuralVoicePackage.KOKORO))
    }

    @Test fun aBusyRefusalIsNoFallbackEventAndALaterMemoryRefusalStillIs() = runTest {
        registerSupertonic()
        busy = true
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        assertEquals(emptyList(), seen, "A busy refusal restarted the reader in the system voice")

        busy = false
        probe.available = 100 * mb
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        job.cancel()
        assertEquals(listOf(NeuralFallback(NeuralVoicePackage.KOKORO, TtsVoiceFallback.LOW_MEMORY)), seen)
        assertTrue(guard.hasFallenBack(kokoroVoiceId()))
    }

    /** P: a voice preview or a spoken word is in use while it synthesizes. */
    @Test fun aModelThatIsSynthesizingIsInUse() = runTest {
        registerKokoro()
        guard.synthesizing(NeuralVoicePackage.KOKORO) { guard.onPressure(Pressure.MEMORY_WARNING) }
        assertEquals(0, kokoroReleases, "A memory warning released the model in the middle of a preview")
        guard.onPressure(Pressure.MEMORY_WARNING)
        assertEquals(1, kokoroReleases)
    }

    @Test fun theOtherEngineIsNotLetGoOfWhileItSynthesizesAPreview() = runTest {
        registerKokoro()
        assertFalse(guard.synthesizing(NeuralVoicePackage.KOKORO) { guard.admitLoad(NeuralVoicePackage.SUPERTONIC, 300 * mb) })
        assertEquals(0, kokoroReleases)
    }

    @Test fun anEngineThatSynthesizesMayStillLoadItselfAndFreeAnIdleOther() = runTest {
        registerKokoro()
        assertTrue(guard.synthesizing(NeuralVoicePackage.SUPERTONIC) { guard.admitLoad(NeuralVoicePackage.SUPERTONIC, 300 * mb) })
        assertEquals(1, kokoroReleases)
    }

    /** R: two readers, two packages: a later fallback of one package never hides the other's from its reader. */
    @Test fun eachReaderSeesItsOwnPackagesFallbackAndOnlyThat() = runTest {
        probe.available = 100 * mb
        guard.admit(NeuralVoicePackage.KOKORO, 400 * mb)
        guard.admit(NeuralVoicePackage.SUPERTONIC, 300 * mb)
        val kokoroReader = mutableListOf<NeuralFallback>()
        val supertonicReader = mutableListOf<NeuralFallback>()
        val kokoroJob = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { kokoroReader += it } }
        val supertonicJob = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { supertonicVoiceId() }.collect { supertonicReader += it } }
        runCurrent()
        assertEquals(listOf(NeuralFallback(NeuralVoicePackage.KOKORO, TtsVoiceFallback.LOW_MEMORY)), kokoroReader, "Supertonic's later fallback hid Kokoro's")
        assertEquals(listOf(NeuralFallback(NeuralVoicePackage.SUPERTONIC, TtsVoiceFallback.LOW_MEMORY)), supertonicReader)

        // The restart signal is per package too: Supertonic falling back again restarts only its reader.
        guard.clearFallback(NeuralVoicePackage.SUPERTONIC)
        guard.admit(NeuralVoicePackage.SUPERTONIC, 300 * mb)
        runCurrent()
        kokoroJob.cancel()
        supertonicJob.cancel()
        assertEquals(1, kokoroReader.size)
        assertEquals(2, supertonicReader.size)
    }

    // ---- Round 6 ----

    /** (a) A paused app plays nothing and is suspended: backgrounded, the paused session's model goes; a memory warning alone keeps it. */
    @Test fun backgroundingReleasesAPausedSessionsModelButNotAPlayingOne() = runTest {
        registerKokoro()
        busy = true
        guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(0, kokoroReleases, "A playing session lost its model to backgrounding")
        paused = true
        guard.onPressure(Pressure.MEMORY_WARNING)
        assertEquals(0, kokoroReleases, "Paused in the foreground is still in use")
        guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(1, kokoroReleases, "A paused session kept 800 MB in the background")
    }

    @Test fun backgroundingKeepsAPausedSessionsModelWhilePreparingOrSynthesizing() = runTest {
        registerKokoro()
        busy = true
        paused = true
        preparing = true
        guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(0, kokoroReleases, "Released while a preparation runs")
        preparing = false
        guard.synthesizing(NeuralVoicePackage.KOKORO) {
            guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
            assertEquals(0, kokoroReleases, "Released in the middle of a synthesis")
        }
    }

    /**
     * (a, found on the simulator) Paused, the engine still synthesizes a few sentences ahead (or a short preparation runs) when the app
     * goes to the background: the model is kept for that synthesis, and must go when it ends, not stay for the whole background stay.
     */
    @Test fun aSynthesisThatEndsInTheBackgroundLetsAPausedSessionsModelGo() = runTest {
        registerKokoro()
        busy = true
        paused = true
        guard.synthesizing(NeuralVoicePackage.KOKORO) {
            guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
            assertEquals(0, kokoroReleases, "Released in the middle of a synthesis")
        }
        assertEquals(1, kokoroReleases, "The model stayed for the whole background stay after the synthesis ended")
    }

    /**
     * (a, seen on the simulator after the fix above) The paused session's next look-ahead sentence loaded the model straight back in
     * the background (4 s, +300 MB), then let it go again. In the background nothing but playing, preparing, a chapter start or the
     * reader itself may load a model; the look-ahead is opportunistic and the next Play reads it again. No notice, no fallback.
     */
    @Test fun inTheBackgroundAPausedSessionsLookAheadDoesNotLoadTheModelBack() = runTest {
        kokoroLoaded = false
        registerKokoro()
        busy = true
        paused = true
        guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
        assertFalse(guard.synthesizing(NeuralVoicePackage.KOKORO) { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) }, "Loaded back in the background")
        assertTrue(guard.fallenBack.value.isEmpty())
        assertNull(guard.loadRefusal(NeuralVoicePackage.KOKORO))
        assertTrue(guard.forReader { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) }, "The reader's own start must still load")
        guard.loadEnded(NeuralVoicePackage.KOKORO)
        guard.onForeground()
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb), "Back on screen, loads are allowed again")
    }

    @Test fun inTheBackgroundPlayingOrPreparingStillLoads() = runTest {
        kokoroLoaded = false
        registerKokoro()
        busy = true
        guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
        assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb), "Background playback could not load its model")
    }

    @Test fun backInTheForegroundASynthesisEndingKeepsTheModel() = runTest {
        registerKokoro()
        busy = true
        paused = true
        guard.synthesizing(NeuralVoicePackage.KOKORO) {
            guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
            guard.onForeground()
        }
        assertEquals(0, kokoroReleases, "Released after the app came back")
    }

    /**
     * (round 8, B) Only a start the user asks for (Play, a chapter, a sentence) asks memory again after a fallback; the fallback's own
     * restart and any other settings restart (speed, pitch) keep the system voice, whichever comes first. No marker to steal.
     */
    @Test fun aUserStartRetriesAfterAFallbackButASettingsRestartNever() = runTest {
        busy = true
        probe.available = 100 * mb
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb)) // mid-reading: the fallback
        probe.available = 1_000 * mb

        guard.readerStart(kokoroVoiceId(), isUserStart = false) { }
        assertTrue(guard.hasFallenBack(kokoroVoiceId()), "A settings restart (the fallback's own) asked memory again")
        guard.readerStart(kokoroVoiceId(), isUserStart = false) { }
        assertTrue(guard.hasFallenBack(kokoroVoiceId()), "A speed restart asked memory again")

        guard.readerStart(kokoroVoiceId(), isUserStart = true) { }
        assertFalse(guard.hasFallenBack(kokoroVoiceId()), "The next Play or chapter did not ask memory again")
    }

    /** (round 8, B) A Play or a chapter that comes before the fallback's restart (or with no restart at all, paused) retries at once. */
    @Test fun aUserStartBeforeTheFallbacksRestartRetries() = runTest {
        probe.available = 100 * mb
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        probe.available = 1_000 * mb
        guard.readerStart(kokoroVoiceId(), isUserStart = true) { }
        assertFalse(guard.hasFallenBack(kokoroVoiceId()), "The first real start took the fallback's marker and kept the system voice")
    }

    /** (round 7, 2) Playing in the background keeps the model; a pause there (lock screen, headset, a call, the sleep timer, book end) lets it go. */
    @Test fun aSessionThatPausesInTheBackgroundLetsItsModelGo() = runTest {
        registerKokoro()
        busy = true
        guard.enteredBackground(); guard.onPressure(Pressure.BACKGROUNDED)
        assertEquals(0, kokoroReleases, "Background playback lost its model")
        paused = true
        guard.onSessionIdle()
        assertEquals(1, kokoroReleases, "A session paused in the background kept its model while suspended")
    }

    @Test fun aSessionThatPausesInTheForegroundKeepsItsModel() = runTest {
        registerKokoro()
        busy = true
        paused = true
        guard.onSessionIdle()
        assertEquals(0, kokoroReleases)
    }

    /**
     * (round 8, A) The late background handler waits for the lock (a release under way) while the app comes back; once it gets the lock
     * it must neither set the background flag again nor release, or the foreground keeps refusing loads (the flag stuck on).
     */
    @Test fun aBackgroundHandlerThatGetsTheLockAfterTheAppCameBackChangesNothing() = runTest {
        val gate = CompletableDeferred<Unit>()
        guard.register(NeuralVoicePackage.SUPERTONIC, { supertonicLoaded }) { gate.await(); supertonicReleases++; supertonicLoaded = false }
        kokoroLoaded = false
        registerKokoro()
        val load = async { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) } // holds the lock, releasing Supertonic
        runCurrent()
        val epoch = guard.enteredBackground()
        val handler = launch { guard.onBackgrounded(epoch) }
        runCurrent() // the handler is past its first look and waits for the lock
        guard.onForeground()
        kokoroLoaded = true // its load is done by the time the handler looks
        gate.complete(Unit)
        assertTrue(load.await())
        runCurrent()
        handler.join()
        kokoroLoaded = true
        guard.loadEnded(NeuralVoicePackage.KOKORO)
        assertEquals(0, kokoroReleases, "Released after the app came back")
        kokoroLoaded = false
        guard.synthesizing(NeuralVoicePackage.KOKORO) {
            assertTrue(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb), "The background flag stuck on in the foreground: the load was refused")
        }
    }

    @Test fun aSessionIdleCheckThatGetsTheLockAfterTheAppCameBackReleasesNothing() = runTest {
        val gate = CompletableDeferred<Unit>()
        supertonicLoaded = true
        guard.register(NeuralVoicePackage.SUPERTONIC, { supertonicLoaded }) { gate.await(); supertonicReleases++; supertonicLoaded = false }
        kokoroLoaded = false
        registerKokoro()
        busy = true
        paused = true
        guard.enteredBackground()
        val load = async { guard.forReader { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) } } // the lock, held
        runCurrent()
        val idle = launch { guard.onSessionIdle() }
        runCurrent()
        guard.onForeground()
        kokoroLoaded = true
        gate.complete(Unit)
        load.await()
        kokoroLoaded = true
        guard.loadEnded(NeuralVoicePackage.KOKORO)
        idle.join()
        assertEquals(0, kokoroReleases, "A paused session's model was let go after the app came back")
    }

    /** (round 7, 3) The background flag is set at once by the observer; a late handler of a round trip already over must not set it again. */
    @Test fun aFastBackgroundForegroundRoundTripDoesNotLeaveTheAppBackgrounded() = runTest {
        registerKokoro()
        busy = true
        paused = true
        val epoch = guard.enteredBackground()
        guard.onForeground()
        guard.onBackgrounded(epoch) // the launched handler runs after the app came back
        assertEquals(0, kokoroReleases, "Released after the app came back")
        guard.synthesizing(NeuralVoicePackage.KOKORO) { }
        assertEquals(0, kokoroReleases, "The app is still treated as in the background")
    }

    /** (e) Busy only: the chosen voice reads in the system voice for now, and goes back once the other voice is free. */
    @Test fun aBusyRefusalReadsTheSystemVoiceUntilTheOtherVoiceIsFree() = runTest {
        registerSupertonic()
        busy = true
        preparing = true
        guard.readerChose(kokoroVoiceId())
        assertFalse(guard.forReader { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) })
        assertTrue(guard.readsSystemVoice(kokoroVoiceId()), "The start would fail instead of reading on in the system voice")
        assertFalse(guard.hasFallenBack(kokoroVoiceId()), "Busy is not a sticky fallback")
        preparing = false
        assertTrue(guard.otherVoiceFreed(kokoroVoiceId()), "The reader was not told to go back to its voice")
        assertFalse(guard.readsSystemVoice(kokoroVoiceId()))
        assertFalse(guard.otherVoiceFreed(kokoroVoiceId()), "Nothing to go back to a second time")
    }

    /** QA-BUG-0287: refused because the other voice was loading (not preparing), the chosen voice goes back to its own once that load ends. */
    @Test fun aRefusalWhileTheOtherVoiceLoadsEndsWhenThatLoadEnds() = runTest {
        registerSupertonic()
        supertonicLoaded = false
        assertEquals(NeuralMemoryGuard.Admission.LOAD, guard.acquire(NeuralVoicePackage.SUPERTONIC, 400 * mb))
        guard.readerChose(kokoroVoiceId())
        assertFalse(guard.forReader { guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb) })
        assertTrue(guard.readsSystemVoice(kokoroVoiceId()))
        val moments = mutableListOf<Unit>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            guard.otherVoiceFreeMoments(kotlinx.coroutines.flow.MutableStateFlow(false)).collect { moments += it }
        }
        moments.clear() // a preparation that was never running is no moment to act on
        guard.loadEnded(NeuralVoicePackage.SUPERTONIC)
        runCurrent()
        job.cancel()
        assertEquals(1, moments.size, "The end of the other voice's load did not let the reader go back to its voice")
        assertTrue(guard.otherVoiceFreed(kokoroVoiceId()))
    }

    /** (f) A refusal of a voice the reader has left (a cancelled prefetch, a preview) leaves no notice and no fallback. */
    @Test fun onlyTheChosenVoiceGetsANoticeOrAFallback() = runTest {
        registerSupertonic()
        busy = true
        guard.readerChose(supertonicVoiceId())
        val seen = mutableListOf<NeuralFallback>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { guard.fallbacksFor { kokoroVoiceId() }.collect { seen += it } }
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        assertNull(guard.fallenBack.value[NeuralVoicePackage.KOKORO], "A voice the reader left got a busy notice")
        assertEquals(TtsVoiceFallback.OTHER_VOICE_IN_USE, guard.loadRefusal(NeuralVoicePackage.KOKORO), "The prepare outcome is still told")
        busy = false
        probe.available = 100 * mb
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        assertFalse(guard.hasFallenBack(kokoroVoiceId()), "A voice the reader left got a sticky fallback")
        assertEquals(emptyList(), seen)
        guard.readerChose(kokoroVoiceId())
        assertFalse(guard.admitLoad(NeuralVoicePackage.KOKORO, 400 * mb))
        runCurrent()
        job.cancel()
        assertTrue(guard.hasFallenBack(kokoroVoiceId()))
        assertEquals(1, seen.size)
    }

    private fun kokoroVoiceId() = KOKORO_VOICES.first().id
    private fun supertonicVoiceId() = SUPERTONIC_VOICES.first().id
}
