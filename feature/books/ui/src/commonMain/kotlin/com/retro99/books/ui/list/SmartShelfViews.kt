package com.retro99.books.ui.list

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCheckboxRow
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.emberDialogKeyFact
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.SmartRule
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.SmartValues
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.smartField
import com.retro99.books.domain.smartRulesFit
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.smartValue
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_filter_audiobook
import resources.translations.books_filter_readaloud
import resources.translations.edit_details_discard
import resources.translations.edit_details_discard_title
import resources.translations.general_cancel
import resources.translations.shelves_books
import resources.translations.shelves_new_helper
import resources.translations.shelves_new_helper_synced
import resources.translations.shelves_smart_add_rule
import resources.translations.shelves_smart_added_30
import resources.translations.shelves_smart_added_7
import resources.translations.shelves_smart_added_90
import resources.translations.shelves_smart_added_year
import resources.translations.shelves_smart_and
import resources.translations.shelves_smart_count
import resources.translations.shelves_smart_count_capped
import resources.translations.shelves_smart_create
import resources.translations.shelves_delete
import resources.translations.shelves_smart_delete
import resources.translations.shelves_smart_delete_body_n
import resources.translations.shelves_smart_delete_title
import resources.translations.shelves_smart_edit_rules
import resources.translations.shelves_smart_edit_title
import resources.translations.shelves_smart_empty_body
import resources.translations.shelves_smart_empty_title
import resources.translations.shelves_smart_field_added
import resources.translations.shelves_smart_field_author
import resources.translations.shelves_smart_field_format
import resources.translations.shelves_smart_field_series
import resources.translations.shelves_smart_field_source
import resources.translations.shelves_smart_field_state
import resources.translations.shelves_smart_field_tag
import resources.translations.shelves_smart_format_ebook
import resources.translations.shelves_smart_helper
import resources.translations.shelves_smart_manage_edit_sub
import resources.translations.shelves_smart_manage_sub
import resources.translations.shelves_smart_manage_sub_local
import resources.translations.shelves_smart_match
import resources.translations.shelves_smart_match_all
import resources.translations.shelves_smart_match_any
import resources.translations.shelves_smart_match_all_explain
import resources.translations.shelves_smart_match_any_explain
import org.jetbrains.compose.resources.StringResource
import resources.translations.shelves_smart_match_by
import resources.translations.shelves_smart_name_error
import resources.translations.shelves_smart_new_title
import resources.translations.shelves_smart_none_match
import resources.translations.shelves_smart_or
import resources.translations.shelves_smart_rule_add
import resources.translations.shelves_smart_rule_footer
import resources.translations.shelves_smart_rule_is
import resources.translations.shelves_smart_rule_remove
import resources.translations.shelves_smart_rule_save
import resources.translations.shelves_smart_rule_sheet_sub
import resources.translations.shelves_smart_save
import resources.translations.shelves_smart_search
import resources.translations.shelves_smart_source_abs
import resources.translations.shelves_smart_source_dropbox
import resources.translations.shelves_smart_source_cloud
import resources.translations.shelves_smart_source_device
import resources.translations.shelves_smart_source_storyteller
import resources.translations.shelves_smart_state_finished
import resources.translations.shelves_smart_state_not_started
import resources.translations.shelves_smart_state_reading
import resources.translations.shelves_smart_summary_prefix
import resources.translations.shelves_smart_too_big
import resources.translations.shelves_name

/** The fields in the order the rule sheet offers them. */
private val SMART_FIELDS = SmartField.entries

@Composable
internal fun smartFieldLabel(field: SmartField): String = stringResource(
    when (field) {
        SmartField.Author -> StringRes.shelves_smart_field_author
        SmartField.Series -> StringRes.shelves_smart_field_series
        SmartField.Tag -> StringRes.shelves_smart_field_tag
        SmartField.Format -> StringRes.shelves_smart_field_format
        SmartField.State -> StringRes.shelves_smart_field_state
        SmartField.Source -> StringRes.shelves_smart_field_source
        SmartField.Added -> StringRes.shelves_smart_field_added
    },
)

