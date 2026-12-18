package com.retro99.saved.ui


import com.retro99.base.ui.testing.captureGallery
import com.retro99.saved.ui.dictionary.DeleteTranslationLanguageDialog
import com.retro99.saved.ui.dictionary.DictionaryRemoveUpdateSheet
import com.retro99.saved.ui.readwise.ReadwiseDisconnectDialog
import com.retro99.saved.ui.readwise.ReadwiseNoticeSheet
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionMenuEditorHost
import com.retro99.saved.ui.selection.SelectionMenuPreview
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UiGalleryTest {

    @Test
    fun readerSelectionMenuEditor() = captureGallery("reader-selection-menu-editor") {
        SelectionMenuEditorHost(SelectionMenuConfig(preview = SelectionMenuPreview.Definition), { _, edited -> edited }, {})
    }

    @Test
    fun removeDictionaryUpdate() = captureGallery("160") {
        DictionaryRemoveUpdateSheet({}, {})
    }

    @Test
    fun readwiseSendConsent() = captureGallery("164") {
        ReadwiseNoticeSheet(3, {}, {})
    }

    @Test
    fun disconnectReadwise() = captureGallery("165") {
        ReadwiseDisconnectDialog({}, {})
    }

    @Test
    fun deleteTranslationLanguage() = captureGallery("translation-delete-language") {
        DeleteTranslationLanguageDialog("Deutsch", 30, {}, {})
    }
}
