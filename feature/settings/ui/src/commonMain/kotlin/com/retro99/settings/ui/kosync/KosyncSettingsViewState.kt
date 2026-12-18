package com.retro99.settings.ui.kosync

import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.isPlainHttp
import com.retro99.server.api.kosyncAddress

enum class KosyncFormField { Address, Username, Password }

/** The field a problem is about, so the reason shows right under it. */
fun kosyncProblemField(problem: KosyncProblem): KosyncFormField = when (problem) {
    KosyncProblem.WrongLogin -> KosyncFormField.Password
    KosyncProblem.UserTaken -> KosyncFormField.Username
    else -> KosyncFormField.Address
}

enum class KosyncFieldError { Required, BadAddress }

/** What the screen is busy with; one thing at a time. */
enum class KosyncAction { SigningIn, CreatingAccount, Removing }

/** The live check of the saved account's server. */
sealed interface KosyncConnection {
    data object Unknown : KosyncConnection
    data object Checking : KosyncConnection
    data object Ok : KosyncConnection
    data class Problem(val problem: KosyncProblem) : KosyncConnection
}

data class KosyncSettingsViewState(
    val loaded: Boolean = false,
    val account: KosyncAccount? = null,
    val address: String = "",
    val username: String = "",
    val password: String = "",
    val addressError: KosyncFieldError? = null,
    val usernameError: KosyncFieldError? = null,
    val passwordError: KosyncFieldError? = null,
    val action: KosyncAction? = null,
    val problem: KosyncProblem? = null,
    val tested: KosyncChecked? = null,
    /** The typed address answered like a KOReader sync server (so an account can be made on it). */
    val serverAnswered: Boolean = false,
    val connection: KosyncConnection = KosyncConnection.Unknown,
    /** The saved login was refused: only the password is asked again, for the same address and name. */
    val signingInAgain: Boolean = false,
    val confirmRemove: Boolean = false,
    /** "Create an account on <address>?" is open: nothing is registered until it is answered. */
    val confirmCreate: Boolean = false,
    /** The address was typed with no scheme and only answered over http: the field and the account are on plain http. */
    val usedHttp: Boolean = false,
    /** Only plain http answered: "Use it anyway?" is open for this action, and no login has gone out. */
    val askHttp: KosyncAction? = null,
    /** Typed in Advanced on the form: sent to the typed address while testing and signing in, saved with the account. */
    val headers: List<com.retro99.server.api.ServerHeader> = emptyList(),
    val localAddress: String? = null,
) {
    /** The server the question names: the address as it will be used. */
    val createAddress: String get() = kosyncAddress(address) ?: address.trim()

    /** The one button (check and sign in) is live only with all three typed and nothing running. */
    val canSignIn: Boolean get() = action == null && address.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    val insecure: Boolean get() = isPlainHttp(address)

    val canCreateAccount: Boolean get() = account == null && serverAnswered && problem != KosyncProblem.RegistrationClosed

    /** The saved login was refused, found by the sync run or by the live check, or the person is already signing in again. */
    val offersSignInAgain: Boolean
        get() = account != null && (
            signingInAgain || when (connection) {
                // A finished live check decides: it is newer than the last sync run.
                KosyncConnection.Ok -> false
                is KosyncConnection.Problem -> connection.problem == KosyncProblem.SavedLoginRefused
                else -> account.trouble == KosyncProblem.SavedLoginRefused
            }
            )

    /** What the last sync run reported, minus a refusal a live check has since found no longer true. */
    val troubleShown: KosyncProblem?
        get() = account?.trouble?.takeUnless { it == KosyncProblem.SavedLoginRefused && (connection == KosyncConnection.Ok || connection is KosyncConnection.Problem) }

    // The password never reaches a log line or a crash report through the state.
    override fun toString(): String =
        "KosyncSettingsViewState(loaded=$loaded, account=$account, address=$address, username=$username, password=***, action=$action, problem=$problem, " +
            "tested=$tested, serverAnswered=$serverAnswered, connection=$connection, signingInAgain=$signingInAgain, confirmRemove=$confirmRemove, confirmCreate=$confirmCreate, usedHttp=$usedHttp, askHttp=$askHttp)"
}

/**
 * A problem that means no HTTP answer at all: in a browser without Parrot Connector that is usually the server not allowing web
 * pages (CORS), which the Connector solves. With the Connector installed the request already went through it, so the server is
 * down or the address wrong: the plain problem text says that.
 */
fun needsConnector(problem: KosyncProblem?, web: Boolean, connectorInstalled: Boolean = false): Boolean =
    web && !connectorInstalled && problem == KosyncProblem.Unreachable

enum class KosyncRowStatus { NotConnected, On, Off, NeedsAttention }

fun kosyncRowStatus(account: KosyncAccount?): KosyncRowStatus = when {
    account == null -> KosyncRowStatus.NotConnected
    !account.autoSync -> KosyncRowStatus.Off
    account.trouble != null -> KosyncRowStatus.NeedsAttention
    else -> KosyncRowStatus.On
}