/** The words for a stored value; names (author, series, tag) are themselves. */
@Composable
internal fun smartValueLabel(field: SmartField, value: String): String {
    val res = when (field) {
        SmartField.Format -> when (value) {
            SmartValues.FORMAT_EBOOK -> StringRes.shelves_smart_format_ebook
            SmartValues.FORMAT_AUDIOBOOK -> StringRes.books_filter_audiobook
            SmartValues.FORMAT_READALOUD -> StringRes.books_filter_readaloud
            else -> null
        }
        SmartField.State -> when (value) {
            SmartValues.STATE_NOT_STARTED -> StringRes.shelves_smart_state_not_started
            SmartValues.STATE_READING -> StringRes.shelves_smart_state_reading
            SmartValues.STATE_FINISHED -> StringRes.shelves_smart_state_finished
            else -> null
        }
        SmartField.Source -> when (value) {
            SmartValues.SOURCE_DEVICE -> StringRes.shelves_smart_source_device
            SmartValues.SOURCE_CLOUD -> StringRes.shelves_smart_source_cloud
            SmartValues.SOURCE_STORYTELLER -> StringRes.shelves_smart_source_storyteller
            SmartValues.SOURCE_ABS -> StringRes.shelves_smart_source_abs
            SmartValues.SOURCE_DROPBOX -> StringRes.shelves_smart_source_dropbox
            else -> null
        }
        SmartField.Added -> when (value) {
            "7" -> StringRes.shelves_smart_added_7
            "30" -> StringRes.shelves_smart_added_30
            "90" -> StringRes.shelves_smart_added_90
            "365" -> StringRes.shelves_smart_added_year
            else -> null
        }
        else -> null
    }
    return res?.let { stringResource(it) } ?: value
}

/** "Author is Jane Austen, and reading state is Not started" (", or" for Any). */
@Composable
internal fun smartRulesText(shelf: SmartShelf): String {
    val joiner = stringResource(if (shelf.matchAll) StringRes.shelves_smart_and else StringRes.shelves_smart_or)
    val parts = shelf.rules.mapIndexedNotNull { index, rule ->
        val field = rule.smartField ?: return@mapIndexedNotNull null
        val label = smartFieldLabel(field).let { if (index == 0) it else it.lowercase() }
        val values = rule.values.map { smartValueLabel(field, it) }.joinToString(", ")
        stringResource(StringRes.shelves_smart_rule_is, label) + " " + values
    }
    return parts.joinToString("$joiner ")
}

/** Under the heading of a picked smart shelf: what it matches, and "Edit rules". */
@Composable
internal fun SmartShelfSummary(shelf: SmartShelf, onEditRules: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.FilterList, contentDescription = null, modifier = Modifier.size(16.dp), tint = Ember.colors.ink2)
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(StringRes.shelves_smart_summary_prefix) + " · " + smartRulesText(shelf),
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = Ember.colors.ink2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onEditRules != null) EmberButton(
            text = stringResource(StringRes.shelves_smart_edit_rules),
            onClick = onEditRules,
            style = EmberButtonStyle.Text,
            compact = true,
        )
    }
}

@Composable
internal fun SmartShelfEmpty(onEditRules: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EmberEmptyState(
            title = stringResource(StringRes.shelves_smart_empty_title),
            message = stringResource(StringRes.shelves_smart_empty_body),
            icon = Icons.Outlined.FilterList,
            actionLabel = stringResource(StringRes.shelves_smart_edit_rules),
            onAction = onEditRules,
        )
    }
}

/** Manage a smart shelf: Edit rules, or delete it. */
@Composable
internal fun ManageSmartShelfSheet(
    shelf: SmartShelf,
    bookCount: Int,
    parrotActive: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    if (deleting) {
        SmartDeleteDialog(shelf.name, bookCount, onDelete = { onDelete(); onDismiss() }, onDismiss = onDismiss)
        return
    }
    val countText = pluralStringResource(Res.plurals.shelves_books, bookCount, bookCount)
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SheetTitle(shelf.name)
                Text(
                    stringResource(
                        if (parrotActive) StringRes.shelves_smart_manage_sub else StringRes.shelves_smart_manage_sub_local,
                        countText,
                    ),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                )
            }
            EmberSettingRow(
                title = stringResource(StringRes.shelves_smart_edit_rules),
                subtitle = stringResource(StringRes.shelves_smart_manage_edit_sub),
                icon = Icons.Outlined.Edit,
                onClick = { onEdit(); onDismiss() },
            )
            HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
            EmberButton(
                text = stringResource(StringRes.shelves_smart_delete),
                onClick = { deleting = true },
                style = EmberButtonStyle.Outline,
                destructive = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SmartDeleteDialog(name: String, bookCount: Int, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val countText = pluralStringResource(Res.plurals.shelves_books, bookCount, bookCount)
    val body = pluralStringResource(Res.plurals.shelves_smart_delete_body_n, bookCount, bookCount)
    val start = body.indexOf(countText)
    val keyFact = emberDialogKeyFact()
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.shelves_smart_delete_title, name),
        body = buildAnnotatedString {
            append(body)
            if (start >= 0) addStyle(keyFact, start, start + countText.length)
        },
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(
                stringResource(StringRes.shelves_delete),
                style = EmberDialogActionStyle.Destructive,
                onClick = onDelete,
            ),
        ),
    )
}

