package com.retro99.home.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.retro99.base.server.LOCAL_SERVER_ID

@Composable
internal fun awaitingSetupReader(
    bookId: String?,
    destination: HomeDestination?,
    conflictBookId: String?,
    request: suspend (String) -> Unit,
    consumed: () -> Unit,
): Boolean {
    if (bookId == null) return false
    val inReader = destination is HomeDestination.Reader && destination.serverId == LOCAL_SERVER_ID && destination.bookUuid == bookId
    val arrived = inReader || conflictBookId == bookId
    LaunchedEffect(bookId, arrived) {
        if (arrived) consumed() else request(bookId)
    }
    return !arrived
}
