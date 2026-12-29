package com.retro99.cloudaccount.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.CloudPendingChangesRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.CloudRecapsRepository
import com.retro99.cloudaccount.domain.CloudTermsAcceptanceRepository
import com.retro99.cloudaccount.domain.CLOUD_TERMS_ACCEPTANCE_VERSION
import com.retro99.cloudaccount.domain.CloudTermsAcceptanceInitializer
import com.retro99.cloudaccount.domain.PendingCloudAuthenticationRepository
import com.retro99.cloudaccount.domain.PendingCloudTermsAcceptanceRepository
import com.retro99.cloudaccount.domain.SignOutLibraryPreview
import com.retro99.cloudaccount.domain.SignOutLibraryRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.model.CloudProfileLinkResult
import com.retro99.cloudaccount.domain.model.CloudRegistrationResult
import com.retro99.cloudaccount.domain.model.PendingCloudAuthentication
import com.retro99.cloudaccount.domain.model.PendingCloudTermsAcceptance
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudAuthenticationUseCasesTest {
    private val userRegistry = FakeUserRegistry()
    private val accountRepository = FakeCloudAccountRepository()
    private val pendingAuthenticationRepository = FakePendingCloudAuthenticationRepository()
    private val pendingTermsAcceptanceRepository = FakePendingCloudTermsAcceptanceRepository()
    private val profileLinkRepository = FakeCloudProfileLinkRepository()
    private val cloudRecapsRepository = FakeCloudRecapsRepository()
    private val termsAcceptanceRepository = FakeCloudTermsAcceptanceRepository()

    private val signOutLibrary = FakeSignOutLibraryRepository()

    private fun signOutUseCase() = SignOutCloudAccountUseCase(accountRepository, pendingAuthenticationRepository, userRegistry, signOutLibrary)

    @Test
    fun `sign out keeps every downloaded book by default`() = runTest {
        signOutUseCase()()

        assertEquals(1, accountRepository.signOutCount)
        assertEquals(0, signOutLibrary.removeCalls)
    }

    @Test
    fun `sign out with remove deletes safe copies before the session ends`() = runTest {
        accountRepository.onSignOut = { assertEquals(1, signOutLibrary.removeCalls) }

        signOutUseCase()(removeSafeCopies = true)

        assertEquals(1, accountRepository.signOutCount)
    }

    @Test
    fun `failed removal leaves the user signed in with nothing else touched`() = runTest {
        signOutLibrary.failRemove = true

        assertFailsWith<IllegalStateException> { signOutUseCase()(removeSafeCopies = true) }

        assertEquals(0, accountRepository.signOutCount)
    }

    @Test
    fun `web sign out tells the library to keep EPUBs`() = runTest {
        signOutUseCase()(removeSafeCopies = true, keepEbooks = true)

        assertEquals(true, signOutLibrary.keepEbooksSeen)
    }

    @Test
    fun `preview reports what the library holds`() = runTest {
        signOutLibrary.preview = SignOutLibraryPreview(removableCopies = 2, keptCopies = 1)

        assertEquals(SignOutLibraryPreview(2, 1), signOutUseCase().preview())
    }

    @Test
    fun `signup acceptance records when registration already has a session`() = runTest {
        RegisterCloudAccountUseCase(accountRepository, pendingAuthenticationRepository, pendingTermsAcceptanceRepository, userRegistry)(
            "reader@example.com", "password", tosAccepted = true, termsAcceptedAt = "2026-10-13T10:00:00Z",
        )
        RecordPendingCloudTermsAcceptanceUseCase(
            accountRepository, pendingTermsAcceptanceRepository, termsAcceptanceRepository, userRegistry,
        )()

        assertEquals(listOf(CLOUD_TERMS_ACCEPTANCE_VERSION), termsAcceptanceRepository.recordedVersions)
        assertNull(pendingTermsAcceptanceRepository.get("profile-a"))
    }

    @Test
    fun `email verification acceptance survives restart until the first matching session`() = runTest {
        accountRepository.onRegister = { CloudRegistrationResult.AwaitingEmailVerification("reader@example.com") }
        RegisterCloudAccountUseCase(accountRepository, pendingAuthenticationRepository, pendingTermsAcceptanceRepository, userRegistry)(
            "reader@example.com", "password", tosAccepted = true, termsAcceptedAt = "2026-10-13T10:00:00Z",
        )
        assertEquals(emptyList(), termsAcceptanceRepository.recordedVersions)

        accountRepository.authState = CloudAuthState.SignedIn(account)
        RecordPendingCloudTermsAcceptanceUseCase(
            accountRepository, pendingTermsAcceptanceRepository, termsAcceptanceRepository, userRegistry,
        )()

        assertEquals(listOf(CLOUD_TERMS_ACCEPTANCE_VERSION), termsAcceptanceRepository.recordedVersions)
        assertNull(pendingTermsAcceptanceRepository.get("profile-a"))
    }

    @Test
    fun `recording failure does not fail signup and retries on a later session`() = runTest {
        val register = RegisterCloudAccountUseCase(accountRepository, pendingAuthenticationRepository, pendingTermsAcceptanceRepository, userRegistry)
        register("reader@example.com", "password", tosAccepted = true, termsAcceptedAt = "2026-10-13T10:00:00Z")
        termsAcceptanceRepository.failRecord = true
        val useCase = RecordPendingCloudTermsAcceptanceUseCase(
            accountRepository, pendingTermsAcceptanceRepository, termsAcceptanceRepository, userRegistry,
        )
        useCase()

        assertEquals(CLOUD_TERMS_ACCEPTANCE_VERSION,
            pendingTermsAcceptanceRepository.get("profile-a")?.termsVersion)
        termsAcceptanceRepository.failRecord = false
        accountRepository.authState = CloudAuthState.SignedIn(account)
        useCase()

        assertEquals(listOf(CLOUD_TERMS_ACCEPTANCE_VERSION), termsAcceptanceRepository.recordedVersions)
        assertNull(pendingTermsAcceptanceRepository.get("profile-a"))
    }

    @Test
    fun `local acceptance persistence failure does not fail signup`() = runTest {
        pendingTermsAcceptanceRepository.failSave = true
        val result = RegisterCloudAccountUseCase(
            accountRepository,
            pendingAuthenticationRepository,
            pendingTermsAcceptanceRepository,
            userRegistry,
        )("reader@example.com", "password", tosAccepted = true)

        assertIs<CloudRegistrationResult.SignedIn>(result)
        assertEquals("cloud-account", pendingAuthenticationRepository.get("profile-a")?.cloudUserId)
    }

    @Test
    fun `existing account sign in without a signup acceptance records nothing`() = runTest {
        accountRepository.authState = CloudAuthState.SignedIn(account)

        RecordPendingCloudTermsAcceptanceUseCase(
            accountRepository, pendingTermsAcceptanceRepository, termsAcceptanceRepository, userRegistry,
        )()

        assertEquals(emptyList(), termsAcceptanceRepository.recordedVersions)
    }

    @Test
    fun `second signup replaces pending acceptance and records only its own account`() = runTest {
        val register = RegisterCloudAccountUseCase(accountRepository, pendingAuthenticationRepository, pendingTermsAcceptanceRepository, userRegistry)
        accountRepository.onRegister = { CloudRegistrationResult.AwaitingEmailVerification("first@example.invalid") }
        register("first@example.invalid", "password", tosAccepted = true, termsAcceptedAt = "first-time")
        accountRepository.onRegister = {
            CloudRegistrationResult.SignedIn(CloudAccount("second-account", "second@example.invalid"))
        }
        register("second@example.invalid", "password", tosAccepted = true, termsAcceptedAt = "second-time")

        RecordPendingCloudTermsAcceptanceUseCase(
            accountRepository, pendingTermsAcceptanceRepository, termsAcceptanceRepository, userRegistry,
        )()

        assertEquals(listOf("second-time"), termsAcceptanceRepository.recordedAcceptedAt)
    }

    @Test
    fun `acceptance is sent when the email is confirmed with the cloud screen closed`() = runTest {
        accountRepository.onRegister = { CloudRegistrationResult.AwaitingEmailVerification("reader@example.com") }
        register()("reader@example.com", "password", tosAccepted = true, termsAcceptedAt = "2026-10-13T10:00:00Z")
        startTermsAcceptanceInitializer()
        assertEquals(emptyList(), termsAcceptanceRepository.recordedVersions)

        accountRepository.authState = CloudAuthState.SignedIn(account)

        assertEquals(listOf(CLOUD_TERMS_ACCEPTANCE_VERSION), termsAcceptanceRepository.recordedVersions)
        assertNull(pendingTermsAcceptanceRepository.get("profile-a"))
    }

    @Test
    fun `acceptance left by an earlier run is sent at app start with a restored session`() = runTest {
        accountRepository.onRegister = { CloudRegistrationResult.AwaitingEmailVerification("reader@example.com") }
        register()("reader@example.com", "password", tosAccepted = true, termsAcceptedAt = "2026-10-13T10:00:00Z")
        accountRepository.authState = CloudAuthState.SignedIn(account)

        startTermsAcceptanceInitializer()

        assertEquals(listOf(CLOUD_TERMS_ACCEPTANCE_VERSION), termsAcceptanceRepository.recordedVersions)
    }

    @Test
    fun `acceptance is on the device before the new account's session appears`() = runTest {
        startTermsAcceptanceInitializer()

        // The fake's session appears inside register, as Supabase's does.
        register()("reader@example.com", "password", tosAccepted = true, termsAcceptedAt = "2026-10-13T10:00:00Z")

        assertEquals(listOf(CLOUD_TERMS_ACCEPTANCE_VERSION), termsAcceptanceRepository.recordedVersions)
        assertNull(pendingTermsAcceptanceRepository.get("profile-a"))
    }

    @Test
    fun `failed registration leaves the earlier acceptance as it was`() = runTest {
        accountRepository.onRegister = { CloudRegistrationResult.AwaitingEmailVerification("first@example.invalid") }
        register()("first@example.invalid", "password", tosAccepted = true, termsAcceptedAt = "first-time")
        accountRepository.onRegister = { error("simulated registration failure") }

        assertFailsWith<IllegalStateException> {
            register()("second@example.invalid", "password", tosAccepted = true, termsAcceptedAt = "second-time")
        }

        assertEquals("first-time", pendingTermsAcceptanceRepository.get("profile-a")?.deviceAcceptedAt)
    }

    @Test
    fun `registration rejects authentication completed for a different profile`() = runTest {
        val classUnderTest = RegisterCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            pendingTermsAcceptanceRepository = pendingTermsAcceptanceRepository,
            userRegistry = userRegistry,
        )
        accountRepository.onRegister = {
            userRegistry.switchTo("profile-b")
            CloudRegistrationResult.SignedIn(account)
        }

        assertFailsWith<IllegalArgumentException> {
            classUnderTest("reader@example.com", "password", tosAccepted = false)
        }

        assertFailsWith<IllegalStateException> {
            classUnderTest("reader@example.com", "password", tosAccepted = true)
        }

        assertNull(pendingAuthenticationRepository.get("profile-a"))
        assertNull(pendingTermsAcceptanceRepository.get("profile-a"))
    }

    @Test
    fun `google sign in preserves the originating profile`() = runTest {
        val classUnderTest = SignInCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.onGoogleSignIn = { account }

        val result = classUnderTest.signInWithGoogle()

        assertEquals(account, result)
        val pendingAuthentication = pendingAuthenticationRepository.get("profile-a")
        assertEquals(account.id, pendingAuthentication?.cloudUserId)
        assertEquals(account.email, pendingAuthentication?.email)
    }

    @Test
    fun `sign in reports pending local authentication persistence failure with safe context`() = runTest {
        val classUnderTest = SignInCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        val persistenceFailure = IllegalStateException("private preference payload")
        accountRepository.onSignIn = { account }
        pendingAuthenticationRepository.onSave = { authentication ->
            pendingAuthenticationRepository.add(authentication)
            throw persistenceFailure
        }

        val error = assertFailsWith<CloudAccountException.LocalStatePersistence> {
            classUnderTest("reader@example.com", "password")
        }

        assertEquals("Cloud account state could not be saved on this device", error.message)
        assertEquals(persistenceFailure, error.cause)
        assertEquals(1, accountRepository.signOutCount)
        assertEquals(CloudAuthState.SignedOut, accountRepository.authState)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `sign in cancellation during local persistence is not wrapped`() = runTest {
        val classUnderTest = SignInCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.onSignIn = { account }
        pendingAuthenticationRepository.onSave = { authentication ->
            pendingAuthenticationRepository.add(authentication)
            throw CancellationException("cancelled")
        }

        assertFailsWith<CancellationException> {
            classUnderTest("reader@example.com", "password")
        }
        assertEquals(1, accountRepository.signOutCount)
        assertEquals(CloudAuthState.SignedOut, accountRepository.authState)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `registration local persistence failure is bounded and typed`() = runTest {
        val classUnderTest = RegisterCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            pendingTermsAcceptanceRepository = pendingTermsAcceptanceRepository,
            userRegistry = userRegistry,
        )
        accountRepository.onRegister = {
            CloudRegistrationResult.SignedIn(account).also {
                accountRepository.authState = CloudAuthState.SignedIn(account)
            }
        }
        pendingAuthenticationRepository.onSave = { authentication ->
            pendingAuthenticationRepository.add(authentication)
            throw IllegalStateException("private preference payload")
        }

        val error = assertFailsWith<CloudAccountException.LocalStatePersistence> {
            classUnderTest("reader@example.com", "password", tosAccepted = true)
        }

        assertEquals("Cloud account state could not be saved on this device", error.message)
        assertEquals(1, accountRepository.signOutCount)
        assertEquals(CloudAuthState.SignedOut, accountRepository.authState)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `auth persistence failure still clears pending record when session rollback throws`() = runTest {
        val classUnderTest = SignInCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.onSignIn = { account }
        accountRepository.onSignOut = { throw IllegalStateException("rollback failed") }
        pendingAuthenticationRepository.onSave = { authentication ->
            pendingAuthenticationRepository.add(authentication)
            throw IllegalStateException("persistence failed")
        }

        val error = assertFailsWith<CloudAccountException.LocalStatePersistence> {
            classUnderTest("reader@example.com", "password")
        }

        assertEquals(true, error.cleanupFailed)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
        assertEquals(CloudAuthState.SignedIn(account), accountRepository.authState)
    }

    @Test
    fun `restore reports refused pending authentication write as local persistence failure`() = runTest {
        val settings = com.retro99.preferences.testing.InMemoryPreferences().apply { failWrites = true }
        pendingAuthenticationRepository.onSave = {
            settings.putString(com.retro99.preferences.api.PreferencesKey.PendingCloudAuthentication(it.localProfileId), "pending")
        }
        accountRepository.authState = CloudAuthState.SignedIn(account)
        val restore = RestoreCloudSessionUseCase(accountRepository, profileLinkRepository, pendingAuthenticationRepository, userRegistry)

        val failure = assertFailsWith<CloudAccountException.LocalStatePersistence> { restore() }

        assertIs<IllegalStateException>(failure.cause)
        assertEquals(CloudAuthState.SignedOut, accountRepository.authState)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `restored signed in session can continue profile linking`() = runTest {
        val classUnderTest = RestoreCloudSessionUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)

        val result = classUnderTest()

        assertIs<CloudAuthState.SignedIn>(result)
        val pendingAuthentication = pendingAuthenticationRepository.get("profile-a")
        assertEquals("profile-a", pendingAuthentication?.localProfileId)
        assertEquals(account.id, pendingAuthentication?.cloudUserId)
        assertEquals(account.email, pendingAuthentication?.email)
    }

    @Test
    fun `enabling auto backup requires checkbox acceptance and records it before enabling`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = false,
            ),
        )
        val attestationRepository = FakeUploadRightsAttestationRepository()
        val classUnderTest = SetAutoBackupEnabledUseCase(
            profileLinkRepository = profileLinkRepository,
            uploadRightsAttestationRepository = attestationRepository,
            userRegistry = userRegistry,
            cloudBookStorage = StorageFlag(on = true),
        )

        assertFailsWith<IllegalStateException> {
            classUnderTest(enabled = true)
        }
        assertEquals(false, profileLinkRepository.getForLocalProfile("profile-a")?.autoBackupEnabled)
        assertEquals(0, attestationRepository.recordCount)

        val enabledLink = classUnderTest(enabled = true, rightsAttested = true)

        assertEquals(true, enabledLink.autoBackupEnabled)
        assertEquals(1, attestationRepository.recordCount)
    }

    @Test
    fun `enabling auto backup is refused while book storage is off and switching it off still works`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(localProfileId = "profile-a", cloudUserId = account.id, syncEnabled = false),
        )
        val attestationRepository = FakeUploadRightsAttestationRepository()
        val classUnderTest = SetAutoBackupEnabledUseCase(
            profileLinkRepository = profileLinkRepository,
            uploadRightsAttestationRepository = attestationRepository,
            userRegistry = userRegistry,
            cloudBookStorage = StorageFlag(on = false),
        )

        assertFailsWith<IllegalStateException> { classUnderTest(enabled = true, rightsAttested = true) }
        assertEquals(false, profileLinkRepository.getForLocalProfile("profile-a")?.autoBackupEnabled)
        assertEquals(0, attestationRepository.recordCount)

        val off = classUnderTest(enabled = false)

        assertEquals(false, off.autoBackupEnabled)
    }

    private class StorageFlag(on: Boolean) : CloudBookStorage {
        override val enabled = MutableStateFlow(on)
        override suspend fun refresh() = Unit
    }

    @Test
    fun `restoration keeps an existing link without pending authentication`() = runTest {
        val classUnderTest = RestoreCloudSessionUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = false,
            ),
        )

        val result = classUnderTest()

        assertIs<CloudAuthState.SignedIn>(result)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `enabling cloud sync enables the active profile link`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = false,
            ),
        )
        val classUnderTest = EnableCloudSyncUseCase(
            profileLinkRepository = profileLinkRepository,
            userRegistry = userRegistry,
        )

        val result = classUnderTest()

        assertEquals(true, result.syncEnabled)
    }

    @Test
    fun `deleting cloud account removes the remote account before the local records`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = true,
            ),
        )
        val events = mutableListOf<String>()
        accountRepository.onDeleteAccount = { events += "delete-account" }
        profileLinkRepository.onUnlink = { events += "unlink-profile" }
        cloudRecapsRepository.onPurge = { _, _ -> events += "purge-recaps" }

        deleteCloudAccountUseCase()()

        assertEquals(listOf("delete-account", "unlink-profile", "purge-recaps"), events)
        assertNull(profileLinkRepository.getForLocalProfile("profile-a"))
    }

    @Test
    fun `deletion purges recap data for the deleted account on this profile`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = true,
            ),
        )

        deleteCloudAccountUseCase()()

        assertEquals(listOf(account.id to "profile-a"), cloudRecapsRepository.purges)
    }

    @Test
    fun `deletion without a known account skips the recap purge`() = runTest {
        deleteCloudAccountUseCase()()

        assertEquals(0, cloudRecapsRepository.purges.size)
    }

    @Test
    fun `recap purge failure is reported as a failed local cleanup`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = true,
            ),
        )
        cloudRecapsRepository.onPurge = { _, _ -> throw IllegalStateException("recap database is closed") }

        val error = assertFailsWith<CloudAccountException.LocalStatePersistence> {
            deleteCloudAccountUseCase()()
        }

        assertEquals(true, error.cleanupFailed)
    }

    @Test
    fun `recap purge cancellation is not wrapped`() = runTest {
        profileLinkRepository.addLink(
            CloudProfileLink(
                localProfileId = "profile-a",
                cloudUserId = account.id,
                syncEnabled = true,
            ),
        )
        cloudRecapsRepository.onPurge = { _, _ -> throw CancellationException("cancelled") }

        assertFailsWith<CancellationException> { deleteCloudAccountUseCase()() }
    }

    private fun deleteCloudAccountUseCase() = DeleteCloudAccountUseCase(
        accountRepository = accountRepository,
        profileLinkRepository = profileLinkRepository,
        pendingAuthenticationRepository = pendingAuthenticationRepository,
        pendingTermsAcceptanceRepository = pendingTermsAcceptanceRepository,
        cloudRecapsRepository = cloudRecapsRepository,
        userRegistry = userRegistry,
    )

    @Test
    fun `registration awaiting verification preserves the originating profile`() = runTest {
        val classUnderTest = RegisterCloudAccountUseCase(
            accountRepository = accountRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            pendingTermsAcceptanceRepository = pendingTermsAcceptanceRepository,
            userRegistry = userRegistry,
        )
        accountRepository.onRegister = {
            CloudRegistrationResult.AwaitingEmailVerification("reader@example.com")
        }

        classUnderTest("reader@example.com", "password", tosAccepted = true)

        val pendingAuthentication = pendingAuthenticationRepository.get("profile-a")
        assertEquals("profile-a", pendingAuthentication?.localProfileId)
        assertNull(pendingAuthentication?.cloudUserId)
        assertEquals("reader@example.com", pendingAuthentication?.email)
    }

    @Test
    fun `verified account can link from pending verification`() = runTest {
        val classUnderTest = LinkCloudAccountUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)
        pendingAuthenticationRepository.save(
            PendingCloudAuthentication(
                localProfileId = "profile-a",
                cloudUserId = null,
                email = "reader@example.com",
                createdAt = 0L,
            ),
        )

        val result = classUnderTest()

        assertIs<CloudProfileLinkResult.Linked>(result)
        assertEquals(account.id, result.link.cloudUserId)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    private val pendingChanges = FakeCloudPendingChangesRepository()

    private suspend fun autoLink() = AutoLinkCloudAccountUseCase(
        accountRepository = accountRepository,
        profileLinkRepository = profileLinkRepository,
        pendingChangesRepository = pendingChanges,
        userRegistry = userRegistry,
        linkCloudAccountUseCase = LinkCloudAccountUseCase(
            accountRepository,
            profileLinkRepository,
            pendingAuthenticationRepository,
            userRegistry,
        ),
    )()

    @Test
    fun `auto link connects an unlinked profile whose account no other profile uses`() = runTest {
        accountRepository.authState = CloudAuthState.SignedIn(account)

        val link = autoLink()

        assertEquals(account.id, link?.cloudUserId)
        assertEquals("profile-a", link?.localProfileId)
        assertEquals(link, profileLinkRepository.getForLocalProfile("profile-a"))
        // Nothing here to merge: sync starts, as Connect starts it.
        assertTrue(link?.syncEnabled == true)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `auto link leaves a profile that is already linked to another account`() = runTest {
        val existing = CloudProfileLink("profile-a", "other-account", syncEnabled = false)
        profileLinkRepository.addLink(existing)
        accountRepository.authState = CloudAuthState.SignedIn(account)

        assertNull(autoLink())
        assertEquals(existing, profileLinkRepository.getForLocalProfile("profile-a"))
        assertNull(profileLinkRepository.getForCloudAccount(account.id))
    }

    @Test
    fun `auto link leaves the account alone when another profile uses it`() = runTest {
        val other = CloudProfileLink("profile-b", account.id, syncEnabled = true)
        profileLinkRepository.addLink(other)
        accountRepository.authState = CloudAuthState.SignedIn(account)

        assertNull(autoLink())
        assertNull(profileLinkRepository.getForLocalProfile("profile-a"))
        assertEquals(other, profileLinkRepository.getForCloudAccount(account.id))
    }

    @Test
    fun `auto link with books to add links but leaves the upload choice to Settings`() = runTest {
        pendingChanges.changes = CloudPendingChanges(mapOf(CloudPendingChangeKind.BOOKS to 2))
        accountRepository.authState = CloudAuthState.SignedIn(account)

        val link = autoLink()

        assertEquals(account.id, link?.cloudUserId)
        assertEquals(false, link?.syncEnabled)
        assertEquals(false, profileLinkRepository.getForLocalProfile("profile-a")?.syncEnabled)
        assertEquals(false, profileLinkRepository.getForLocalProfile("profile-a")?.autoBackupEnabled)
        assertNull(profileLinkRepository.getForLocalProfile("profile-a")?.uploadAttestation)
    }

    @Test
    fun `auto link keeps sync off when pending changes cannot be read`() = runTest {
        pendingChanges.failure = IllegalStateException("offline")
        accountRepository.authState = CloudAuthState.SignedIn(account)

        assertEquals(false, autoLink()?.syncEnabled)
    }

    @Test
    fun `auto link does nothing when the profile changes while the session is restored`() = runTest {
        accountRepository.authState = CloudAuthState.SignedIn(account)
        accountRepository.onRestore = { userRegistry.switchTo("profile-b") }

        // Refused by linking itself; the app-start caller drops the failure.
        assertFailsWith<IllegalStateException> { autoLink() }
        assertNull(profileLinkRepository.getForLocalProfile("profile-a"))
        assertNull(profileLinkRepository.getForLocalProfile("profile-b"))
    }

    @Test
    fun `linking refuses when the checked profile is no longer active`() = runTest {
        accountRepository.authState = CloudAuthState.SignedIn(account)
        userRegistry.switchTo("profile-b")

        assertFailsWith<IllegalStateException> {
            LinkCloudAccountUseCase(accountRepository, profileLinkRepository, pendingAuthenticationRepository, userRegistry)("profile-a")
        }
        assertNull(profileLinkRepository.getForLocalProfile("profile-a"))
        assertNull(profileLinkRepository.getForLocalProfile("profile-b"))
    }

    @Test
    fun `auto link does nothing while signed out`() = runTest {
        assertNull(autoLink())
        assertNull(profileLinkRepository.getForLocalProfile("profile-a"))
    }

    @Test
    fun `signed in session with no saved pending authentication still links`() = runTest {
        val classUnderTest = LinkCloudAccountUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)

        val result = classUnderTest()

        assertIs<CloudProfileLinkResult.Linked>(result)
        assertEquals(account.id, result.link.cloudUserId)
        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    @Test
    fun `linking rejects a pending authentication for a different cloud account`() = runTest {
        val classUnderTest = LinkCloudAccountUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)
        pendingAuthenticationRepository.save(
            PendingCloudAuthentication(
                localProfileId = "profile-a",
                cloudUserId = "other-account",
                email = "reader@example.com",
                createdAt = 0L,
            ),
        )

        assertFailsWith<IllegalStateException> {
            classUnderTest()
        }
    }

    @Test
    fun `linking rejects a pending email that does not match the signed in account`() = runTest {
        val classUnderTest = LinkCloudAccountUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)
        pendingAuthenticationRepository.save(
            PendingCloudAuthentication(
                localProfileId = "profile-a",
                cloudUserId = null,
                email = "other@example.com",
                createdAt = 0L,
            ),
        )

        assertFailsWith<IllegalStateException> {
            classUnderTest()
        }
    }

    @Test
    fun `restoration rejects authentication completed for a different profile`() = runTest {
        val classUnderTest = RestoreCloudSessionUseCase(
            accountRepository = accountRepository,
            profileLinkRepository = profileLinkRepository,
            pendingAuthenticationRepository = pendingAuthenticationRepository,
            userRegistry = userRegistry,
        )
        accountRepository.authState = CloudAuthState.SignedIn(account)
        accountRepository.onRestore = { userRegistry.switchTo("profile-b") }

        assertFailsWith<IllegalStateException> {
            classUnderTest()
        }

        assertNull(pendingAuthenticationRepository.get("profile-a"))
    }

    private companion object {
        val account = CloudAccount(
            id = "cloud-account",
            email = "reader@example.com",
        )
    }

    private fun register() = RegisterCloudAccountUseCase(
        accountRepository, pendingAuthenticationRepository, pendingTermsAcceptanceRepository, userRegistry,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.startTermsAcceptanceInitializer() = CloudTermsAcceptanceInitializer(
        observeCloudAuthStateUseCase = ObserveCloudAuthStateUseCase(accountRepository),
        recordPendingCloudTermsAcceptanceUseCase = RecordPendingCloudTermsAcceptanceUseCase(
            accountRepository, pendingTermsAcceptanceRepository, termsAcceptanceRepository, userRegistry,
        ),
        // Unconfined: the observer runs the moment a session appears, before register returns.
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    ).initialize()
}