/** A rule's values to pick from, with how many books have each. */
internal data class SmartOption(val value: String, val count: Int)

/** Values the library has for [field]; names ignore case and keep the first spelling. */
internal fun BooksListViewState.smartOptions(field: SmartField): List<SmartOption> {
    fun names(of: (BookUiModel) -> List<String>): List<SmartOption> =
        books.flatMap { book -> of(book).distinctBy { it.lowercase() } }
            .filter { it.isNotBlank() }
            .groupBy { it.lowercase() }
            .map { (_, all) -> SmartOption(all.first(), all.size) }
            .sortedBy { it.value.lowercase() }
    fun fixed(values: List<String>) = values.map { value ->
        SmartOption(value, smartShelfBooks(SmartShelf("", "", true, listOf(SmartRule(field.id, listOf(value))))).size)
    }
    return when (field) {
        SmartField.Author -> names { it.authors }
        SmartField.Series -> names { book -> book.series.map { it.name } }
        SmartField.Tag -> names { book -> bookTags[book.uuid].orEmpty() }
        SmartField.Format -> fixed(listOf(SmartValues.FORMAT_EBOOK, SmartValues.FORMAT_AUDIOBOOK, SmartValues.FORMAT_READALOUD))
        SmartField.State -> fixed(listOf(SmartValues.STATE_NOT_STARTED, SmartValues.STATE_READING, SmartValues.STATE_FINISHED))
        // Dropbox only once there are Dropbox books: without Dropbox the sheet is as it was.
        SmartField.Source -> fixed(
            BookHome.entries
                .filter { it != BookHome.Dropbox || it in availableHomes }
                // Sync only: Parrot Cloud holds no books, so it is no source to pick.
                .filter { it != BookHome.ParrotCloud || bookStorageEnabled }
                .map { it.smartValue },
        )
        SmartField.Added -> fixed(SmartValues.ADDED_DAYS)
    }
}

/** "Add a rule" / editing one: a field, then one or more values (Added: one). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartRuleSheet(
    initial: SmartRule?,
    viewState: BooksListViewState,
    onSave: (SmartRule) -> Unit,
    onDismiss: () -> Unit,
) {
    var field by remember { mutableStateOf(initial?.smartField ?: SmartField.Author) }
    var picked by remember { mutableStateOf(initial?.values?.toSet().orEmpty()) }
    var query by remember { mutableStateOf("") }
    val options = remember(field, viewState.books, viewState.bookTags) { viewState.smartOptions(field) }
    // The button stays in view under the scrolling choices at any font and display size.
    EmberBottomSheet(
        onDismiss = onDismiss,
        footer = {
            EmberButton(
                text = stringResource(if (initial == null) StringRes.shelves_smart_rule_add else StringRes.shelves_smart_rule_save),
                onClick = {
                    // Keep the library's order of values, not the order ticked.
                    val values = options.map { it.value }.filter { value -> picked.any { it.equals(value, ignoreCase = true) } }
                        .ifEmpty { picked.toList() }
                    onSave(SmartRule(field.id, values))
                    onDismiss()
                },
                enabled = picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 24.dp),
            )
        },
    ) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SheetTitle(stringResource(StringRes.shelves_smart_add_rule))
                Text(stringResource(StringRes.shelves_smart_rule_sheet_sub), style = Ember.type.meta, color = Ember.colors.ink2)
            }
            Text(
                stringResource(StringRes.shelves_smart_match_by),
                style = Ember.type.label,
                color = Ember.colors.ink2,
            )
            FlowRow(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SMART_FIELDS.forEach { option ->
                    EmberChip(
                        label = smartFieldLabel(option),
                        selected = field == option,
                        onClick = {
                            if (field != option) {
                                field = option
                                picked = emptySet()
                                query = ""
                            }
                        },
                        role = androidx.compose.ui.semantics.Role.RadioButton,
                    )
                }
            }
            if (options.size > 8) {
                EmberTextField(value = query, onValueChange = { query = it }, label = stringResource(StringRes.shelves_smart_search))
            }
            val shown = options.filter { query.isBlank() || it.value.contains(query.trim(), ignoreCase = true) }
            Column {
                shown.forEach { option ->
                    val on = picked.any { it.equals(option.value, ignoreCase = true) }
                    EmberCheckboxRow(
                        title = smartValueLabel(field, option.value),
                        state = if (on) ToggleableState.On else ToggleableState.Off,
                        meta = pluralStringResource(Res.plurals.shelves_books, option.count, option.count),
                        onClick = {
                            picked = when {
                                field == SmartField.Added -> if (on) emptySet() else setOf(option.value)
                                on -> picked.filterNot { it.equals(option.value, ignoreCase = true) }.toSet()
                                else -> picked + option.value
                            }
                        },
                    )
                }
            }
            Text(stringResource(StringRes.shelves_smart_rule_footer), style = Ember.type.meta, color = Ember.colors.ink2)
        }
    }
}

/** 72dp row: icon tile, "<Field> is" over the bold values, and a 48dp × that removes it. */
@Composable
private fun SmartRuleRow(rule: SmartRule, onClick: () -> Unit, onRemove: () -> Unit) {
    val field = rule.smartField ?: return
    val fieldLabel = smartFieldLabel(field)
    val values = rule.values.map { smartValueLabel(field, it) }.joinToString(", ")
    val removeLabel = stringResource(StringRes.shelves_smart_rule_remove, "$fieldLabel $values")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .emberFocusRing(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).background(Ember.colors.navActive, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.FilterList, contentDescription = null, modifier = Modifier.size(18.dp), tint = readableOnNavActive(Ember.colors, Ember.colors.accentText))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.shelves_smart_rule_is, fieldLabel), style = Ember.type.meta, color = Ember.colors.ink2)
            Text(
                values,
                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = Ember.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove, modifier = Modifier.semantics { contentDescription = removeLabel }) {
            Icon(Icons.Outlined.Close, contentDescription = null, tint = Ember.colors.ink2)
        }
    }
}

