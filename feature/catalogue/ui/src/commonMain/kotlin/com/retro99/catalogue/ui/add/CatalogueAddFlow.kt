package com.retro99.catalogue.ui.add

import com.retro99.catalogue.domain.AcquisitionState
import com.retro99.base.server.ServerAddress
import com.retro99.base.server.isLocalNetworkHost
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerType
import com.retro99.server.api.headersAfterAddressChange
import com.retro99.server.api.withPendingServerAccess
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import retro99.network.api.SuppressBrowserReachabilityNotice

/** One bounded fetch of the feed URL entered on Add a library. */
fun interface CatalogueAddressValidator {
    suspend fun validate(address: String, account: OpdsAccountDetails?): CatalogueValidation
}

/** The only persistence edge used by the add flow. Implementations save accounts via the editor. */
interface CatalogueAddStore {
    suspend fun existingAddresses(): Set<String>
    suspend fun addValidated(name: String, address: String, account: OpdsAccountDetails?): String
    suspend fun addPresetValidated(name: String, address: String, account: OpdsAccountDetails?, listEntriesAreBooks: Boolean, searchTemplate: String?): String = addValidated(name, address, account)
}

sealed interface CatalogueValidation {
    data class Accepted(val title: String? = null) : CatalogueValidation
    data object WebPage : CatalogueValidation
    data object Unreachable : CatalogueValidation
    data object NotCatalogue : CatalogueValidation
    data object Forbidden : CatalogueValidation
    data object ServerTrouble : CatalogueValidation
    data object NeedsBasic : CatalogueValidation
    data class Unsupported(val rootAnswered401: Boolean) : CatalogueValidation
    data object CertificateFailure : CatalogueValidation
    data object InvalidCredentials : CatalogueValidation
}

enum class CatalogueAddPhase { Idle, Checking, SigningIn }

class DuplicateCatalogueAddressException : IllegalStateException("Duplicate catalogue address")

enum class CatalogueAddError {
    WebPage,
    Unreachable,
    NotCatalogue,
    Forbidden,
    ServerTrouble,
    SignInNeeded,
    WrongCredentials,
    DuplicateAddress,
    SaveFailed,
}

enum class CatalogueAddDialog {
    /** The secure address did not answer: asks before anything is sent without encryption. */
    TryHttp,
    /** An address being edited did not answer (down or slow): offered to be saved anyway. */
    SaveUnreachable,
    HttpWarning,
    HttpBlocked,
    PasswordHttp,

    /** A WebDAV server on the local network over plain http, with an account: asked before the password is sent anywhere. */
    PasswordHttpLocal,
    PasswordHttpBlocked,
    Certificate,
    Unsupported,
    UnsupportedBlocked,
}

data class CatalogueAddViewState(
    val address: String = "",
    val needsAccount: Boolean = false,
    val username: String = "",
    val password: String = "",
    val phase: CatalogueAddPhase = CatalogueAddPhase.Idle,
    val error: CatalogueAddError? = null,
    val dialog: CatalogueAddDialog? = null,
    val addedSourceId: String? = null,
    val focusAddress: Boolean = false,
    /** Why the typed address cannot be one; set when Add is pressed, never while typing. */
    val addressProblem: AddressProblem? = null,
    /** Typed in Advanced: sent to the typed address while it is checked, saved with the new catalogue. */
    val headers: List<com.retro99.server.api.ServerHeader> = emptyList(),
    val localAddress: String? = null,
    /** The store is writing the checked source: leaving is not offered and cannot cancel it (the write ends in success or in the form's error). */
    val saving: Boolean = false,
) {
    override fun toString(): String =
        "CatalogueAddViewState(address=$address, needsAccount=$needsAccount, username=$username, password=***, " +
            "phase=$phase, error=$error, dialog=$dialog, addedSourceId=$addedSourceId, focusAddress=$focusAddress)"

    val isEditable: Boolean get() = phase == CatalogueAddPhase.Idle && dialog == null && addedSourceId == null
}