private class FakeCloudAccountRepository : CloudAccountRepository {
    private val authStates = MutableStateFlow<CloudAuthState>(CloudAuthState.SignedOut)
    var authState: CloudAuthState
        get() = authStates.value
        set(value) {
            authStates.value = value
        }
    var signOutCount: Int = 0
    var onSignOut: suspend () -> Unit = { authState = CloudAuthState.SignedOut }
    var onRegister: suspend () -> CloudRegistrationResult = {
        CloudRegistrationResult.SignedIn(
            CloudAccount(
                id = "cloud-account",
                email = "reader@example.com",
            ),
        )
    }
    var onGoogleSignIn: suspend () -> CloudAccount = { error("Not used") }
    var onSignIn: suspend () -> CloudAccount = { error("Not used") }
    var onRestore: suspend () -> Unit = {}
    var onDeleteAccount: suspend () -> Unit = {}

    override fun observeAuthState(): Flow<CloudAuthState> = authStates

    override suspend fun currentAuthState(): CloudAuthState = authState

    override suspend fun <T> withProfileSession(
        localProfileId: String,
        operation: suspend () -> T,
    ): T = operation()

    override suspend fun register(
        localProfileId: String,
        email: String,
        password: String,
    ): CloudRegistrationResult = onRegister().also { result ->
        if (result is CloudRegistrationResult.SignedIn) {
            authState = CloudAuthState.SignedIn(result.account)
        }
    }

