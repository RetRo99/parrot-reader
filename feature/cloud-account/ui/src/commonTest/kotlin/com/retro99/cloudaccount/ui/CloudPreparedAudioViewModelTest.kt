package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudRegistrationResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import com.retro99.cloudaccount.domain.CloudPreparedAudioRepository
import androidx.lifecycle.viewModelScope
import com.retro99.cloudaccount.domain.CloudPreparedAudioDeletes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CloudPreparedAudioViewModelTest {
    private val demons = CloudPreparedAudioBook("demons", "Demons", null, 8, 800, true, (1..8).map { "d$it" }, 800)
    private val crossing = CloudPreparedAudioBook("crossing", "The Crossing", null, 1, 20, true, listOf("c1"), 20)
    private val pride = CloudPreparedAudioBook("pride", "Pride and Prejudice", null, 5, 500, false, emptyList(), 0)

    private class FakeRepository : CloudPreparedAudioRepository {
        val lists = ArrayDeque<CompletableDeferred<List<CloudPreparedAudioBook>>>()
        var deleteResult = CompletableDeferred<Unit>()
        val deleted = mutableListOf<String>()
        var listCalls = 0

        fun nextList(): CompletableDeferred<List<CloudPreparedAudioBook>> = CompletableDeferred<List<CloudPreparedAudioBook>>().also(lists::addLast)

        override suspend fun list(): List<CloudPreparedAudioBook> {
            listCalls++
            return lists.removeFirst().await()
        }

        override suspend fun deleteBookAudio(book: CloudPreparedAudioBook) {
            deleted += book.cloudBookId
            deleteResult.await()
        }
    }

    private val repository = FakeRepository()

    private val authState = MutableStateFlow<CloudAuthState>(CloudAuthState.SignedIn(CloudAccount("a", "a@example.test")))

    private val account = object : CloudAccountRepository {
        override fun observeAuthState(): Flow<CloudAuthState> = authState
        override suspend fun currentAuthState(): CloudAuthState = authState.value
        override suspend fun <T> withProfileSession(localProfileId: String, operation: suspend () -> T): T = operation()
        override suspend fun register(localProfileId: String, email: String, password: String): CloudRegistrationResult = TODO()
        override suspend fun signIn(localProfileId: String, email: String, password: String): CloudAccount = TODO()
        override suspend fun signInWithGoogle(localProfileId: String): CloudAccount = TODO()
        override suspend fun restoreSession(localProfileId: String): CloudAuthState = TODO()
        override suspend fun signOut(localProfileId: String) {}
        override suspend fun deleteAccount(localProfileId: String) {}
    }

    private fun TestScope.viewModel(): CloudPreparedAudioViewModel {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        return CloudPreparedAudioViewModel(repository, deletes(), account, onBack = {})
    }

    private var sharedDeletes: CloudPreparedAudioDeletes? = null

    /** One app-wide delete runner per test, in a scope no screen owns. */
    private fun TestScope.deletes(): CloudPreparedAudioDeletes = sharedDeletes ?: CloudPreparedAudioDeletes(
        repository,
        CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])),
    ).also { sharedDeletes = it }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `it is loading until the list arrives`() = runTest {
        val first = repository.nextList()
        val vm = viewModel()
        runCurrent()

        assertTrue(vm.currentViewState().isLoading)
        assertNull(vm.currentViewState().books)

        first.complete(listOf(demons, crossing, pride))
        runCurrent()

        assertEquals(false, vm.currentViewState().isLoading)
        assertEquals(listOf(demons, crossing, pride), vm.currentViewState().books)
        assertEquals(1320, vm.currentViewState().totalBytes)
        assertEquals(500, vm.currentViewState().removingBytes)
    }

    @Test
    fun `signed out it stops loading and says so without asking the server`() = runTest {
        authState.value = CloudAuthState.SignedOut
        val vm = viewModel()
        runCurrent()

        assertTrue(vm.currentViewState().signedOut)
        assertEquals(false, vm.currentViewState().isLoading)
        assertEquals(false, vm.currentViewState().loadFailed)
        assertEquals(0, repository.listCalls)
    }

    @Test
    fun `while the session is restoring the skeleton stays and nothing is asked`() = runTest {
        authState.value = CloudAuthState.RestoringSession
        val vm = viewModel()
        runCurrent()

        assertTrue(vm.currentViewState().isLoading)
        assertEquals(false, vm.currentViewState().signedOut)
        assertEquals(0, repository.listCalls)
    }

    @Test
    fun `signed in it loads the list`() = runTest {
        repository.nextList().complete(listOf(demons))
        val vm = viewModel()
        runCurrent()

        assertEquals(listOf(demons), vm.currentViewState().books)
        assertEquals(1, repository.listCalls)
    }

    @Test
    fun `signed out then signed in it loads after the sign in`() = runTest {
        authState.value = CloudAuthState.SignedOut
        val vm = viewModel()
        runCurrent()
        assertTrue(vm.currentViewState().signedOut)

        repository.nextList().complete(listOf(crossing))
        authState.value = CloudAuthState.SignedIn(CloudAccount("a", "a@example.test"))
        runCurrent()

        assertEquals(false, vm.currentViewState().signedOut)
        assertEquals(listOf(crossing), vm.currentViewState().books)
    }

    @Test
    fun `an app-wide delete ending elsewhere does not load while signed out`() = runTest {
        authState.value = CloudAuthState.SignedOut
        val vm = viewModel()
        runCurrent()
        repository.deleteResult.complete(Unit)
        deletes().delete(demons)
        runCurrent()

        assertTrue(vm.currentViewState().signedOut)
        assertEquals(0, repository.listCalls)
    }

    @Test
    fun `an empty list is empty and not failed`() = runTest {
        repository.nextList().complete(emptyList())
        val vm = viewModel()
        runCurrent()

        assertEquals(emptyList(), vm.currentViewState().books)
        assertEquals(false, vm.currentViewState().loadFailed)
    }

    @Test
    fun `a failed load shows failed and Try again loads the list`() = runTest {
        repository.nextList().completeExceptionally(IllegalStateException("offline"))
        val vm = viewModel()
        runCurrent()

        assertTrue(vm.currentViewState().loadFailed)
        assertEquals(false, vm.currentViewState().isLoading)

        val retry = repository.nextList()
        vm.onIntent(CloudPreparedAudioIntent.OnRetryClicked)
        runCurrent()
        assertTrue(vm.currentViewState().isLoading)
        assertEquals(false, vm.currentViewState().loadFailed)

        retry.complete(listOf(crossing))
        runCurrent()
        assertEquals(listOf(crossing), vm.currentViewState().books)
    }

    @Test
    fun `confirming a delete shows the row as removing while the calls run`() = runTest {
        repository.nextList().complete(listOf(demons, crossing))
        val vm = viewModel()
        runCurrent()

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(crossing))
        assertEquals(crossing, vm.currentViewState().confirmingDelete)
        vm.onIntent(CloudPreparedAudioIntent.OnDeleteConfirmed)
        runCurrent()

        val state = vm.currentViewState()
        assertNull(state.confirmingDelete)
        assertEquals(listOf("crossing"), repository.deleted)
        assertTrue(state.isRemoving(crossing))
        assertEquals(false, state.isRemoving(demons))
        assertEquals(20, state.removingBytes)
        assertEquals(listOf(demons, crossing), state.books)
    }

    @Test
    fun `a delete that works removes the row and reloads the list`() = runTest {
        repository.nextList().complete(listOf(demons, crossing))
        val vm = viewModel()
        runCurrent()
        val reload = repository.nextList()

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(crossing))
        vm.onIntent(CloudPreparedAudioIntent.OnDeleteConfirmed)
        runCurrent()
        repository.deleteResult.complete(Unit)
        runCurrent()

        assertEquals(listOf(demons), vm.currentViewState().books)
        assertEquals(2, repository.listCalls)
        reload.complete(listOf(demons))
        runCurrent()
        assertEquals(listOf(demons), vm.currentViewState().books)
        assertEquals(emptySet(), vm.currentViewState().deletingBookIds)
        assertEquals(false, vm.currentViewState().deleteFailed)
    }

    @Test
    fun `a load from before a delete cannot put the deleted row back`() = runTest {
        repository.nextList().complete(listOf(demons, crossing))
        val vm = viewModel()
        runCurrent()
        // Try again pressed while the server still lists The Crossing; its answer is late.
        val stale = repository.nextList()
        vm.onIntent(CloudPreparedAudioIntent.OnRetryClicked)
        runCurrent()
        val reload = repository.nextList()

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(crossing))
        vm.onIntent(CloudPreparedAudioIntent.OnDeleteConfirmed)
        runCurrent()
        repository.deleteResult.complete(Unit)
        runCurrent()
        stale.complete(listOf(demons, crossing))
        runCurrent()

        assertEquals(listOf(demons), vm.currentViewState().books)
        reload.complete(listOf(demons))
        runCurrent()
        assertEquals(listOf(demons), vm.currentViewState().books)
    }

    @Test
    fun `a delete that fails restores the row and asks for the snackbar`() = runTest {
        repository.nextList().complete(listOf(demons, crossing))
        val vm = viewModel()
        runCurrent()
        repository.nextList().complete(listOf(demons, crossing))

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(demons))
        vm.onIntent(CloudPreparedAudioIntent.OnDeleteConfirmed)
        runCurrent()
        repository.deleteResult.completeExceptionally(IllegalStateException("storage delete failed"))
        runCurrent()

        val state = vm.currentViewState()
        assertEquals(false, state.isRemoving(demons))
        assertEquals(listOf(demons, crossing), state.books)
        assertTrue(state.deleteFailed)

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteFailedShown)
        assertEquals(false, vm.currentViewState().deleteFailed)
    }

    @Test
    fun `cancelling the dialog deletes nothing`() = runTest {
        repository.nextList().complete(listOf(crossing))
        val vm = viewModel()
        runCurrent()

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(crossing))
        vm.onIntent(CloudPreparedAudioIntent.OnDeleteDismissed)
        runCurrent()

        assertNull(vm.currentViewState().confirmingDelete)
        assertEquals(emptyList(), repository.deleted)
    }

    @Test
    fun `a book the server is removing cannot be deleted again`() = runTest {
        repository.nextList().complete(listOf(pride))
        val vm = viewModel()
        runCurrent()

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(pride))

        assertNull(vm.currentViewState().confirmingDelete)
        assertTrue(vm.currentViewState().isRemoving(pride))
    }

    @Test
    fun `leaving the screen mid-delete does not stop it and the screen opened again shows it removing`() = runTest {
        repository.nextList().complete(listOf(demons, crossing))
        val first = viewModel()
        runCurrent()
        first.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(crossing))
        first.onIntent(CloudPreparedAudioIntent.OnDeleteConfirmed)
        runCurrent()

        // The screen is left: its view model's scope ends.
        first.viewModelScope.cancel()
        repository.nextList().complete(listOf(demons, crossing))
        val again = viewModel()
        runCurrent()
        assertTrue(again.currentViewState().isRemoving(crossing), "the delete is still running")

        repository.nextList().complete(listOf(demons))
        repository.deleteResult.complete(Unit)
        runCurrent()
        assertEquals(listOf("crossing"), repository.deleted)
        assertEquals(false, again.currentViewState().isRemoving(crossing))
        assertEquals(listOf(demons), again.currentViewState().books, "the screen reads what the delete left")
    }

    @Test
    fun `a cancelled delete does not leave the row removing`() = runTest {
        repository.nextList().complete(listOf(demons, crossing))
        val vm = viewModel()
        runCurrent()
        repository.nextList().complete(listOf(demons, crossing))

        vm.onIntent(CloudPreparedAudioIntent.OnDeleteClicked(crossing))
        vm.onIntent(CloudPreparedAudioIntent.OnDeleteConfirmed)
        runCurrent()
        repository.deleteResult.cancel()
        runCurrent()

        assertEquals(false, vm.currentViewState().isRemoving(crossing))
        assertEquals(emptySet(), vm.currentViewState().deletingBookIds)
    }
}
