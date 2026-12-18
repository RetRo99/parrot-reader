package com.retro99.settings.ui

import com.retro99.translations.StringRes
import resources.translations.reader_hint_default
import resources.translations.reader_hint_large
import resources.translations.reader_hint_small
import kotlin.test.Test
import kotlin.test.assertEquals

class TextSizeHintTest {
    @Test fun defaultOnlyAtExactlyTheDefaultSize() {
        assertEquals(StringRes.reader_hint_default, textSizeHintRes(1.0))
        // One step back from 105%: float steps land a hair off 1.0.
        assertEquals(StringRes.reader_hint_default, textSizeHintRes((1.0f + 0.05f - 0.05f).toDouble()))
    }

    @Test fun oneStepEitherSideIsNotDefault() {
        assertEquals(StringRes.reader_hint_large, textSizeHintRes((1.0f + 0.05f).toDouble()))
        assertEquals(StringRes.reader_hint_small, textSizeHintRes((1.0f - 0.05f).toDouble()))
    }
}