    override suspend fun signIn(
        localProfileId: String,
        email: String,
        password: String,
    ): CloudAccount = onSignIn().also { authState = CloudAuthState.SignedIn(it) }

    override suspend fun signInWithGoogle(localProfileId: String): CloudAccount = onGoogleSignIn().also {
        authState = CloudAuthState.SignedIn(it)
    }

    override suspend fun restoreSession(localProfileId: String): CloudAuthState {
        onRestore()
        return authState
    }

    override suspend fun signOut(localProfileId: String) {
        signOutCount++
        onSignOut()
    }

    override suspend fun deleteAccount(localProfileId: String) = onDeleteAccount()
}

private class FakeCloudProfileLinkRepository : CloudProfileLinkRepository {
    private val links = mutableListOf<CloudProfileLink>()
    var onUnlink: suspend () -> Unit = {}

    fun addLink(link: CloudProfileLink) {
        links += link
    }

    override suspend fun getForLocalProfile(localProfileId: String): CloudProfileLink? {
        return links.firstOrNull { link -> link.localProfileId == localProfileId }
    }

    override suspend fun getForCloudAccount(cloudUserId: String): CloudProfileLink? {
        return links.firstOrNull { link -> link.cloudUserId == cloudUserId }
    }

    override suspend fun link(
        localProfileId: String,
        cloudUserId: String,
    ): CloudProfileLinkResult {
        val link = CloudProfileLink(
            localProfileId = localProfileId,
            cloudUserId = cloudUserId,
            syncEnabled = false,
        )
        links += link
        return CloudProfileLinkResult.Linked(link)
    }

