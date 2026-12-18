package com.retro99.settings.ui.kosync

import androidx.compose.runtime.Composable
import com.retro99.base.ui.testing.Shot
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncProblem
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val SAVED = KosyncAccount(
    serverId = "kosync-1", address = "https://sync.example.com", username = "rok", autoSync = true,
    lastExchangeAt = null, trouble = null,
)

/** The KOReader sync screen in the states a person meets, at the repo's five window sizes. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class KosyncSettingsScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    private fun screen(state: KosyncSettingsViewState, web: Boolean = false): @Composable () -> Unit = {
        KosyncSettingsContent(state = state, web = web, nowMillis = 1_000_000L, onIntent = {}, onBack = {}, connectorUrl = null)
    }

    /** First visit: no default address, the hint, the formats note. */
    @Test
    fun form() = shot.capture("KosyncForm", content = screen(KosyncSettingsViewState(loaded = true)))

    /** A wrong login on a server that answers: the problem, and Create account offered. */
    @Test
    fun formProblem() = shot.capture(
        "KosyncFormProblem",
        content = screen(
            KosyncSettingsViewState(
                loaded = true, address = "http://192.168.1.5:17200", username = "rok", password = "correct horse",
                problem = KosyncProblem.WrongLogin, serverAnswered = true,
            ),
        ),
    )

    /** Signed in and fine. */
    @Test
    fun connected() = shot.capture(
        "KosyncConnected",
        content = screen(KosyncSettingsViewState(loaded = true, account = SAVED.copy(lastExchangeAt = 700_000L), connection = KosyncConnection.Ok)),
    )

    /** The server answers 522: the problem on the card, and no Sign in again (the login is not what is wrong). */
    @Test
    fun connectedTrouble() = shot.capture(
        "KosyncConnectedTrouble",
        content = screen(
            KosyncSettingsViewState(
                loaded = true, account = SAVED, connection = KosyncConnection.Problem(KosyncProblem.NotAnswering(522)),
            ),
        ),
    )

    /** The saved login was refused (found by the live check): the problem and Sign in again. */
    @Test
    fun connectedRefused() = shot.capture(
        "KosyncConnectedRefused",
        content = screen(
            KosyncSettingsViewState(
                loaded = true, account = SAVED.copy(trouble = KosyncProblem.SavedLoginRefused),
                connection = KosyncConnection.Problem(KosyncProblem.SavedLoginRefused),
            ),
        ),
    )
}