/**
 * Whether the form holds anything the person typed since it [opened]: the address, the account, headers or the local address.
 * Opening the account fields or switching WebDAV's account switch alone is not input (D10).
 */
fun CatalogueAddViewState.differsFrom(opened: CatalogueAddViewState): Boolean =
    address.trim() != opened.address.trim() || username != opened.username || password != opened.password ||
        headers != opened.headers || localAddress != opened.localAddress

/**
 * Testable state holder for adding a catalogue. It does not write anything until the first page
 * has been validated and any required confirmation has been given.
 */
class CatalogueAddFlow(
    private val validator: CatalogueAddressValidator,
    private val store: CatalogueAddStore,
    private val allowHttp: Boolean,
    initialAddress: String = "",
    needsAccount: Boolean = false,
    username: String = "",
    private val listEntriesAreBooks: Boolean = false,
    private val searchTemplate: String? = null,
    /** An edited address that does not answer can still be saved, after the person says so. */
    private val saveWhenUnreachable: Boolean = false,
    /** What is being added: an OPDS catalogue, or a WebDAV server (whose account may also go over plain http on the local network). */
    val kind: ServerType = ServerType.Opds,
) {
    private val _state = MutableStateFlow(
        CatalogueAddViewState(
            address = initialAddress,
            needsAccount = needsAccount,
            username = username,
        ),
    )
    val state: StateFlow<CatalogueAddViewState> = _state.asStateFlow()

    private var generation = 0L
    private var activeJob: Job? = null
    private var validatedHttpWithoutAccount = false
    private var validatedCatalogueName: String? = null
    private var bareAddress: String? = null
    /** The address and account the person was asked about, and the one they agreed to send a password to over plain http. */
    private var askedLocalHttp: Triple<String, String, String>? = null
    private var agreedLocalHttp: Triple<String, String, String>? = null

    fun updateAddress(value: String) = edit {
        validatedHttpWithoutAccount = false
        copy(address = value, error = null, addressProblem = null, focusAddress = false, headers = headersAfterAddressChange(headers, address, value))
    }
    fun updateNeedsAccount(value: Boolean) = edit {
        copy(needsAccount = value, error = null, password = if (value) password else "")
    }

    /** "Remove account details" on the OPDS form: both fields are cleared and closed, and the "asks for an account" note goes. Nothing was saved. */
    fun removeAccountDetails() = edit { copy(needsAccount = false, username = "", password = "", error = null) }

    fun updateAccess(headers: List<com.retro99.server.api.ServerHeader>, localAddress: String?) = edit { copy(headers = headers, localAddress = localAddress) }
    fun updateUsername(value: String) = edit { copy(username = value, error = null) }
    fun updatePassword(value: String) = edit { copy(password = value, error = null) }

    suspend fun submit(name: String? = null) {
        val before = _state.value
        // opds:// is taken like a bare host: https:// first, then http:// where allowed.
        val typed = before.address.trim().let { if (it.startsWith("opds://", ignoreCase = true)) it.drop("opds://".length) else it }
        if (!before.isEditable || typed.isEmpty()) return
        addressProblem(before.address)?.let { problem ->
            _state.value = before.copy(addressProblem = problem, error = null, focusAddress = true)
            return
        }
        // As the server forms promise: without http:// or https://, https:// is tried first, then http:// where it is allowed.
        val bare = typed.takeIf { !it.contains("://") }
        val address = if (bare != null) "https://$bare" else typed
        // Account details opened and left empty are no account: an OPDS catalogue is not asked with blank details.
        val usesAccount = before.needsAccount && (kind != ServerType.Opds || before.username.isNotBlank() || before.password.isNotBlank())
        val attempt = ++generation
        val job = currentCoroutineContext()[Job]
        activeJob = job
        validatedCatalogueName = null
        _state.value = before.copy(address = address, phase = CatalogueAddPhase.Checking, error = null, addressProblem = null, dialog = null, focusAddress = false)
        try {
            if (address in store.existingAddresses()) {
                finish(attempt) { copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.DuplicateAddress, focusAddress = true) }
                return
            }

            val plainHttp = address.startsWith("http://", ignoreCase = true)
            val secureHttps = address.startsWith("https://", ignoreCase = true)
            if (!plainHttp && !secureHttps) {
                finish(attempt) { copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.Unreachable, focusAddress = true) }
                return
            }
            if (plainHttp && !allowHttp) {
                finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.HttpBlocked) }
                return
            }

            // Basic credentials are never passed to the validator for a cleartext address.
            val localHttpAccount = kind == ServerType.Webdav && plainHttp && isLocalNetworkHost(hostOf(address))
            // The password goes over plain http only after the person says so for this address and account; until then nothing is sent or saved.
            val localHttpKey = Triple(address, before.username, before.password)
            if (localHttpAccount && usesAccount && agreedLocalHttp != localHttpKey) {
                askedLocalHttp = localHttpKey
                finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.PasswordHttpLocal) }
                return
            }
            val account = if (usesAccount && (secureHttps || localHttpAccount)) {
                OpdsAccountDetails(before.username, before.password)
            } else {
                null
            }
            if (account != null) {
                finish(attempt) { copy(phase = CatalogueAddPhase.SigningIn) }
            }
            val canOfferHttp = bare != null && allowHttp && secureHttps
            val answer = withTimeoutOrNull(com.retro99.server.api.PublicCatalogueSources.CHECK_TIMEOUT_MILLIS) {
                withAccess(address) {
                    if (canOfferHttp) withContext(SuppressBrowserReachabilityNotice()) {
                        validator.validate(address, account)
                    } else validator.validate(address, account)
                }
            }
            if (answer == null) {
                finish(attempt) { copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.Unreachable, focusAddress = true) }
                return
            }
            currentCoroutineContext().ensureActive()
            if (attempt != generation) return

            when (answer) {
                is CatalogueValidation.Accepted -> {
                    validatedCatalogueName = name ?: answer.title.catalogueNameOrNull()
                    when {
                        // A WebDAV server on the home network is added with its account: the password stays on that network.
                        localHttpAccount && account != null -> persist(attempt, catalogueName(name, address), address, account)
                        plainHttp && usesAccount -> {
                            validatedHttpWithoutAccount = true
                            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.PasswordHttp) }
                        }
                        plainHttp -> {
                            validatedHttpWithoutAccount = true
                            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.HttpWarning) }
                        }
                        else -> persist(attempt, catalogueName(name, address), address, account)
                    }
                }
                CatalogueValidation.WebPage -> finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.WebPage, focusAddress = true)
                }
                // Nothing goes out over http until the person agrees; a certificate problem never offers it.
                CatalogueValidation.Unreachable -> if (canOfferHttp) {
                    bareAddress = bare
                    finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.TryHttp) }
                } else if (saveWhenUnreachable) {
                    finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.SaveUnreachable) }
                } else finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.Unreachable, focusAddress = true)
                }
                CatalogueValidation.NotCatalogue -> finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.NotCatalogue, focusAddress = true)
                }
                CatalogueValidation.Forbidden -> finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.Forbidden, focusAddress = true)
                }
                CatalogueValidation.ServerTrouble -> finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.ServerTrouble, focusAddress = true)
                }
                CatalogueValidation.NeedsBasic -> if (plainHttp && !(kind == ServerType.Webdav && isLocalNetworkHost(hostOf(address)))) {
                    finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.PasswordHttpBlocked) }
                } else {
                    finish(attempt) {
                        copy(
                            phase = CatalogueAddPhase.Idle,
                            needsAccount = true,
                            error = CatalogueAddError.SignInNeeded,
                            focusAddress = true,
                        )
                    }
                }
                is CatalogueValidation.Unsupported -> finish(attempt) {
                    copy(
                        phase = CatalogueAddPhase.Idle,
                        dialog = if (answer.rootAnswered401) CatalogueAddDialog.UnsupportedBlocked else CatalogueAddDialog.Unsupported,
                    )
                }
                CatalogueValidation.CertificateFailure -> finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, dialog = CatalogueAddDialog.Certificate)
                }
                CatalogueValidation.InvalidCredentials -> finish(attempt) {
                    copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.WrongCredentials, password = "", focusAddress = false)
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: DuplicateCatalogueAddressException) {
            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.DuplicateAddress) }
        } catch (_: Exception) {
            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.SaveFailed, focusAddress = true) }
        } finally {
            if (attempt == generation) activeJob = null
        }
    }

    /** Yes to "Try without encryption?": only now is the http address asked, and the cleartext warning follows. */
    suspend fun tryWithoutEncryption(name: String? = null) {
        val bare = bareAddress ?: return
        if (_state.value.dialog != CatalogueAddDialog.TryHttp) return
        bareAddress = null
        _state.update { it.copy(address = "http://$bare", dialog = null) }
        submit(name)
    }

    /** Yes to "Save the address anyway?" for an address that did not answer. */
    suspend fun confirmSaveUnreachable(name: String? = null) {
        if (_state.value.dialog != CatalogueAddDialog.SaveUnreachable) return
        persist(generation, catalogueName(name, _state.value.address), _state.value.address, null)
    }

    /** Yes to [CatalogueAddDialog.PasswordHttpLocal]. */
    suspend fun confirmPasswordHttpLocal(name: String? = null) {
        val state = _state.value
        if (state.dialog != CatalogueAddDialog.PasswordHttpLocal || askedLocalHttp != Triple(state.address.trim(), state.username, state.password)) return
        agreedLocalHttp = askedLocalHttp
        _state.update { it.copy(dialog = null) }
        submit(name)
    }

    suspend fun confirmHttp(name: String? = null) {
        if (_state.value.dialog != CatalogueAddDialog.HttpWarning || !validatedHttpWithoutAccount) return
        persist(generation, catalogueName(name, _state.value.address), _state.value.address, null)
    }

    suspend fun addWithoutAccount(name: String? = null) {
        val dialog = _state.value.dialog
        if (dialog != CatalogueAddDialog.PasswordHttp && dialog != CatalogueAddDialog.Unsupported) return
        if (dialog == CatalogueAddDialog.PasswordHttp && !validatedHttpWithoutAccount) return
        persist(generation, catalogueName(name, _state.value.address), _state.value.address, null)
    }

    fun changeAddress() {
        val dialog = _state.value.dialog
        if (dialog != CatalogueAddDialog.PasswordHttp &&
            dialog != CatalogueAddDialog.PasswordHttpBlocked &&
            dialog != CatalogueAddDialog.HttpBlocked
        ) return
        _state.update { it.copy(dialog = null, focusAddress = true) }
    }

    fun confirmDialogPrimary() {
        // The blocked and certificate dialogs have no continuation; the single action returns to Add.
        if (_state.value.dialog in setOf(CatalogueAddDialog.UnsupportedBlocked, CatalogueAddDialog.Certificate, CatalogueAddDialog.HttpBlocked)) {
            _state.update { it.copy(dialog = null, focusAddress = true) }
        }
    }

    fun dismissDialog() = _state.update { it.copy(dialog = null) }

    /** Cancels the request and invalidates even a result from a non-cooperative validator. Once the save has started it is left to finish. */
    fun cancel() {
        if (_state.value.saving) return
        generation++
        activeJob?.cancel(CancellationException("Catalogue add cancelled"))
        activeJob = null
        _state.update { it.copy(phase = CatalogueAddPhase.Idle, dialog = null, focusAddress = false) }
    }

    private suspend fun persist(attempt: Long, name: String, address: String, account: OpdsAccountDetails?) {
        if (attempt != generation) return
        _state.update { it.copy(saving = true) }
        try {
            val sourceId = withAccess(address) {
                if (listEntriesAreBooks || searchTemplate != null) store.addPresetValidated(name, address, account, listEntriesAreBooks, searchTemplate) else store.addValidated(name, address, account)
            }
            // No ensureActive here: a committed source must reach addedSourceId.
            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = null, addedSourceId = sourceId, error = null) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: DuplicateCatalogueAddressException) {
            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, dialog = null, error = CatalogueAddError.DuplicateAddress, focusAddress = true) }
        } catch (_: Exception) {
            finish(attempt) { copy(phase = CatalogueAddPhase.Idle, error = CatalogueAddError.SaveFailed, focusAddress = true) }
        } finally {
            _state.update { it.copy(saving = false) }
        }
    }

    /** [call] with the headers and local address typed in Advanced (see pendingServerAccess); nothing typed leaves it as it is. */
    private suspend fun <T> withAccess(address: String, call: suspend () -> T): T {
        val state = _state.value
        if (state.headers.isEmpty() && state.localAddress == null) return call()
        return withPendingServerAccess(kind, address, state.headers, state.localAddress, call)
    }

    private fun edit(transform: CatalogueAddViewState.() -> CatalogueAddViewState) {
        _state.update { current -> if (current.isEditable) current.transform() else current }
    }

    private fun finish(attempt: Long, transform: CatalogueAddViewState.() -> CatalogueAddViewState) {
        if (attempt == generation) _state.update(transform)
    }

    private fun catalogueName(override: String?, address: String): String =
        (override.catalogueNameOrNull() ?: validatedCatalogueName.catalogueNameOrNull() ?: hostName(address))
            .take(MAX_CATALOGUE_NAME_LENGTH)

    // The transport connects with the same parser, so a local address after a '#', '?' or '@' cannot pass for the host.
    private fun hostOf(address: String): String = ServerAddress.host(address).orEmpty()

    private fun hostName(address: String): String = address.trim()
        .removeScheme()
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('@')
        .lowercase()
        .removePrefix("www.")
        .ifBlank { if (kind == ServerType.Webdav) "WebDAV" else "Book catalogue" }

    private fun String?.catalogueNameOrNull(): String? = this?.trim()?.take(MAX_CATALOGUE_NAME_LENGTH)?.takeIf { it.isNotEmpty() }

    private fun String.removeScheme(): String = when {
        startsWith("https://", ignoreCase = true) -> drop("https://".length)
        startsWith("http://", ignoreCase = true) -> drop("http://".length)
        else -> this
    }

    private companion object {
        const val MAX_CATALOGUE_NAME_LENGTH = 60
    }
}