    override suspend fun setSyncEnabled(localProfileId: String, enabled: Boolean) {
        val index = links.indexOfFirst { link -> link.localProfileId == localProfileId }
        if (index >= 0) {
            links[index] = links[index].copy(syncEnabled = enabled)
        }
    }

    override suspend fun setAutoBackupEnabled(localProfileId: String, enabled: Boolean) {
        val index = links.indexOfFirst { link -> link.localProfileId == localProfileId }
        if (index >= 0) {
            links[index] = links[index].copy(autoBackupEnabled = enabled)
        }
    }

    override suspend fun setUploadAttestation(
        localProfileId: String,
        cloudUserId: String,
        attestation: UploadAttestationRecord,
    ) {
        val index = links.indexOfFirst { link ->
            link.localProfileId == localProfileId && link.cloudUserId == cloudUserId
        }
        if (index >= 0) links[index] = links[index].copy(uploadAttestation = attestation)
    }

    override fun observeForLocalProfile(localProfileId: String): Flow<CloudProfileLink?> {
        return flowOf(links.firstOrNull { link -> link.localProfileId == localProfileId })
    }

    override suspend fun deactivate(localProfileId: String) = Unit

    override suspend fun unlink(localProfileId: String) {
        onUnlink()
        links.removeAll { link -> link.localProfileId == localProfileId }
    }
}

