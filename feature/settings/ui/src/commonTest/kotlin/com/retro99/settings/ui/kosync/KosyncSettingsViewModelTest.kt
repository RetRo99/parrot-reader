package com.retro99.settings.ui.kosync

import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncOutcome
import com.retro99.server.api.KosyncProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class KosyncSettingsViewModelTest {

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val accounts = FakeAccounts()
    private fun viewModel() = KosyncSettingsViewModel(accounts)
    private fun KosyncSettingsViewModel.state() = viewState.value

    private fun KosyncSettingsViewModel.type(address: String = "https://sync.example.com", user: String = "rok", pass: String = "correct horse") {
        onIntent(KosyncSettingsIntent.OnAddressChanged(address))
        onIntent(KosyncSettingsIntent.OnUsernameChanged(user))
        onIntent(KosyncSettingsIntent.OnPasswordChanged(pass))
    }

    private fun refusedSettingsViewModel(): KosyncSettingsViewModel {
        val settings = com.retro99.preferences.testing.InMemoryPreferences().apply { failWrites = true }
        val refusing = object : com.retro99.server.api.KosyncAccounts by accounts {
            private fun put() = settings.putString(com.retro99.preferences.api.PreferencesKey.RegisteredServers, "servers")
            override suspend fun setAutoSync(on: Boolean) = put()
            override suspend fun setAccess(headers: List<com.retro99.server.api.ServerHeader>, localAddress: String?) = put()
        }
        accounts.account.value = account()
        return KosyncSettingsViewModel(refusing)
    }

    @Test
    fun `refused auto sync write shows a problem and keeps the saved account`() = runTest {
        val vm = refusedSettingsViewModel()
        vm.onIntent(KosyncSettingsIntent.OnAutoSyncToggled(false))
        assertIsOtherProblem(vm)
        assertTrue(vm.state().account!!.autoSync)
    }

    @Test
    fun `refused access write shows a problem and ends the operation`() = runTest {
        val vm = refusedSettingsViewModel()
        vm.onIntent(KosyncSettingsIntent.OnSaveAccess(emptyList(), "https://local.example"))
        assertIsOtherProblem(vm)
    }

    @Test
    fun `a refused write is reported as a refused write`() = runTest {
        val vm = refusedSettingsViewModel()
        vm.onIntent(KosyncSettingsIntent.OnAutoSyncToggled(false))
        assertTrue((vm.state().problem as KosyncProblem.Other).text.startsWith("could not save the setting"))
    }

    @Test
    fun `any other failure while saving a setting shows a problem and does not crash`() = runTest {
        accounts.account.value = account()
        val broken = object : com.retro99.server.api.KosyncAccounts by accounts {
            override suspend fun setAutoSync(on: Boolean) = throw IllegalArgumentException("not storage")
        }
        val vm = KosyncSettingsViewModel(broken)
        vm.onIntent(KosyncSettingsIntent.OnAutoSyncToggled(false))
        assertEquals(KosyncProblem.Other("not storage"), vm.state().problem)
        assertNull(vm.state().action)
    }

    @Test
    fun `a cancelled save is not reported as a problem`() = runTest {
        accounts.account.value = account()
        val cancelled = object : com.retro99.server.api.KosyncAccounts by accounts {
            override suspend fun setAutoSync(on: Boolean) = throw kotlinx.coroutines.CancellationException("closed")
        }
        val vm = KosyncSettingsViewModel(cancelled)
        vm.onIntent(KosyncSettingsIntent.OnAutoSyncToggled(false))
        assertNull(vm.state().problem)
    }

    private fun assertIsOtherProblem(vm: KosyncSettingsViewModel) {
        assertTrue(vm.state().problem is KosyncProblem.Other)
        assertNull(vm.state().action)
    }

    // ---- the form at rest ------------------------------------------------------------------------

    @Test
    fun `the screen starts empty with no default address and no create account`() {
        val state = viewModel().state()

        assertTrue(state.loaded)
        assertNull(state.account)
        assertEquals("", state.address)
        assertEquals("", state.username)
        assertEquals("", state.password)
        assertNull(state.problem)
        assertNull(state.action)
        assertFalse(state.canCreateAccount)
        assertFalse(state.insecure)
    }

    @Test
    fun `typing fills the fields and clears the error of that field and the problem`() {
        val viewModel = viewModel()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        assertEquals(KosyncFieldError.Required, viewModel.state().addressError)
        assertEquals(KosyncFieldError.Required, viewModel.state().usernameError)
        assertEquals(KosyncFieldError.Required, viewModel.state().passwordError)

        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("https://sync.example.com"))
        assertNull(viewModel.state().addressError)
        assertEquals(KosyncFieldError.Required, viewModel.state().usernameError)
        viewModel.onIntent(KosyncSettingsIntent.OnUsernameChanged("rok"))
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("pw"))

        assertEquals("https://sync.example.com", viewModel.state().address)
        assertEquals("rok", viewModel.state().username)
        assertEquals("pw", viewModel.state().password)
        assertNull(viewModel.state().usernameError)
        assertNull(viewModel.state().passwordError)
    }

    @Test
    fun `sign in with nothing typed asks nobody and marks the three fields`() {
        val viewModel = viewModel()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertTrue(accounts.calls.isEmpty())
        assertNull(viewModel.state().action)
    }

    @Test
    fun `an address that is not an address is marked and asks nobody`() {
        val viewModel = viewModel()
        viewModel.type(address = "two words")

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertEquals(KosyncFieldError.BadAddress, viewModel.state().addressError)
        assertTrue(accounts.calls.isEmpty())
    }

    @Test
    fun `a plain http address gets a note and an https one does not`() {
        val viewModel = viewModel()

        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("http://192.168.1.5:17200"))
        assertTrue(viewModel.state().insecure)
        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("https://sync.example.com"))
        assertFalse(viewModel.state().insecure)
    }

    @Test
    fun `the password never shows in the state's text`() {
        val viewModel = viewModel()
        viewModel.type(pass = "correct horse")

        assertFalse(viewModel.state().toString().contains("correct horse"))
    }

    // ---- sign in ---------------------------------------------------------------------------------------

    @Test
    fun `sign in sends what was typed`() {
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertEquals(listOf("signIn https://sync.example.com rok correct horse"), accounts.calls.take(1))
    }

    @Test
    fun `a sign in that works shows the account clears the password and checks the connection once`() {
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        val state = viewModel.state()
        assertEquals("rok", state.account?.username)
        assertEquals("", state.password)
        assertNull(state.problem)
        assertNull(state.action)
        assertEquals(1, accounts.calls.count { it == "check" })
        assertEquals(KosyncConnection.Ok, state.connection)
    }

    @Test
    fun `a wrong login shows the problem keeps the typing and offers create account`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        val state = viewModel.state()
        assertEquals(KosyncProblem.WrongLogin, state.problem)
        assertEquals("correct horse", state.password)
        assertEquals("rok", state.username)
        assertNull(state.account)
        assertTrue(state.serverAnswered)
        assertTrue(state.canCreateAccount)
    }

    @Test
    fun `each problem of a sign in shows as itself and the server counts as answering only when it did`() {
        val answered = setOf(KosyncProblem.WrongLogin, KosyncProblem.UserTaken, KosyncProblem.RegistrationClosed)
        val problems = listOf(
            KosyncProblem.WrongLogin, KosyncProblem.UserTaken, KosyncProblem.RegistrationClosed, KosyncProblem.NotAnswering(522),
            KosyncProblem.NotAnswering(null), KosyncProblem.Unreachable, KosyncProblem.NotKosync, KosyncProblem.Moved("https://new.example.com"),
            KosyncProblem.ServerError(500), KosyncProblem.Refused,
        )
        for (problem in problems) {
            accounts.signedIn = KosyncOutcome.Failed(problem)
            val viewModel = viewModel()
            viewModel.type()

            viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

            assertEquals(problem, viewModel.state().problem, "$problem")
            assertEquals(problem in answered, viewModel.state().serverAnswered, "$problem answered")
        }
    }

    @Test
    fun `a second tap while signing in is ignored`() = runTest {
        accounts.gate = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        assertEquals(KosyncAction.SigningIn, viewModel.state().action)
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)
        accounts.gate!!.complete(Unit)

        assertEquals(1, accounts.calls.count { it.startsWith("signIn") })
        assertEquals(0, accounts.calls.count { it.startsWith("create") })
        assertNull(viewModel.state().action)
    }

    // ---- create account ------------------------------------------------------------------------------------

    @Test
    fun `create account is offered only after the server answered and changing the address takes it back`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        val viewModel = viewModel()
        viewModel.type()
        assertFalse(viewModel.state().canCreateAccount)

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        assertTrue(viewModel.state().canCreateAccount)

        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("https://other.example.com"))
        assertFalse(viewModel.state().canCreateAccount)
        assertNull(viewModel.state().problem)
    }

    @Test
    fun `create account sends what was typed and ends as a signed in account`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        val viewModel = viewModel()
        viewModel.type()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))

        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnCreateConfirmed)

        assertTrue("create https://sync.example.com rok correct horse" in accounts.calls)
        assertEquals("rok", viewModel.state().account?.username)
        assertEquals("", viewModel.state().password)
        assertNull(viewModel.state().problem)
    }

    @Test
    fun `create account with a taken name says so and still offers sign in`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        accounts.created = KosyncOutcome.Failed(KosyncProblem.UserTaken)
        val viewModel = viewModel()
        viewModel.type()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))

        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnCreateConfirmed)

        assertEquals(KosyncProblem.UserTaken, viewModel.state().problem)
        assertNull(viewModel.state().account)
        assertEquals("correct horse", viewModel.state().password)
    }

    @Test
    fun `a server closed to new users says so and stops offering create account`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        accounts.created = KosyncOutcome.Failed(KosyncProblem.RegistrationClosed)
        val viewModel = viewModel()
        viewModel.type()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))

        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnCreateConfirmed)

        assertEquals(KosyncProblem.RegistrationClosed, viewModel.state().problem)
        assertFalse(viewModel.state().canCreateAccount)
    }

    @Test
    fun `create account with a field empty asks nobody`() {
        val viewModel = viewModel()
        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("https://sync.example.com"))

        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)

        assertEquals(KosyncFieldError.Required, viewModel.state().usernameError)
        assertTrue(accounts.calls.none { it.startsWith("create") })
    }

    // ---- the account ------------------------------------------------------------------------------------------

    @Test
    fun `an account that is already there is shown and its connection checked`() {
        accounts.account.value = account()

        val viewModel = viewModel()

        assertEquals("rok", viewModel.state().account?.username)
        assertEquals(KosyncConnection.Ok, viewModel.state().connection)
        assertEquals(listOf("check"), accounts.calls)
    }

    @Test
    fun `a server that is stopped shows as a problem on the account`() {
        accounts.account.value = account()
        accounts.checked = KosyncOutcome.Failed(KosyncProblem.Unreachable)

        val viewModel = viewModel()

        assertEquals(KosyncConnection.Problem(KosyncProblem.Unreachable), viewModel.state().connection)
    }

    @Test
    fun `check connection runs again on a tap and shows checking while it runs`() {
        accounts.account.value = account()
        val viewModel = viewModel()
        accounts.checked = KosyncOutcome.Failed(KosyncProblem.NotAnswering(522))

        viewModel.onIntent(KosyncSettingsIntent.OnCheckConnectionClicked)

        assertEquals(KosyncConnection.Problem(KosyncProblem.NotAnswering(522)), viewModel.state().connection)
        assertEquals(2, accounts.calls.count { it == "check" })
    }

    @Test
    fun `auto sync is switched through the service`() {
        accounts.account.value = account()
        val viewModel = viewModel()

        viewModel.onIntent(KosyncSettingsIntent.OnAutoSyncToggled(false))
        assertFalse(viewModel.state().account!!.autoSync)
        viewModel.onIntent(KosyncSettingsIntent.OnAutoSyncToggled(true))
        assertTrue(viewModel.state().account!!.autoSync)

        assertEquals(listOf("autoSync false", "autoSync true"), accounts.calls.filter { it.startsWith("autoSync") })
    }

    @Test
    fun `a refused saved login offers sign in again with the same address and name`() {
        accounts.account.value = account(trouble = KosyncProblem.SavedLoginRefused)
        val viewModel = viewModel()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInAgainClicked)
        assertTrue(viewModel.state().signingInAgain)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("new password"))
        accounts.account.value = account()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertTrue("signIn https://sync.example.com rok new password" in accounts.calls)
        assertFalse(viewModel.state().signingInAgain)
        assertEquals("", viewModel.state().password)
    }

    @Test
    fun `sign in again with a wrong password stays open with the problem`() {
        accounts.account.value = account(trouble = KosyncProblem.SavedLoginRefused)
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        val viewModel = viewModel()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInAgainClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("wrong"))

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertTrue(viewModel.state().signingInAgain)
        assertEquals(KosyncProblem.WrongLogin, viewModel.state().problem)
        assertEquals("wrong", viewModel.state().password)
        assertEquals("rok", viewModel.state().account?.username)
    }


    @Test
    fun `a saved login the live check finds refused also offers sign in again`() {
        accounts.account.value = account()
        accounts.checked = KosyncOutcome.Failed(KosyncProblem.SavedLoginRefused)

        val viewModel = viewModel()

        assertEquals(KosyncConnection.Problem(KosyncProblem.SavedLoginRefused), viewModel.state().connection)
        assertTrue(viewModel.state().offersSignInAgain)
    }

    private fun shown(trouble: KosyncProblem?, connection: KosyncConnection, signingInAgain: Boolean = false) =
        KosyncSettingsViewState(loaded = true, account = account(trouble = trouble), connection = connection, signingInAgain = signingInAgain)

    @Test
    fun `before a live check has finished the sync run decides whether to sign in again`() {
        assertTrue(shown(KosyncProblem.SavedLoginRefused, KosyncConnection.Unknown).offersSignInAgain)
        assertTrue(shown(KosyncProblem.SavedLoginRefused, KosyncConnection.Checking).offersSignInAgain)
        assertFalse(shown(null, KosyncConnection.Unknown).offersSignInAgain)
        assertFalse(shown(KosyncProblem.Unreachable, KosyncConnection.Checking).offersSignInAgain)
    }

    @Test
    fun `once a live check has finished it decides and a stale refusal from the last sync is not shown`() {
        val ok = shown(KosyncProblem.SavedLoginRefused, KosyncConnection.Ok)
        val down = shown(KosyncProblem.SavedLoginRefused, KosyncConnection.Problem(KosyncProblem.NotAnswering(522)))
        val refused = shown(null, KosyncConnection.Problem(KosyncProblem.SavedLoginRefused))

        assertFalse(ok.offersSignInAgain)
        assertNull(ok.troubleShown)
        assertFalse(down.offersSignInAgain)
        assertNull(down.troubleShown)
        assertTrue(refused.offersSignInAgain)
    }

    @Test
    fun `a sync trouble the live check cannot see stays shown`() {
        val state = shown(KosyncProblem.ServerError(500), KosyncConnection.Ok)

        assertEquals(KosyncProblem.ServerError(500), state.troubleShown)
        assertFalse(state.offersSignInAgain)
    }

    @Test
    fun `signing in again already open stays offered whatever the checks say`() {
        assertTrue(shown(null, KosyncConnection.Ok, signingInAgain = true).offersSignInAgain)
    }

    @Test
    fun `a stale refusal on screen is cleared by the live check that follows`() {
        accounts.account.value = account(trouble = KosyncProblem.SavedLoginRefused)

        val viewModel = viewModel()

        assertFalse(viewModel.state().offersSignInAgain)
    }

    @Test
    fun `sign in again can be cancelled`() {
        accounts.account.value = account(trouble = KosyncProblem.SavedLoginRefused)
        val viewModel = viewModel()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInAgainClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("x"))

        viewModel.onIntent(KosyncSettingsIntent.OnSignInAgainCancelled)

        assertFalse(viewModel.state().signingInAgain)
        assertEquals("", viewModel.state().password)
    }

    // ---- remove ---------------------------------------------------------------------------------------------------

    @Test
    fun `remove asks first and a no changes nothing`() {
        accounts.account.value = account()
        val viewModel = viewModel()

        viewModel.onIntent(KosyncSettingsIntent.OnRemoveClicked)
        assertTrue(viewModel.state().confirmRemove)
        viewModel.onIntent(KosyncSettingsIntent.OnRemoveDismissed)

        assertFalse(viewModel.state().confirmRemove)
        assertTrue(accounts.calls.none { it == "remove" })
        assertEquals("rok", viewModel.state().account?.username)
    }

    @Test
    fun `remove confirmed takes the account away and leaves an empty form`() {
        accounts.account.value = account()
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnRemoveClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnRemoveConfirmed)

        val state = viewModel.state()
        assertEquals(1, accounts.calls.count { it == "remove" })
        assertNull(state.account)
        assertFalse(state.confirmRemove)
        assertEquals("", state.address)
        assertEquals("", state.username)
        assertEquals("", state.password)
        assertNull(state.problem)
        assertEquals(KosyncConnection.Unknown, state.connection)
    }

    @Test
    fun `an account removed somewhere else also empties the form`() {
        accounts.account.value = account()
        val viewModel = viewModel()

        accounts.account.value = null

        assertNull(viewModel.state().account)
        assertEquals(KosyncConnection.Unknown, viewModel.state().connection)
    }

    // ---- the web ---------------------------------------------------------------------------------------------------------

    @Test
    fun `only a no connection problem in a browser is the connector's`() {
        assertTrue(needsConnector(KosyncProblem.Unreachable, web = true))
        assertFalse(needsConnector(KosyncProblem.Unreachable, web = false))
        assertFalse(needsConnector(KosyncProblem.NotAnswering(522), web = true))
        assertFalse(needsConnector(KosyncProblem.NotKosync, web = true))
        assertFalse(needsConnector(KosyncProblem.WrongLogin, web = true))
        assertFalse(needsConnector(null, web = true))
    }

    // R8: with Parrot Connector installed a server that does not answer is down, not blocked: only the plain problem text.
    @Test
    fun `a browser with the connector installed is not told to get it`() {
        assertFalse(needsConnector(KosyncProblem.Unreachable, web = true, connectorInstalled = true))
        assertTrue(needsConnector(KosyncProblem.Unreachable, web = true, connectorInstalled = false))
    }

    // ---- the Settings row --------------------------------------------------------------------------------------------------

    @Test
    fun `the settings row says not connected on and off and needs attention`() {
        assertEquals(KosyncRowStatus.NotConnected, kosyncRowStatus(null))
        assertEquals(KosyncRowStatus.On, kosyncRowStatus(account()))
        assertEquals(KosyncRowStatus.Off, kosyncRowStatus(account(autoSync = false)))
        assertEquals(KosyncRowStatus.NeedsAttention, kosyncRowStatus(account(trouble = KosyncProblem.Unreachable)))
        assertEquals(KosyncRowStatus.NeedsAttention, kosyncRowStatus(account(trouble = KosyncProblem.SavedLoginRefused)))
    }

    // ---- the password does not stay in the state ---------------------------------------------------------------

    @Test
    fun `a sign in whose check failed stays signed out shows the reason and keeps the password`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.Unreachable)
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertNull(viewModel.state().account)
        assertEquals(KosyncProblem.Unreachable, viewModel.state().problem)
        assertEquals("correct horse", viewModel.state().password)
        assertEquals("rok", viewModel.state().username)
    }

    @Test
    fun `a sign in whose check passed signs in`() {
        val viewModel = viewModel()
        viewModel.type()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertEquals("rok", viewModel.state().account?.username)
        assertNull(viewModel.state().problem)
    }

    @Test
    fun `the sign in button is disabled until address name and password are typed and while busy`() {
        assertFalse(KosyncSettingsViewState().canSignIn)
        assertFalse(KosyncSettingsViewState(address = "a.b", username = "rok").canSignIn)
        assertFalse(KosyncSettingsViewState(address = "a.b", password = "x").canSignIn)
        assertFalse(KosyncSettingsViewState(username = "rok", password = "x").canSignIn)
        assertTrue(KosyncSettingsViewState(address = "a.b", username = "rok", password = "x").canSignIn)
        assertFalse(KosyncSettingsViewState(address = "a.b", username = "rok", password = "x", action = KosyncAction.SigningIn).canSignIn)
    }

    @Test
    fun `a problem is shown under the field it is about`() {
        assertEquals(KosyncFormField.Address, kosyncProblemField(KosyncProblem.Unreachable))
        assertEquals(KosyncFormField.Address, kosyncProblemField(KosyncProblem.NotKosync))
        assertEquals(KosyncFormField.Address, kosyncProblemField(KosyncProblem.NotAnswering(522)))
        assertEquals(KosyncFormField.Password, kosyncProblemField(KosyncProblem.WrongLogin))
        assertEquals(KosyncFormField.Username, kosyncProblemField(KosyncProblem.UserTaken))
    }

    @Test
    fun `the password is not cleared by a click that sent nothing`() {
        val viewModel = viewModel()
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("kept"))

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertEquals("kept", viewModel.state().password)
    }

    // ---- create account asks first ---------------------------------------------------------------------------------

    private fun KosyncSettingsViewModel.answeredAndTyped() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        type()
        onIntent(KosyncSettingsIntent.OnSignInClicked)
        onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))
    }

    @Test
    fun `create account asks first and names the server it would register on`() {
        val viewModel = viewModel()
        viewModel.answeredAndTyped()

        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)

        assertTrue(viewModel.state().confirmCreate)
        assertEquals("https://sync.example.com", viewModel.state().createAddress)
        assertTrue(accounts.calls.none { it.startsWith("create") })
    }

    @Test
    fun `the question names the server as it will be used`() {
        val viewModel = viewModel()
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        viewModel.type(address = "  sync.koreader.rocks/ ")
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("pw"))

        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)

        assertEquals("https://sync.koreader.rocks", viewModel.state().createAddress)
    }

    @Test
    fun `saying no to the question registers nothing and changes nothing else`() {
        val viewModel = viewModel()
        viewModel.answeredAndTyped()
        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)

        viewModel.onIntent(KosyncSettingsIntent.OnCreateDismissed)

        assertFalse(viewModel.state().confirmCreate)
        assertTrue(accounts.calls.none { it.startsWith("create") })
        assertEquals("correct horse", viewModel.state().password)
        assertTrue(viewModel.state().canCreateAccount)
    }

    @Test
    fun `saying yes registers on the address the question named`() {
        val viewModel = viewModel()
        viewModel.answeredAndTyped()
        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)

        viewModel.onIntent(KosyncSettingsIntent.OnCreateConfirmed)

        assertEquals(1, accounts.calls.count { it == "create https://sync.example.com rok correct horse" })
        assertFalse(viewModel.state().confirmCreate)
    }

    @Test
    fun `a confirm with nothing asked registers nothing`() {
        val viewModel = viewModel()
        viewModel.answeredAndTyped()

        viewModel.onIntent(KosyncSettingsIntent.OnCreateConfirmed)

        assertTrue(accounts.calls.none { it.startsWith("create") })
    }

    @Test
    fun `changing the address while the question is open withdraws it`() {
        val viewModel = viewModel()
        viewModel.answeredAndTyped()
        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)

        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("https://other.example.com"))

        assertFalse(viewModel.state().confirmCreate)
    }

    // ---- an address with no scheme that answered only over http -----------------------------------------------------------

    @Test
    fun `a sign in on an address that only answers over http asks before any login goes out`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.type(address = "192.168.1.5:17200")
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertEquals(KosyncAction.SigningIn, viewModel.state().askHttp)
        assertEquals("192.168.1.5:17200", viewModel.state().address)
    }

    @Test
    fun `typing a new address clears the note about http`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.type(address = "192.168.1.5:17200")
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        viewModel.onIntent(KosyncSettingsIntent.OnHttpAccepted)
        assertTrue(viewModel.state().usedHttp)

        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("sync.example.com"))

        assertFalse(viewModel.state().usedHttp)
    }

    // ---- http only after the person agrees ---------------------------------------------------------------------------

    private fun KosyncSettingsViewModel.typedSchemeLess() = type(address = "192.168.1.5:17200")

    @Test
    fun `a sign in that only http answers asks first and keeps what was typed`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.typedSchemeLess()

        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        val state = viewModel.state()
        assertEquals(KosyncAction.SigningIn, state.askHttp)
        assertNull(state.problem)
        assertEquals("correct horse", state.password)
        assertEquals("192.168.1.5:17200", state.address)
        assertNull(state.action)
    }

    @Test
    fun `saying no to http changes nothing and sends nothing more`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.typedSchemeLess()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        val before = accounts.calls.size

        viewModel.onIntent(KosyncSettingsIntent.OnHttpDeclined)

        assertNull(viewModel.state().askHttp)
        assertEquals("192.168.1.5:17200", viewModel.state().address)
        assertFalse(viewModel.state().usedHttp)
        assertEquals(before, accounts.calls.size)
    }

    @Test
    fun `saying yes puts http in the field and sends the sign in that was waiting`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.typedSchemeLess()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        accounts.signedIn = KosyncOutcome.Done(Unit)

        viewModel.onIntent(KosyncSettingsIntent.OnHttpAccepted)

        assertTrue("signIn http://192.168.1.5:17200 rok correct horse" in accounts.calls)
        assertEquals("rok", viewModel.state().account?.username)
        assertTrue(viewModel.state().usedHttp)
        assertNull(viewModel.state().askHttp)
    }

    @Test
    fun `a yes to http for create account still asks whether to create on that server`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.WrongLogin)
        accounts.created = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.typedSchemeLess()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))
        viewModel.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)
        viewModel.onIntent(KosyncSettingsIntent.OnCreateConfirmed)
        assertEquals(KosyncAction.CreatingAccount, viewModel.state().askHttp)
        accounts.created = KosyncOutcome.Done(Unit)

        viewModel.onIntent(KosyncSettingsIntent.OnHttpAccepted)

        assertEquals("http://192.168.1.5:17200", viewModel.state().createAddress)
        assertTrue(viewModel.state().confirmCreate)
        assertEquals(1, accounts.calls.count { it.startsWith("create ") })
    }

    @Test
    fun `a yes with nothing asked sends nothing`() {
        val viewModel = viewModel()
        viewModel.typedSchemeLess()

        viewModel.onIntent(KosyncSettingsIntent.OnHttpAccepted)

        assertTrue(accounts.calls.isEmpty())
        assertEquals("192.168.1.5:17200", viewModel.state().address)
    }

    @Test
    fun `typing another address withdraws the question about http`() {
        accounts.signedIn = KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
        val viewModel = viewModel()
        viewModel.typedSchemeLess()
        viewModel.onIntent(KosyncSettingsIntent.OnSignInClicked)

        viewModel.onIntent(KosyncSettingsIntent.OnAddressChanged("sync.example.com"))

        assertNull(viewModel.state().askHttp)
    }

    // ---- Advanced on the form ---------------------------------------------------------------------

    private val secret = com.retro99.server.api.ServerHeader("CF-Access-Client-Secret", "s3cret")

    @Test
    fun `a sign in and a new account carry the headers and local address typed in Advanced`() {
        val vm = viewModel()
        vm.type(address = "sync.example.com")
        vm.onIntent(KosyncSettingsIntent.OnFormAccessChanged(listOf(secret), "http://192.168.1.10:17200"))

        vm.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))
        vm.onIntent(KosyncSettingsIntent.OnSignInClicked)
        vm.onIntent(KosyncSettingsIntent.OnPasswordChanged("correct horse"))
        vm.onIntent(KosyncSettingsIntent.OnCreateAccountClicked)
        vm.onIntent(KosyncSettingsIntent.OnCreateConfirmed)

        val seen = accounts.access.map { assertNotNull(it).config }
        assertEquals(2, seen.size)
        seen.forEach {
            assertEquals(listOf(secret), it.headers)
            assertEquals("http://192.168.1.10:17200", it.localAddress)
            // The address as the service will use it, so the headers are matched to the very server.
            assertEquals("https://sync.example.com", it.baseUrl)
            assertEquals(com.retro99.server.api.ServerType.Kosync, it.type)
        }
    }

    @Test
    fun `nothing typed in Advanced sends nothing extra`() {
        val vm = viewModel()
        vm.type()
        vm.onIntent(KosyncSettingsIntent.OnSignInClicked)

        assertEquals(listOf<com.retro99.server.api.PendingServerAccess?>(null), accounts.access)
    }

    @Test
    fun `headers typed for one host are dropped when the address moves to another host`() {
        val vm = viewModel()
        vm.type(address = "https://sync.example.com")
        vm.onIntent(KosyncSettingsIntent.OnFormAccessChanged(listOf(secret), "http://192.168.1.10:17200"))

        vm.onIntent(KosyncSettingsIntent.OnAddressChanged("https://sync.example.com/kosync"))
        assertEquals(listOf(secret), vm.state().headers)

        vm.onIntent(KosyncSettingsIntent.OnAddressChanged("https://other.example.org"))
        assertEquals(emptyList(), vm.state().headers)
        assertEquals("http://192.168.1.10:17200", vm.state().localAddress)
    }
}