/** Waiting, running, failed and interrupted rows remain actionable in Downloads. */
fun activeOrFailedCatalogueDownloads(states: List<AcquisitionState>): Int = states.count { state ->
    state == AcquisitionState.Waiting || state.isRunning || state is AcquisitionState.Failed || state == AcquisitionState.Interrupted
}

/** Why a typed address cannot be one (QA-BUG-2419); blank has no reason, the button is just dimmed. */
enum class AddressProblem { HasSpaces, WrongScheme, NoHost }

private val colonScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:(?!//)(?!\\d+(?:[/?#]|$))")

private val schemePrefix = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")

/** Null when what was typed can be an address: any host-like value, with or without http, https or opds, or blank. */
fun addressProblem(typed: String): AddressProblem? {
    val text = typed.trim()
    if (text.isEmpty()) return null
    if (text.any(Char::isWhitespace)) return AddressProblem.HasSpaces
    val scheme = schemePrefix.find(text)
    if (scheme != null && scheme.groupValues[1].lowercase() !in setOf("http", "https", "opds")) return AddressProblem.WrongScheme
    // "word:" not followed by // or by a port is another scheme (ftp:x, mailto:x@y, javascript:...); nas:8080 and [::1]:8080 are hosts.
    if (scheme == null && colonScheme.containsMatchIn(text)) return AddressProblem.WrongScheme
    val host = text.removeRange(0, scheme?.value?.length ?: 0).substringBefore('/').substringBefore('?')
    return if (host.isEmpty() || host.startsWith(".") || host.startsWith(":")) AddressProblem.NoHost else null
}

/** Whether "Add catalogue" can be pressed for what was typed: not blank and no problem. */
fun addressLooksLikeOne(typed: String): Boolean = typed.isNotBlank() && addressProblem(typed) == null
