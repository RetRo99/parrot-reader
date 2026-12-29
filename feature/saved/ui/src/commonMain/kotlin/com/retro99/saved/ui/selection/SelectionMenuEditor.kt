package com.retro99.saved.ui.selection

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.compose.*
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.base.ui.replay.noSessionReplayInReader
import com.retro99.saved.ui.dictionary.LookupPlatform
import com.retro99.saved.ui.dictionary.LookupSettings
import com.retro99.saved.ui.dictionary.TranslationPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*

private enum class Page { Editor, Opening, Preview, Add, Replace, More, ChooseSlot;
    val isDisclosure: Boolean get() = this == Opening || this == Preview
}

@Composable
fun SelectionMenuSettingsRow() {
    var open by rememberSaveable { mutableStateOf(false) }
    EmberCard(contentPadding = 0.dp) {
        EmberSettingRow(stringResource(StringRes.selection_menu_customize), stringResource(StringRes.selection_menu_settings_hint),
            onClick = { open = true }, trailing = { EmberChevron() })
    }
    if (open) SelectionMenuEditor(onDismiss = { open = false })
}

@Composable
fun SelectionMenuEditor(onDismiss: () -> Unit) {
    val settings = koinInject<SelectionMenuSettings>()
    val config by remember(settings) { settings.observe() }.collectAsState(settings.current)
    val lookup = koinInject<LookupSettings>()
    val translateEnabled by remember(lookup) { lookup.observeTranslateEnabled() }.collectAsState(lookup.translateEnabled)
    val capabilities = SelectionMenuCapabilities(
        inlineTranslation = koinInject<TranslationPlatform>().translator.available,
        listen = !isIosPlatform(),
        manualTranslation = koinInject<LookupPlatform>().handoff.canTranslate && translateEnabled,
    )
    SelectionMenuEditorHost(config, settings::save, onDismiss, inDialog = true, capabilities = capabilities)
}

@Composable
internal fun SelectionMenuEditor(
    config: SelectionMenuConfig,
    onChange: (SelectionMenuConfig, SelectionMenuConfig) -> SelectionMenuConfig,
    onDismiss: () -> Unit,
) {
    SelectionMenuEditorHost(config, onChange, onDismiss, inDialog = true)
}