private class FakeCloudPendingChangesRepository : CloudPendingChangesRepository {
    var changes = CloudPendingChanges()
    var failure: Exception? = null

    override suspend fun get(cloudUserId: String): CloudPendingChanges = failure?.let { throw it } ?: changes
}

private class FakeCloudRecapsRepository : CloudRecapsRepository {
    val purges = mutableListOf<Pair<String, String>>()
    var onPurge: suspend (String, String) -> Unit = { _, _ -> }

    override suspend fun purgeAccountData(cloudUserId: String, localProfileId: String) {
        onPurge(cloudUserId, localProfileId)
        purges += cloudUserId to localProfileId
    }
}

private class FakeUploadRightsAttestationRepository : UploadRightsAttestationRepository {
    var recordCount = 0

    override suspend fun current(localProfileId: String): UploadAttestationRecord? = null

    override suspend fun record(localProfileId: String): UploadAttestationRecord {
        recordCount++
        return UploadAttestationRecord(
            attestedAt = "now",
            tosVersion = "tos-v1",
            attestationVersion = "rights-v1",
        )
    }

    override suspend fun requiresReattestation(localProfileId: String): Boolean = true
}

private class FakePendingCloudAuthenticationRepository : PendingCloudAuthenticationRepository {
    private val authentications = mutableMapOf<String, PendingCloudAuthentication>()
    var onSave: suspend (PendingCloudAuthentication) -> Unit = { authentication ->
        authentications[authentication.localProfileId] = authentication
    }