/**
 * New / Edit smart shelf, full screen. Wide windows put a 520 form on the left and the matching
 * covers on the right. Leaving with changes asks "Discard your changes?".
 */
@Composable
internal fun SmartShelfEditor(
    shelf: SmartShelf?,
    viewState: BooksListViewState,
    wide: Boolean,
    onSave: (name: String, matchAll: Boolean, rules: List<SmartRule>) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(shelf?.name.orEmpty()) }
    var matchAll by remember { mutableStateOf(shelf?.matchAll ?: true) }
    var rules by remember { mutableStateOf(shelf?.rules.orEmpty()) }
    var ruleSheet by remember { mutableStateOf<Int?>(null) } // index, or -1 for a new rule
    var nameTouched by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val changed = name != shelf?.name.orEmpty() || matchAll != (shelf?.matchAll ?: true) || rules != shelf?.rules.orEmpty()
    val fits = smartRulesFit(rules)
    val canSave = name.isNotBlank() && rules.isNotEmpty() && fits
    val leave = { if (changed) discarding = true else onDismiss() }
    val matches = remember(name, matchAll, rules, viewState.books, viewState.bookTags, viewState.bookProgressInfo) {
        viewState.smartShelfBooks(SmartShelf(shelf?.id.orEmpty(), name, matchAll, rules))
    }

    Dialog(onDismissRequest = leave, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Ember.colors.bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val cancel = stringResource(StringRes.general_cancel)
                IconButton(onClick = leave, modifier = Modifier.semantics { contentDescription = cancel }) {
                    Icon(Icons.Outlined.Close, contentDescription = null, tint = Ember.colors.ink)
                }
                Text(
                    stringResource(if (shelf == null) StringRes.shelves_smart_new_title else StringRes.shelves_smart_edit_title),
                    style = Ember.type.screenTitle.copy(fontSize = 22.sp),
                    color = Ember.colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
            }
            val form: @Composable (Modifier) -> Unit = { formModifier ->
                Column(
                    formModifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    EmberTextField(
                        value = name,
                        onValueChange = { name = it; nameTouched = true },
                        label = stringResource(StringRes.shelves_name),
                        isError = nameTouched && name.isBlank(),
                        errorText = stringResource(StringRes.shelves_smart_name_error),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(StringRes.shelves_smart_match), style = Ember.type.meta, color = Ember.colors.ink2)
                        EmberSegmented(
                            options = listOf(true, false),
                            selected = matchAll,
                            label = { all -> stringResource(if (all) StringRes.shelves_smart_match_all else StringRes.shelves_smart_match_any) },
                            onSelect = { matchAll = it },
                        )
                        Text(stringResource(smartMatchExplanation(matchAll)), style = Ember.type.meta, color = Ember.colors.ink2)
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Ember.colors.surface, RoundedCornerShape(20.dp)),
                    ) {
                        rules.forEachIndexed { index, rule ->
                            SmartRuleRow(
                                rule = rule,
                                onClick = { ruleSheet = index },
                                onRemove = { rules = rules.filterIndexed { i, _ -> i != index } },
                            )
                            HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .emberFocusRing(RoundedCornerShape(12.dp))
                                .clickable { ruleSheet = -1 }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, tint = Ember.colors.accentText)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                stringResource(StringRes.shelves_smart_add_rule),
                                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                                color = Ember.colors.accentText,
                            )
                        }
                    }
                    if (!wide) MatchStatus(matches, covers = 4)
                    if (!fits) Text(stringResource(StringRes.shelves_smart_too_big), style = Ember.type.meta, color = Ember.colors.error)
                    Text(
                        stringResource(if (viewState.parrotActive) StringRes.shelves_new_helper_synced else StringRes.shelves_new_helper) +
                            " " + stringResource(StringRes.shelves_smart_helper),
                        style = Ember.type.meta,
                        color = Ember.colors.ink2,
                    )
                    if (shelf != null) {
                        EmberButton(
                            text = stringResource(StringRes.shelves_smart_delete),
                            onClick = { deleting = true },
                            style = EmberButtonStyle.Text,
                            destructive = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    form(Modifier.width(520.dp))
                    Column(Modifier.weight(1f).padding(24.dp)) { MatchStatus(matches, covers = 6, columns = 4) }
                }
            } else {
                form(Modifier.weight(1f).fillMaxWidth())
            }
            HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, if (wide) Alignment.End else Alignment.Start),
            ) {
                EmberButton(
                    text = stringResource(if (shelf == null) StringRes.shelves_smart_create else StringRes.shelves_smart_save),
                    onClick = { onSave(name.trim(), matchAll, rules); onDismiss() },
                    enabled = canSave,
                    modifier = if (wide) Modifier else Modifier.weight(1f).height(52.dp),
                )
            }
        }
        com.retro99.base.ui.compose.HideKeyboardOnBack()
        ruleSheet?.let { index ->
            SmartRuleSheet(
                initial = rules.getOrNull(index),
                viewState = viewState,
                onSave = { rule -> rules = if (index in rules.indices) rules.mapIndexed { i, r -> if (i == index) rule else r } else rules + rule },
                onDismiss = { ruleSheet = null },
            )
        }
        if (discarding) {
            SmartShelfDiscardDialog({ discarding = false }, { discarding = false; onDismiss() })
        }
        if (deleting && shelf != null) {
            SmartDeleteDialog(
                shelf.name,
                viewState.smartShelfBooks(shelf).size,
                onDelete = { deleting = false; onDelete(); onDismiss() },
                onDismiss = { deleting = false },
            )
        }
    }
}

