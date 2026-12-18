package com.retro99.reader.ui.tts

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * RA-26: after Stop or Clear on the preparing queue, the charging job (refreshAutomaticQueue
 * and the automatic slice ask [TtsAutomaticStopHold.holds]) adds and starts nothing until a
 * check sees the phone unplugged, it restarts, or 12 hours pass.
 */
class TtsAutomaticStopHoldTest {
    private val directory = createTestDirectory("stop-hold")
    private val file = directory / "automatic-stop"
    private var now = 1_000_000L
    private var charge: TtsChargeMark? = TtsChargeMark(sinceBootMs = 50_000, plugged = true)

    private fun hold() = TtsAutomaticStopHold(file, { charge }, { now })

    @AfterTest
    fun cleanUp() = directory.deleteTestTree()

    @Test
    fun `a hold made at 100 percent survives the level drifting to 96 while plugged and ends when a check sees the phone unplugged`() {
        val hold = hold()
        assertFalse(hold.holds(), "nothing stopped yet")

        hold.stop()
        // Full on the charger: the level drifts down to 96% before topping up again. The
        // job runs again every few minutes all night.
        for (step in 1..40) {
            now += 15 * 60_000L / 2
            charge = TtsChargeMark(50_000 + step * 450_000L, plugged = true)
            assertTrue(hold.holds(), "held at step $step of the same charge")
        }
        // The app was killed and started again by the next slice: the stop survives.
        assertTrue(hold().holds(), "held after a process restart in the same charge")

        // The next check (a slice, or the queue starting with the app) sees no charger.
        charge = TtsChargeMark(sinceBootMs = 20_000_000, plugged = false)
        assertFalse(hold().holds(), "unplugged ends the hold")
        charge = TtsChargeMark(sinceBootMs = 20_100_000, plugged = true)
        assertFalse(hold().holds(), "and it stays ended on the next plug-in")
    }

    @Test
    fun `a hold ends at 12 hours even on the charger`() {
        val hold = hold()
        hold.stop()
        now += TtsAutomaticStopHold.HOLD_CAP_MS - 1
        charge = TtsChargeMark(sinceBootMs = 50_000 + TtsAutomaticStopHold.HOLD_CAP_MS - 1, plugged = true)
        assertTrue(hold.holds())
        now += 1
        assertFalse(hold.holds())
        assertTrue(TtsAutomaticStopHold.HOLD_CAP_MS == 12 * 60 * 60 * 1_000L, "the cap is 12 hours")
    }

    @Test
    fun `an unplug seen by the app or a restart of the phone a hand start or the switch end the hold`() {
        val hold = hold()
        hold.stop()
        hold.release() // Android's unplug broadcast, Prepare by hand, or the switch off and on
        assertFalse(hold.holds())
        assertFalse(hold().holds(), "released for a new process too")

        hold.stop()
        charge = TtsChargeMark(sinceBootMs = 1_000, plugged = true) // the phone restarted
        assertFalse(hold().holds())
    }

    @Test
    fun `a platform that cannot read the charge holds until the cap`() {
        charge = null
        val hold = TtsAutomaticStopHold(null, { charge }, { now })
        hold.stop()
        now += TtsAutomaticStopHold.HOLD_CAP_MS - 1
        assertTrue(hold.holds())
        now += 1
        assertFalse(hold.holds())
    }
}
