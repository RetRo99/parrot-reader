package com.retro99.catalogue.ui.add

import androidx.lifecycle.ViewModel
import com.retro99.server.api.CatalogueAccountEditor
import com.retro99.server.api.CatalogueConnectionResult
import com.retro99.server.api.CatalogueConnectionValidator
import com.retro99.server.api.WebdavConnectionValidator
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.addServerWithPendingAccess
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [CatalogueAddressValidator::class])
class RepositoryCatalogueAddressValidator(
    @Provided private val validator: CatalogueConnectionValidator,
) : CatalogueAddressValidator {
    override suspend fun validate(address: String, account: OpdsAccountDetails?): CatalogueValidation {
        val result = validator.validate(address, account)
        return when (result) {
            is CatalogueConnectionResult.Accepted -> CatalogueValidation.Accepted(result.title)
            CatalogueConnectionResult.WebPage -> CatalogueValidation.WebPage
            CatalogueConnectionResult.Unreachable -> CatalogueValidation.Unreachable
            CatalogueConnectionResult.NotCatalogue -> CatalogueValidation.NotCatalogue
            CatalogueConnectionResult.Forbidden -> CatalogueValidation.Forbidden
            CatalogueConnectionResult.ServerTrouble -> CatalogueValidation.ServerTrouble
            CatalogueConnectionResult.NeedsBasic -> CatalogueValidation.NeedsBasic
            is CatalogueConnectionResult.UnsupportedSignIn -> CatalogueValidation.Unsupported(rootAnswered401 = result.rootAnswered401)
            CatalogueConnectionResult.CertificateFailure -> CatalogueValidation.CertificateFailure
            CatalogueConnectionResult.InvalidCredentials -> CatalogueValidation.InvalidCredentials
        }
    }
}

/** The add flow's validator for a WebDAV server. */
interface WebdavAddressValidator : CatalogueAddressValidator

@Single(binds = [WebdavAddressValidator::class])
class RepositoryWebdavAddressValidator(
    @Provided private val validator: WebdavConnectionValidator,
) : WebdavAddressValidator {
    override suspend fun validate(address: String, account: OpdsAccountDetails?): CatalogueValidation =
        when (val result = validator.validate(address, account)) {
            is CatalogueConnectionResult.Accepted -> CatalogueValidation.Accepted(null)
            CatalogueConnectionResult.WebPage -> CatalogueValidation.WebPage
            CatalogueConnectionResult.Unreachable -> CatalogueValidation.Unreachable
            CatalogueConnectionResult.NotCatalogue -> CatalogueValidation.NotCatalogue
            CatalogueConnectionResult.Forbidden -> CatalogueValidation.Forbidden
            CatalogueConnectionResult.ServerTrouble -> CatalogueValidation.ServerTrouble
            CatalogueConnectionResult.NeedsBasic -> CatalogueValidation.NeedsBasic
            is CatalogueConnectionResult.UnsupportedSignIn -> CatalogueValidation.Unsupported(rootAnswered401 = result.rootAnswered401)
            CatalogueConnectionResult.CertificateFailure -> CatalogueValidation.CertificateFailure
            CatalogueConnectionResult.InvalidCredentials -> CatalogueValidation.InvalidCredentials
        }
}

/** The add flow's store for a WebDAV server. */
interface WebdavAddStore : CatalogueAddStore

@Single(binds = [WebdavAddStore::class])
class RegistryWebdavAddStore(
    @Provided registry: ServerRegistry,
    @Provided accountEditor: CatalogueAccountEditor,
) : WebdavAddStore {
    private val store = RegistrySourceAdder(registry, accountEditor, ServerType.Webdav)
    override suspend fun existingAddresses(): Set<String> = store.existingAddresses()
    override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String = store.add(name, address, account, false, null)
}

@Single(binds = [CatalogueAddStore::class])
class RegistryCatalogueAddStore(
    @Provided registry: ServerRegistry,
    @Provided accountEditor: CatalogueAccountEditor,
) : CatalogueAddStore {
    private val store = RegistrySourceAdder(registry, accountEditor, ServerType.Opds)

    override suspend fun existingAddresses(): Set<String> = store.existingAddresses()

    override suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String = store.add(name, address, account, false, null)

    override suspend fun addPresetValidated(name: String, address: String, account: OpdsAccountDetails?, listEntriesAreBooks: Boolean, searchTemplate: String?): String = store.add(name, address, account, listEntriesAreBooks, searchTemplate)
}

/** Adds a catalogue source of one [type] to the registry, with its account; a failed write leaves nothing behind. */
internal class RegistrySourceAdder(
    private val registry: ServerRegistry,
    private val accountEditor: CatalogueAccountEditor,
    private val type: ServerType,
) {
    private val addMutex = Mutex()

    suspend fun existingAddresses(): Set<String> = registry.getAllServers()
        .filter { it.type == type }
        .mapTo(mutableSetOf()) { it.baseUrl }

    suspend fun add(name: String, address: String, account: OpdsAccountDetails?, listEntriesAreBooks: Boolean, searchTemplate: String?): String = addMutex.withLock {
        if (existingAddresses().any { it == address }) throw DuplicateCatalogueAddressException()
        val source = registry.addServerWithPendingAccess(name, type, address)
        try {
            currentCoroutineContext().ensureActive()
            if (listEntriesAreBooks || searchTemplate != null) registry.updateServer(source.copy(listEntriesAreBooks = listEntriesAreBooks, searchTemplate = searchTemplate))
            if (account != null) accountEditor.saveAccount(source.id, account)
            currentCoroutineContext().ensureActive()
            source.id
        } catch (failure: Exception) {
            // A failed account write or cancellation must not leave a partial source behind.
            withContext(NonCancellable) { runCatching { registry.removeServer(source.id) } }
            throw failure
        }
    }
}

@KoinViewModel
class CatalogueAddViewModel(
    @Provided validator: CatalogueAddressValidator,
    @Provided store: CatalogueAddStore,
    @InjectedParam initialAddress: String,
    @InjectedParam initialNeedsAccount: Boolean,
    @InjectedParam initialUsername: String,
    @InjectedParam private val presetName: String?,
) : ViewModel() {
    val flow = CatalogueAddFlow(
        validator = validator,
        store = store,
        allowHttp = CatalogueHttpPolicy.allowHttp,
        initialAddress = initialAddress,
        needsAccount = initialNeedsAccount,
        username = initialUsername,
    )

    suspend fun submit() {
        val name = presetName
        if (name == null) flow.submit() else flow.submit(name)
    }

    suspend fun addWithoutAccount() {
        val name = presetName
        if (name == null) flow.addWithoutAccount() else flow.addWithoutAccount(name)
    }

    suspend fun confirmHttp() {
        val name = presetName
        if (name == null) flow.confirmHttp() else flow.confirmHttp(name)
    }
    fun cancel() = flow.cancel()
}
