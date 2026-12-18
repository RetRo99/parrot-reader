package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.reader.ui.navigator.endpointFailureReason
import com.retro99.reader.ui.navigator.forVoice
import com.retro99.reader.ui.navigator.isSpeechServerFailure
import com.retro99.reader.ui.navigator.endpointFailureReason
import com.retro99.reader.ui.navigator.forVoice
import com.retro99.reader.ui.navigator.isSpeechServerFailure
import kotlin.test.Test
import kotlin.test.assertEquals

class EndpointFailureReasonTest {
    @Test
    fun `each failure of the speech server becomes one of five plain reasons`() {
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, SpeechFailure.UNAUTHORIZED.endpointFailureReason())
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_TIMEOUT, SpeechFailure.TIMEOUT.endpointFailureReason())
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY, SpeechFailure.LOCAL_NETWORK_ONLY.endpointFailureReason())
        for (unreachable in listOf(SpeechFailure.NETWORK, SpeechFailure.INSECURE, SpeechFailure.NOT_FOUND)) {
            assertEquals(TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE, unreachable.endpointFailureReason(), unreachable.name)
        }
        for (other in listOf(SpeechFailure.REFUSED, SpeechFailure.SERVER, SpeechFailure.RATE_LIMITED, SpeechFailure.BAD_AUDIO,
            SpeechFailure.NOT_CONFIGURED, SpeechFailure.NOTICE_NEEDED)) {
            assertEquals(TtsPlaybackFailureReason.ENDPOINT_FAILED, other.endpointFailureReason(), other.name)
        }
    }

    @Test
    fun `a failure of any other voice stays a plain synthesis failure`() {
        assertEquals(TtsPlaybackFailureReason.SYNTHESIS_FAILED, synthesisFailureReason("kokoro:heart", SpeechFailure.UNAUTHORIZED))
        assertEquals(TtsPlaybackFailureReason.SYNTHESIS_FAILED, synthesisFailureReason(null, SpeechFailure.TIMEOUT))
        assertEquals(TtsPlaybackFailureReason.SYNTHESIS_FAILED, synthesisFailureReason(ENDPOINT_VOICE_ID, null))
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_TIMEOUT, synthesisFailureReason(ENDPOINT_VOICE_ID, SpeechFailure.TIMEOUT))
    }

    @Test
    fun `only the speech server's five reasons are shown in place on the listening sheet`() {
        val shown = TtsPlaybackFailureReason.entries.filter { it.isSpeechServerFailure }
        assertEquals(
            setOf(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE,
                TtsPlaybackFailureReason.ENDPOINT_TIMEOUT, TtsPlaybackFailureReason.ENDPOINT_FAILED, TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY),
            shown.toSet(),
        )
        assertEquals(false, (null as TtsPlaybackFailureReason?).isSpeechServerFailure)
    }

    @Test
    fun `a start that did not sound in time on the speech server's voice is the server being too slow`() {
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_TIMEOUT, TtsPlaybackFailureReason.START_TIMEOUT.forVoice(ENDPOINT_VOICE_ID))
        assertEquals(TtsPlaybackFailureReason.START_TIMEOUT, TtsPlaybackFailureReason.START_TIMEOUT.forVoice("kokoro:heart"))
        assertEquals(TtsPlaybackFailureReason.START_TIMEOUT, TtsPlaybackFailureReason.START_TIMEOUT.forVoice(null))
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED.forVoice(ENDPOINT_VOICE_ID))
        assertEquals(TtsPlaybackFailureReason.PLAYER_ERROR, TtsPlaybackFailureReason.PLAYER_ERROR.forVoice(ENDPOINT_VOICE_ID))
    }
}
