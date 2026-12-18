package com.retro99.catalogue.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.retro99.catalogue.ui.publication.*
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun CataloguePublicationScreen(
    sourceId: String,
    publicationRef: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onCatalogueRoot: () -> Unit = {},
    onRead: (String, Boolean) -> Unit = { _, _ -> },
    onCatalogueSettings: () -> Unit = {},
) {
    val viewModel: CatalogueBookViewModel = koinViewModel { parametersOf(sourceId, publicationRef) }
    val page = viewModel.page
    val state by page.state.collectAsState()
    // Other queue jobs can finish while this page is open. Only its exact library copy gets the confirmation.
    val additions = remember(page) { mutableStateListOf<String>() }
    LaunchedEffect(page) { viewModel.additions.collect { additions += it.libraryBookId } }
    val justAdded = (state.action as? BookMainAction.Done)?.let { it.libraryBookId in additions } == true
    DisposableEffect(viewModel, state.book) { viewModel.visible(); onDispose { viewModel.hidden() } }
    val uri = LocalUriHandler.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { page.onReturn() }
    LaunchedEffect(state.closed) { if (state.closed) onBack() }
    LaunchedEffect(state.navigation) {
        when (val navigation = state.navigation) {
            BookNavigation.CatalogueRoot -> onCatalogueRoot()
            is BookNavigation.Read -> onRead(navigation.libraryBookId, navigation.audiobook)
            null -> return@LaunchedEffect
        }
        page.navigationHandled()
    }
    if (state.closed) return
    CatalogueBookContentScreen(sourceId, state, CatalogueBookActions(
            onBack = onBack, onDownload = page::download, onFiles = page::openFiles, onCloseFiles = page::closeFiles, onChooseFile = page::chooseFile,
            onCancel = page::cancelDownload, onRead = page::readNow, onFailureAction = page::failureAction,
            onProvider = { link -> runCatching { uri.openUri(link) } }, onSignIn = page::signIn, onDismissSignIn = page::dismissSignIn, onConfirmPlainHttp = page::confirmPlainHttp, onDeclinePlainHttp = page::declinePlainHttp,
            onConfirmLocalNetwork = page::confirmLocalNetwork, onDismissLocalNetwork = page::dismissLocalNetwork,
            onRetryLoad = page::retryLoad, onCatalogueSettings = onCatalogueSettings,
        ), modifier, justAdded = justAdded)
}