    override suspend fun get(localProfileId: String): PendingCloudAuthentication? {
        return authentications[localProfileId]
    }

    override suspend fun save(authentication: PendingCloudAuthentication) {
        onSave(authentication)
    }

    override suspend fun clear(localProfileId: String) {
        onClear(localProfileId)
        authentications.remove(localProfileId)
    }

    var onClear: suspend (String) -> Unit = {}

    fun add(authentication: PendingCloudAuthentication) {
        authentications[authentication.localProfileId] = authentication
    }
}

private class FakeCloudTermsAcceptanceRepository : CloudTermsAcceptanceRepository {
    val recordedVersions = mutableListOf<String>()
    val recordedAcceptedAt = mutableListOf<String>()
    var failRecord = false

    override suspend fun record(termsVersion: String, deviceAcceptedAt: String) {
        if (failRecord) error("simulated recording failure")
        recordedVersions += termsVersion
        recordedAcceptedAt += deviceAcceptedAt
    }
}

private class FakePendingCloudTermsAcceptanceRepository : PendingCloudTermsAcceptanceRepository {
    private val records = mutableMapOf<String, PendingCloudTermsAcceptance>()
    var failSave = false

    override suspend fun get(localProfileId: String): PendingCloudTermsAcceptance? = records[localProfileId]

