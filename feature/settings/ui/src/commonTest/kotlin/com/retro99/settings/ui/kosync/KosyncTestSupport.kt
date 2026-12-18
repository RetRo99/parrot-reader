package com.retro99.settings.ui.kosync

import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncAccounts
import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncOutcome
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.KosyncPulled
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

internal fun account(
    autoSync: Boolean = true,
    trouble: KosyncProblem? = null,
    lastExchangeAt: Long? = null,
) = KosyncAccount(
    serverId = "kosync-1", address = "https://sync.example.com", username = "rok",
    autoSync = autoSync, lastExchangeAt = lastExchangeAt, trouble = trouble,
)

/** The service as the screen sees it: scripted answers, and a log of what it was asked. */
internal class FakeAccounts : KosyncAccounts {
    val account = MutableStateFlow<KosyncAccount?>(null)
    var tested: KosyncOutcome<KosyncChecked> = KosyncOutcome.Done(KosyncChecked.ServerAnswers)
    var signedIn: KosyncOutcome<Unit> = KosyncOutcome.Done(Unit)
    var created: KosyncOutcome<Unit> = KosyncOutcome.Done(Unit)
    var checked: KosyncOutcome<Unit> = KosyncOutcome.Done(Unit)
    /** When set, the next sign in waits for it. */
    var gate: CompletableDeferred<Unit>? = null

    /** On success the service saves the account; the screen sees it come through [observeAccount]. */
    var accountAfterSignIn: KosyncAccount? = account()

    val calls = mutableListOf<String>()

    /** The Advanced settings in the caller's context at each test, sign in and create (null: none). */
    val access = mutableListOf<com.retro99.server.api.PendingServerAccess?>()
    private suspend fun noteAccess() { access += kotlin.coroutines.coroutineContext[com.retro99.server.api.PendingServerAccess] }

    override fun observeAccount(): Flow<KosyncAccount?> = account

    override suspend fun testConnection(address: String, username: String, password: String): KosyncOutcome<KosyncChecked> {
        noteAccess()
        calls += "test $address $username $password"
        return tested
    }

    override suspend fun signIn(address: String, username: String, password: String): KosyncOutcome<Unit> {
        noteAccess()
        calls += "signIn $address $username $password"
        gate?.await()
        return signedIn.also { if (it is KosyncOutcome.Done) account.value = accountAfterSignIn }
    }

    override suspend fun createAccount(address: String, username: String, password: String): KosyncOutcome<Unit> {
        noteAccess()
        calls += "create $address $username $password"
        return created.also { if (it is KosyncOutcome.Done) account.value = accountAfterSignIn }
    }

    override suspend fun checkConnection(): KosyncOutcome<Unit> {
        calls += "check"
        return checked
    }

    override suspend fun setAutoSync(on: Boolean) {
        calls += "autoSync $on"
        account.value = account.value?.copy(autoSync = on)
    }

    override suspend fun remove() {
        calls += "remove"
        account.value = null
    }

    override suspend fun syncsBook(bookUuid: String): Boolean = true

    override suspend fun pullNow(bookUuid: String): KosyncPulled {
        calls += "pull $bookUuid"
        return KosyncPulled.Checked
    }
}
