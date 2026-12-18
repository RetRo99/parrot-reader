package com.retro99.login.ui.login

import com.retro99.base.server.ServerType
import com.retro99.base.server.isCatalogue

/** Which form fields a server type needs: Dropbox signs in in the browser, a catalogue is added on its own page. */
internal data class LoginFields(val address: Boolean, val username: Boolean, val password: Boolean)

internal fun loginFieldsFor(type: ServerType): LoginFields = when {
    type == ServerType.Dropbox -> LoginFields(address = false, username = false, password = false)
    type.isCatalogue -> LoginFields(address = true, username = false, password = false)
    else -> LoginFields(address = true, username = true, password = true)
}

/** The first thing a disabled Sign in is waiting for, in form order. */
internal enum class SignInMissing { Address, Username, Password }

/** Only a field the form shows can be missing (a Dropbox form has none, a catalogue form only the address). */
internal fun signInMissing(fields: LoginFields, address: String, username: String, password: String): SignInMissing? = when {
    fields.address && address.isBlank() -> SignInMissing.Address
    fields.username && username.isBlank() -> SignInMissing.Username
    fields.password && password.isBlank() -> SignInMissing.Password
    else -> null
}

/** The server types the dropdown offers; WebDAV and Dropbox only where they can be added. */
internal fun serverTypeChoices(webdav: Boolean, dropbox: Boolean): List<ServerType> =
    listOfNotNull(
        ServerType.Storyteller,
        ServerType.Audiobookshelf,
        ServerType.Opds,
        ServerType.Webdav.takeIf { webdav },
        ServerType.Dropbox.takeIf { dropbox },
    )
