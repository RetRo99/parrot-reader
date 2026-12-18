package com.retro99.catalogue.ui.starter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.retro99.catalogue.ui.navigation.CatalogueRouteReferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel

data class StarterBooksViewState(
    val books: List<StarterBook> = emptyList(),
    val destination: StarterBookDestination? = null,
)

@KoinViewModel
class StarterBooksViewModel(
    private val bundled: BundledClassicCatalogue,
    private val references: CatalogueRouteReferences,
) : ViewModel() {
    private val _state = MutableStateFlow(StarterBooksViewState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val books = bundled.books()
            _state.update { it.copy(books = books) }
        }
    }

    fun open(book: StarterBook) {
        if (book !in state.value.books || state.value.destination != null) return
        _state.update { it.copy(destination = starterBookDestination(book, bundled.pageAt(book.address), references)) }
    }

    fun destinationHandled() = _state.update { it.copy(destination = null) }
}