    override suspend fun save(acceptance: PendingCloudTermsAcceptance) {
        if (failSave) error("simulated local acceptance persistence failure")
        records[acceptance.localProfileId] = acceptance
    }

    override suspend fun clear(localProfileId: String) {
        records.remove(localProfileId)
    }
}

private class FakeUserRegistry : UserRegistry {
    private val profiles = listOf(
        UserProfile(
            id = "profile-a",
            name = "Profile A",
            createdAt = 0L,
        ),
        UserProfile(
            id = "profile-b",
            name = "Profile B",
            createdAt = 0L,
        ),
    )
    private val activeProfile = MutableStateFlow(profiles.first())

    fun switchTo(profileId: String) {
        activeProfile.value = profiles.first { profile -> profile.id == profileId }
    }

    override fun observeAllProfiles(): Flow<List<UserProfile>> = flowOf(profiles)

    override suspend fun getAllProfiles(): List<UserProfile> = profiles

    override suspend fun createProfile(
        id: String?,
        name: String,
        avatarId: Int?,
    ): UserProfile = error("Not used")

    override suspend fun updateProfile(profile: UserProfile) = Unit

    override suspend fun deleteProfile(profileId: String) = Unit

    override suspend fun getProfile(profileId: String): UserProfile? {
        return profiles.firstOrNull { profile -> profile.id == profileId }
    }

    override fun observeActiveProfile(): Flow<UserProfile?> = activeProfile

    override suspend fun getActiveProfile(): UserProfile = activeProfile.value

    override fun getActiveProfileId(): String = activeProfile.value.id

    override suspend fun setActiveProfile(profileId: String) {
        switchTo(profileId)
    }

    override suspend fun clearActiveProfile() = Unit

    override suspend fun hasProfiles(): Boolean = true

    override fun isProfileActive(): Boolean = true
}

private class FakeSignOutLibraryRepository : SignOutLibraryRepository {
    var preview = SignOutLibraryPreview()
    var removeCalls = 0
    var failRemove = false

    var keepEbooksSeen: Boolean? = null

    override suspend fun preview(keepEbooks: Boolean) = preview

    override suspend fun removeCopiesSafeInCloud(keepEbooks: Boolean): Int {
        keepEbooksSeen = keepEbooks
        if (failRemove) throw IllegalStateException("delete failed")
        removeCalls++
        return preview.removableCopies
    }
}