/** "2 books match" with the first covers, read out politely as rules change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatchStatus(matches: List<BookUiModel>, covers: Int, columns: Int = covers) {
    val count = matches.size
    val text = when {
        count == 0 -> stringResource(StringRes.shelves_smart_none_match)
        count > covers && columns != covers -> stringResource(StringRes.shelves_smart_count_capped, count, covers)
        else -> pluralStringResource(Res.plurals.shelves_smart_count, count, count)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = Ember.colors.accentText)
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = Ember.type.meta.copy(fontWeight = FontWeight.Bold),
                color = Ember.colors.ink,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (count > 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = columns) {
                matches.take(covers).forEach { book ->
                    val size = if (columns == covers) Modifier.size(width = 44.dp, height = 66.dp) else Modifier.size(width = 96.dp, height = 144.dp)
                    EmberCover(data = book.coverUrl, cacheKey = book.uuid, contentDescription = book.title, modifier = size)
                }
            }
        }
    }
}

/** The line under the All rules / Any rule choice that says what it means. */
internal fun smartMatchExplanation(matchAll: Boolean): StringResource =
    if (matchAll) StringRes.shelves_smart_match_all_explain else StringRes.shelves_smart_match_any_explain

@Composable
internal fun SmartShelfDiscardDialog(onDismiss: () -> Unit, onDiscard: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.edit_details_discard_title),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(
                stringResource(StringRes.edit_details_discard),
                style = EmberDialogActionStyle.Destructive,
                onClick = onDiscard,
            ),
        ),
    )
}
