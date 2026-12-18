package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_search_field
import resources.translations.book_search_for
import resources.translations.reader_find_clear

/**
 * The one field in Chapters (QA-BUG-2297, 2397). Typing filters the chapter list by title as you go, and the first
 * row under the field searches the book for the same words, so a chapter not named in its text is still found.
 * With nothing typed, [content] (the chapter list) shows.
 */
@Composable
internal fun ChaptersFind(
    toc: List<TocItemUiModel>,
    isEink: Boolean,
    onSearchBook: (String) -> Unit,
    onNavigateToHref: (String) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    val typed = query.trim()
    // E-ink: the list filters when you submit, not on every keystroke (it redraws slowly); the book-search row is always there.
    val filter = if (isEink) submitted.takeIf { typed.isNotEmpty() }.orEmpty() else typed
    val matches = remember(toc, filter) { if (filter.isEmpty()) emptyList() else filterTocByTitle(toc, filter) }
    Column(modifier) {
        ChaptersFindField(
            query,
            onChange = { query = it },
            onSubmit = {
                if (typed.isEmpty()) return@ChaptersFindField
                if (isEink) submitted = typed else onSearchBook(typed)
            },
        )
        if (typed.isNotEmpty()) SearchBookRow(typed) { onSearchBook(typed) }
        if (filter.isEmpty()) {
            content()
        } else {
            ContentsSearchResults(toc, matches, isEink, onNavigateToHref, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
private fun ChaptersFindField(query: String, onChange: (String) -> Unit, onSubmit: () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(14.dp)
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = Ember.type.meta.copy(color = colors.ink, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        modifier = Modifier.noSessionReplay()
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp)
            .height(48.dp)
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxSize()
                    .background(colors.bg, shape)
                    .border(if (focused) 2.dp else 1.dp, if (focused) colors.accent else colors.chipBorder, shape)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, null, tint = colors.ink2, modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    if (query.isEmpty()) {
                        Text(stringResource(StringRes.book_search_field), style = Ember.type.meta.copy(fontSize = 16.sp), color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Close, stringResource(StringRes.reader_find_clear), tint = colors.ink2, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
    )
}

/** "Search the book for “query”": 52 dp, the first row under the field. */
@Composable
private fun SearchBookRow(query: String, onClick: () -> Unit) {
    val colors = Ember.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = colors.accentText, modifier = Modifier.size(20.dp))
        Text(
            stringResource(StringRes.book_search_for, query),
            color = colors.accentText,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/** What "Search the book" does from Chapters: open Search, then run the typed words (submitOnly: Submit runs it once). */
internal fun bookSearchIntents(query: String): List<ReaderIntent> =
    listOf(ReaderIntent.SelectBookTab(BookTab.SEARCH), ReaderIntent.SearchBook(query, submitOnly = true), ReaderIntent.SubmitBookSearch)
