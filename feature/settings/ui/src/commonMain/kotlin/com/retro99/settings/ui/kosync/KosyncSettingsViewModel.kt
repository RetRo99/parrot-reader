package com.retro99.settings.ui.kosync

import androidx.lifecycle.viewModelScope
import com.retro99.base.ui.BaseViewModel
import com.retro99.preferences.api.SettingsWriteException
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncAccounts
import com.retro99.server.api.KosyncOutcome
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.ServerType
import com.retro99.server.api.headersAfterAddressChange
import com.retro99.server.api.kosyncAddress
import com.retro99.server.api.withPendingServerAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

/** Settings > Library & sync > KOReader sync: the form that adds the account, and the account once it is there. */
@KoinViewModel
class KosyncSettingsViewModel(
    @Provided private val accounts: KosyncAccounts,
) : BaseViewModel<KosyncSettingsViewState, KosyncSettingsIntent>(KosyncSettingsViewState()) {

    init {
        viewModelScope.launch { accounts.observeAccount().collect(::onAccount) }
    }

    private fun onAccount(account: KosyncAccount?) {
        val appeared = account != null && viewState.value.account == null
        if (account == null) {
            // No account (never one, or just removed): an empty form, nothing left over.
            updateState { KosyncSettingsViewState(loaded = true) }
        } else {
            updateState { it.copy(loaded = true, account = account) }
            if (appeared) checkConnection()
        }
    }

    override fun onIntent(intent: KosyncSettingsIntent) {
        when (intent) {
            is KosyncSettingsIntent.OnAddressChanged ->
                updateState {
                    it.copy(
                        address = intent.text, addressError = null, problem = null, tested = null, serverAnswered = false,
                        confirmCreate = false, usedHttp = false, askHttp = null,
                        headers = headersAfterAddressChange(it.headers, it.address, intent.text),
                    )
                }
            is KosyncSettingsIntent.OnUsernameChanged ->
                updateState { it.copy(username = intent.text, usernameError = null, problem = null, tested = null) }
            is KosyncSettingsIntent.OnPasswordChanged ->
                updateState { it.copy(password = intent.text, passwordError = null, problem = null, tested = null) }
            KosyncSettingsIntent.OnSignInClicked -> submit(KosyncAction.SigningIn)
            KosyncSettingsIntent.OnCreateAccountClicked -> submit(KosyncAction.CreatingAccount, confirmed = false)
            KosyncSettingsIntent.OnCreateConfirmed -> if (viewState.value.confirmCreate) submit(KosyncAction.CreatingAccount, confirmed = true)
            KosyncSettingsIntent.OnCreateDismissed -> updateState { it.copy(confirmCreate = false) }
            KosyncSettingsIntent.OnHttpAccepted -> acceptHttp()
            KosyncSettingsIntent.OnHttpDeclined -> updateState { it.copy(askHttp = null) }
            KosyncSettingsIntent.OnCheckConnectionClicked -> checkConnection()
            is KosyncSettingsIntent.OnAutoSyncToggled -> saveSettings { accounts.setAutoSync(intent.on) }
            KosyncSettingsIntent.OnSignInAgainClicked -> updateState { it.copy(signingInAgain = true, password = "", problem = null, passwordError = null) }
            KosyncSettingsIntent.OnSignInAgainCancelled -> updateState { it.copy(signingInAgain = false, password = "", problem = null, passwordError = null) }
            KosyncSettingsIntent.OnRemoveClicked -> updateState { it.copy(confirmRemove = true) }
            KosyncSettingsIntent.OnRemoveDismissed -> updateState { it.copy(confirmRemove = false) }
            KosyncSettingsIntent.OnRemoveConfirmed -> remove()
            is KosyncSettingsIntent.OnFormAccessChanged -> updateState { it.copy(headers = intent.headers, localAddress = intent.localAddress) }
            is KosyncSettingsIntent.OnSaveAccess -> saveSettings { accounts.setAccess(intent.headers, intent.localAddress) }
        }
    }

    private fun saveSettings(save: suspend () -> Unit) {
        viewModelScope.launch {
            val problem = try {
                save()
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: SettingsWriteException) {
                KosyncProblem.Other("could not save the setting (${refused.message ?: refused::class.simpleName})")
            } catch (failure: Exception) {
                KosyncProblem.Other(failure.message ?: failure::class.simpleName.orEmpty())
            }
            updateState { it.copy(problem = problem) }
        }
    }

    private fun fieldError(text: String, address: Boolean = false): KosyncFieldError? = when {
        text.isBlank() -> KosyncFieldError.Required
        address && kosyncAddress(text) == null -> KosyncFieldError.BadAddress
        else -> null
    }

    /**
     * A failed call. Only http answered: ask, keep what was typed (nothing went out). Otherwise the problem shows and the typing stays.
     */
    private fun KosyncSettingsViewState.failedWith(outcome: KosyncOutcome.Failed, kind: KosyncAction): KosyncSettingsViewState = when {
        outcome.problem == KosyncProblem.OnlyHttp -> copy(action = null, askHttp = kind)
        // The password stays: the reason shows under its field and nothing was saved.
        else -> copy(action = null, problem = outcome.problem, serverAnswered = outcome.problem.serverAnswered())
    }

    /** The person agreed to http: it goes in the field, and the test, sign in or create account that was waiting runs. */
    private fun acceptHttp() {
        val kind = viewState.value.askHttp ?: return
        updateState { it.copy(address = "http://" + it.address.trim().removePrefix("https://"), usedHttp = true, askHttp = null) }
        when (kind) {
            KosyncAction.SigningIn -> submit(KosyncAction.SigningIn)
            // The question about registering still comes first, now naming the http address.
            KosyncAction.CreatingAccount -> submit(KosyncAction.CreatingAccount, confirmed = false)
            KosyncAction.Removing -> Unit
        }
    }

    private fun submit(kind: KosyncAction, confirmed: Boolean = true) {
        val s = viewState.value
        if (s.action != null) return
        val again = s.signingInAgain && s.account != null
        val address = if (again) s.account!!.address else s.address
        val username = if (again) s.account!!.username else s.username
        val addressError = if (again) null else fieldError(s.address, address = true)
        val usernameError = if (again) null else fieldError(s.username)
        val passwordError = if (s.password.isEmpty()) KosyncFieldError.Required else null
        if (addressError != null || usernameError != null || passwordError != null) {
            updateState { it.copy(addressError = addressError, usernameError = usernameError, passwordError = passwordError) }
            return
        }
        if (kind == KosyncAction.CreatingAccount && !confirmed) {
            // Never register by one tap: the question names the server, so the public one is not made an account on by accident.
            updateState { it.copy(confirmCreate = true, addressError = null, usernameError = null, passwordError = null) }
            return
        }
        updateState { it.copy(action = kind, problem = null, tested = null, confirmCreate = false) }
        viewModelScope.launch {
            val outcome = guarded {
                // Signing in again to the saved account keeps that account's own settings; a new one takes what the form holds.
                withFormAccess(if (again) KosyncSettingsViewState() else s) {
                    if (kind == KosyncAction.CreatingAccount) accounts.createAccount(address, username, s.password) else accounts.signIn(address, username, s.password)
                }
            }
            when (outcome) {
                is KosyncOutcome.Done -> {
                    // The account itself arrives through the account flow; the typing is done with.
                    updateState {
                        it.copy(action = null, password = "", problem = null, tested = null, serverAnswered = false, signingInAgain = false)
                    }
                    if (again) checkConnection()
                }
                is KosyncOutcome.Failed -> updateState { it.failedWith(outcome, kind) }
            }
        }
    }

    private fun checkConnection() {
        if (viewState.value.connection == KosyncConnection.Checking) return
        updateState { it.copy(connection = KosyncConnection.Checking) }
        viewModelScope.launch {
            val connection = when (val outcome = guarded { accounts.checkConnection() }) {
                is KosyncOutcome.Done -> KosyncConnection.Ok
                is KosyncOutcome.Failed -> KosyncConnection.Problem(outcome.problem)
            }
            // The account may have been removed while the server was slow to answer.
            updateState { if (it.account == null) it else it.copy(connection = connection) }
        }
    }

    private fun remove() {
        if (viewState.value.action != null) return
        updateState { it.copy(action = KosyncAction.Removing) }
        viewModelScope.launch {
            val failed = try {
                accounts.remove()
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                KosyncProblem.Other("could not remove the account (${error.message ?: error::class.simpleName})")
            }
            updateState { it.copy(action = null, confirmRemove = false, problem = failed) }
        }
    }

    /** [call] with the headers and local address typed in Advanced on the form (none typed: as it is). */
    private suspend fun <T> withFormAccess(s: KosyncSettingsViewState, call: suspend () -> T): T {
        val url = kosyncAddress(s.address)
        if (url == null || s.headers.isEmpty() && s.localAddress == null) return call()
        return withPendingServerAccess(ServerType.Kosync, url, s.headers, s.localAddress, call)
    }

    /** A service that throws is a problem on the screen, not a crash. */
    private suspend fun <T> guarded(call: suspend () -> KosyncOutcome<T>): KosyncOutcome<T> = try {
        call()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        KosyncOutcome.Failed(KosyncProblem.Other(error.message ?: error::class.simpleName.orEmpty()))
    }

    /** True for the problems only a server that answered can give. */
    private fun KosyncProblem.serverAnswered() =
        this == KosyncProblem.WrongLogin || this == KosyncProblem.UserTaken || this == KosyncProblem.RegistrationClosed
}