@Composable
internal fun SelectionMenuEditorHost(
    config: SelectionMenuConfig,
    onChange: (SelectionMenuConfig, SelectionMenuConfig) -> SelectionMenuConfig,
    onDismiss: () -> Unit,
    inDialog: Boolean = false,
    capabilities: SelectionMenuCapabilities = SelectionMenuCapabilities(),
) {
    var menu by remember(config) { mutableStateOf(config) }
    var page by rememberSaveable { mutableStateOf(Page.Editor) }
    var target by rememberSaveable { mutableStateOf<SelectionShortcut?>(null) }
    var showMenu by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var syncedShortcut by rememberSaveable { mutableStateOf<SelectionShortcut?>(null) }
    var previewChoiceFocused by remember { mutableStateOf(false) }
    val editorScroll = rememberScrollState()
    val openingFocus = remember { FocusRequester() }
    val previewFocus = remember { FocusRequester() }
    val openingRow = remember { BringIntoViewRequester() }
    val previewRow = remember { BringIntoViewRequester() }
    val firstChoice = remember { BringIntoViewRequester() }
    val selectedChoice = remember { BringIntoViewRequester() }
    var previousPage by remember { mutableStateOf(page) }
    val previewAllowed = menu.opening == SelectionOpening.Menu
    val translationPreview = menu.previewWithInlineTranslation(capabilities.inlineTranslation) == SelectionMenuPreview.Translation
    val returnOpeningFocus = page == Page.Preview && !previewAllowed && previewChoiceFocused
    fun pinnedBySync(shortcut: SelectionShortcut) {
        syncedShortcut = shortcut
        target = null
        page = Page.Editor
    }
    LaunchedEffect(page, previewAllowed, menu.shortcuts) {
        val pending = target
        if (page == Page.ChooseSlot && pending != null && pending in menu.shortcuts) pinnedBySync(pending)
        if (page == Page.Preview && !previewAllowed) {
            if (returnOpeningFocus) openingFocus.requestFocus()
            page = Page.Editor
        }
    }
    val revealedChoice = when (page) {
        Page.Opening -> menu.opening
        Page.Preview -> menu.preview
        else -> null
    }
    LaunchedEffect(page, revealedChoice) {
        val previous = previousPage
        previousPage = page
        withFrameNanos { }
        when {
            page.isDisclosure -> if (page == previous) selectedChoice.bringIntoView() else firstChoice.bringIntoView()
            page == Page.Editor && previous == Page.Opening -> {
                openingRow.bringIntoView()
                openingFocus.requestFocus()
            }
            page == Page.Editor && previous == Page.Preview && previewAllowed -> {
                previewRow.bringIntoView()
                previewFocus.requestFocus()
            }
        }
    }
    fun back() {
        when (page) {
            Page.Editor -> onDismiss()
            Page.ChooseSlot -> page = Page.More
            else -> page = Page.Editor
        }
    }
    fun applyChange(next: SelectionMenuConfig): Boolean {
        if (next == menu) return true
        return try {
            menu = onChange(menu, next)
            failed = false
            syncedShortcut = null
            true
        } catch (_: Exception) {
            failed = true
            false
        }
    }
    fun choose(action: SelectionShortcut) {
        val pending = target
        if (page == Page.ChooseSlot && pending != null && pending in menu.shortcuts) {
            pinnedBySync(pending)
            return
        }
        val shortcuts = when (page) {
            Page.More -> if (menu.shortcuts.size == SelectionMenuConfig.MAX_SHORTCUTS) {
                target = action
                page = Page.ChooseSlot
                return
            } else menu.shortcuts + action
            Page.ChooseSlot -> menu.shortcuts.map { if (it == action) requireNotNull(target) else it }
            Page.Replace -> menu.shortcuts.map { if (it == target) action else it }
            Page.Add -> menu.shortcuts + action
            else -> return
        }
        if (!applyChange(menu.copy(shortcuts = shortcuts))) return
        if (page == Page.ChooseSlot && pending != null && pending in menu.shortcuts && action in menu.shortcuts) {
            pinnedBySync(pending)
            return
        }
        showMenu = true
        page = Page.Editor
    }
    if (inDialog) {
        // The site's browser Back uses the host dispatcher. Android's dialog Back calls the same handler below.
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = ::back)
    }
    val showingEditor = page == Page.Editor || page.isDisclosure
    val title = when (page) {
        Page.Editor, Page.Opening, Page.Preview -> stringResource(StringRes.selection_menu_customize)
        Page.More -> stringResource(StringRes.selection_menu_more_actions)
        Page.Add -> stringResource(StringRes.selection_menu_add)
        Page.Replace -> stringResource(StringRes.selection_menu_replace, selectionShortcutLabel(requireNotNull(target)))
        Page.ChooseSlot -> stringResource(StringRes.selection_menu_replace_slot)
    }
    val content: @Composable () -> Unit = {
        val colors = Ember.colors
        Box(
            Modifier.fillMaxSize().noSessionReplayInReader().background(colors.bg).safeDrawingPadding()
                .onPreviewKeyEvent { event ->
                    if (page.isDisclosure && event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
                        back()
                        true
                    } else false
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::back, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(StringRes.general_back), tint = colors.ink)
                    }
                    Text(title, style = Ember.type.screenTitle, color = colors.ink,
                        modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
                }
                EmberRowDivider(Modifier)
                if (failed) Text(stringResource(StringRes.selection_menu_save_error), color = colors.error,
                    modifier = Modifier.padding(14.dp).semantics { liveRegion = LiveRegionMode.Polite })
                if (showingEditor) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(editorScroll).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SelectionSample(menu, capabilities, showMenu,
                            onToggle = { showMenu = !showMenu },
                            onReplace = { target = it; page = Page.Replace }, onMore = { page = Page.More })
                        EmberCard(contentPadding = 0.dp) {
                            InlineSetting(
                                stringResource(StringRes.selection_menu_opening), when {
                                    menu.opening == SelectionOpening.Translate && !capabilities.inlineTranslation ->
                                        stringResource(StringRes.selection_menu_translation_unavailable_opening, stringResource(menu.opening.label))
                                    else -> stringResource(menu.opening.label)
                                },
                                page == Page.Opening, { page = if (page == Page.Opening) Page.Editor else Page.Opening },
                                Modifier.bringIntoViewRequester(openingRow).focusRequester(openingFocus),
                            ) {
                                OptionRows(SelectionOpening.entries.filter { it != SelectionOpening.Translate || capabilities.inlineTranslation },
                                    menu.opening, { stringResource(it.label) },
                                    { stringResource(it.description) }, Modifier.bringIntoViewRequester(firstChoice),
                                    Modifier.bringIntoViewRequester(selectedChoice)) {
                                    if (applyChange(menu.copy(opening = it))) showMenu = false
                                }
                                InlineSettingHint(stringResource(StringRes.selection_menu_opening_fallback))
                            }
                            EmberRowDivider()
                            if (previewAllowed) {
                                InlineSetting(
                                    stringResource(StringRes.selection_menu_preview_mode), when {
                                        menu.preview == SelectionMenuPreview.Translation && !capabilities.inlineTranslation ->
                                            stringResource(StringRes.selection_menu_translation_unavailable_preview, stringResource(menu.preview.label))
                                        else -> stringResource(menu.preview.label)
                                    },
                                    page == Page.Preview, { page = if (page == Page.Preview) Page.Editor else Page.Preview },
                                    Modifier.bringIntoViewRequester(previewRow).focusRequester(previewFocus),
                                    Modifier.onFocusChanged { previewChoiceFocused = it.hasFocus }.focusGroup(),
                                ) {
                                    OptionRows(SelectionMenuPreview.entries.filter { it != SelectionMenuPreview.Translation || capabilities.inlineTranslation },
                                        menu.preview, { stringResource(it.label) },
                                        { stringResource(it.description) }, Modifier.bringIntoViewRequester(firstChoice),
                                        Modifier.bringIntoViewRequester(selectedChoice)) {
                                        if (applyChange(menu.copy(preview = it))) showMenu = true
                                    }
                                    InlineSettingHint(stringResource(StringRes.selection_menu_preview_hint))
                                }
                            } else {
                                EmberSettingRow(
                                    stringResource(StringRes.selection_menu_preview_mode),
                                    stringResource(StringRes.selection_menu_preview_unavailable,
                                        stringResource(StringRes.selection_menu_show_menu)),
                                    Modifier.semantics { disabled() },
                                )
                            }
                            EmberRowDivider()
                            EmberSwitchRow(
                                stringResource(StringRes.xray_title), stringResource(StringRes.selection_menu_xray_hint), menu.xray,
                                { if (applyChange(menu.copy(xray = it))) showMenu = true },
                            )
                        }
                        SelectionShortcutList(menu.shortcuts, capabilities, translationPreview, syncedShortcut, onReplace = { target = it; page = Page.Replace },
                            onChange = {
                                if (applyChange(menu.copy(shortcuts = it))) showMenu = true
                            }, onAdd = { page = Page.Add })
                    }
                    EmberRowDivider(Modifier)
                    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                        EmberButton(stringResource(StringRes.selection_menu_restore), {
                            if (applyChange(SelectionMenuConfig())) {
                                showMenu = false
                                page = Page.Editor
                            }
                        }, style = EmberButtonStyle.Text)
                    }
                } else key(page) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val chooseSlot = page == Page.ChooseSlot
                        val candidates = if (chooseSlot) menu.shortcuts
                        else SelectionShortcut.entries.filter { capabilities.offers(it, translationPreview) && it !in menu.shortcuts }
                        if (page == Page.More) EditorHint(stringResource(if (menu.shortcuts.size < SelectionMenuConfig.MAX_SHORTCUTS)
                            StringRes.selection_menu_more_add else StringRes.selection_menu_more_replace))
                        if (chooseSlot) EditorHint(stringResource(StringRes.selection_menu_replace_with, selectionShortcutLabel(requireNotNull(target))))
                        EmberCard(contentPadding = 0.dp) {
                            OptionRows(candidates, null, { selectionShortcutLabel(it) },
                                { selectionShortcutHint(it, capabilities, translationPreview) }, onPick = ::choose)
                        }
                    }
                }
            }
        }
    }
    if (inDialog) Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
    else content()
}

