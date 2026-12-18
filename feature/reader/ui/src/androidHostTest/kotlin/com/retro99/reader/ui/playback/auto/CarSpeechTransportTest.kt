package com.retro99.reader.ui.playback.auto

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class CarSpeechTransportTest {
    @Test fun `a car Pause while the text opens suppresses the delayed Play and the next Play resumes`() = runTest {
        val speech = mockk<CarReadAloudSession>(relaxed = true)
        coEvery { speech.play() } returns true
        val car = CarSpeechTransport(backgroundScope) { error("unexpected speech failure") }
        assertFalse(car.request(true))
        car.select("tts:local:first")
        assertTrue(car.request(true))
        assertTrue(car.request(false))
        car.attach("tts:local:first", speech)
        runCurrent()
        coVerify(exactly = 0) { speech.play() }
        car.request(true)
        runCurrent()
        coVerify(exactly = 1) { speech.play() }
        car.request(false)
        verify(exactly = 1) { speech.pause() }
    }

    @Test fun `changing car books or stopping drops the old request and closes a late publication`() = runTest {
        val first = mockk<CarReadAloudSession>(relaxed = true)
        val next = mockk<CarReadAloudSession>(relaxed = true)
        val car = CarSpeechTransport(backgroundScope) { error("unexpected speech failure") }
        car.select("one")
        car.request(true)
        car.select("two")
        car.attach("one", first)
        car.attach("two", next)
        runCurrent()
        coVerify(exactly = 0) { first.play() }
        coVerify(exactly = 0) { next.play() }
        verify(exactly = 1) { first.close() }
        car.close()
        verify(exactly = 1) { next.close() }
        assertFalse(car.request(true))
    }
}