@Composable
internal fun EditorHint(text: String) {
    Text(text, style = Ember.type.meta, color = Ember.colors.ink2)
}

@Composable
private fun InlineSetting(
    title: String, summary: String, expanded: Boolean, onToggle: () -> Unit,
    modifier: Modifier, expandedModifier: Modifier = Modifier, content: @Composable () -> Unit,
) {
    val state = stringResource(if (expanded) StringRes.general_expanded else StringRes.general_collapsed)
    EmberSettingRow(
        title, summary.takeUnless { expanded }, modifier.semantics {
            stateDescription = state
            liveRegion = LiveRegionMode.Polite
        }, onClick = onToggle,
        trailing = { Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = Ember.colors.ink2) },
    )
    if (expanded) {
        EmberRowDivider()
        Column(expandedModifier.padding(start = 8.dp)) { content() }
    }
}

@Composable
private fun InlineSettingHint(text: String) {
    Box(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { EditorHint(text) }
}

@Composable
private fun <T> OptionRows(
    options: List<T>, selected: T?, label: @Composable (T) -> String, description: @Composable (T) -> String?,
    firstOptionModifier: Modifier = Modifier, selectedOptionModifier: Modifier = Modifier, onPick: (T) -> Unit,
) {
    options.forEachIndexed { index, option ->
        if (index > 0) EmberRowDivider()
        val modifier = (if (index == 0) firstOptionModifier else Modifier)
            .then(if (option == selected) selectedOptionModifier else Modifier)
        EmberSettingRow(label(option), description(option), modifier,
            selected = option == selected, onClick = { onPick(option) }, trailing = {
                if (option == selected) Icon(Icons.Filled.Check, null, tint = Ember.colors.accentText)
                else if (selected == null) EmberChevron()
            })
    }
}

private val SelectionOpening.label: StringResource get() = when (this) {
    SelectionOpening.Menu -> StringRes.selection_menu_show_menu
    SelectionOpening.LookUp -> StringRes.saved_select_look_up
    SelectionOpening.Translate -> StringRes.lookup_translate
    SelectionOpening.Note -> StringRes.saved_select_note
    SelectionOpening.SaveWord -> StringRes.dictionary_save_word
}

private val SelectionOpening.description: StringResource get() = when (this) {
    SelectionOpening.Menu -> StringRes.selection_menu_preview_none
    SelectionOpening.LookUp -> StringRes.selection_menu_opening_lookup
    SelectionOpening.Translate -> StringRes.selection_menu_opening_translate
    SelectionOpening.Note -> StringRes.selection_menu_opening_note
    SelectionOpening.SaveWord -> StringRes.selection_menu_opening_save
}

private val SelectionMenuPreview.label: StringResource get() = when (this) {
    SelectionMenuPreview.None -> StringRes.server_access_headers_none
    SelectionMenuPreview.Definition -> StringRes.selection_menu_definition
    SelectionMenuPreview.Translation -> StringRes.selection_menu_translation
}

private val SelectionMenuPreview.description: StringResource get() = when (this) {
    SelectionMenuPreview.None -> StringRes.selection_menu_preview_none
    SelectionMenuPreview.Definition -> StringRes.selection_menu_preview_definition
    SelectionMenuPreview.Translation -> StringRes.selection_menu_preview_translation
}
