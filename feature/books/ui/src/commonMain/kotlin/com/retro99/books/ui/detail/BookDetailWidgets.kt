package com.retro99.books.ui.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember as EmberTheme
import androidx.compose.runtime.staticCompositionLocalOf
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import org.jetbrains.compose.resources.StringResource
import resources.translations.books_media_pdf
import resources.translations.books_media_comic
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_media_ebook
import resources.translations.book_detail_read_along
import resources.translations.book_detail_audiobook
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.clipFill

@Composable
internal fun mediaLabel(type: BookType): String = stringResource(mediaLabelRes(type, LocalBookKind.current))

/** The book on the detail screen's kind, so its ebook format reads "PDF" or "Comic". */
internal val LocalBookKind = staticCompositionLocalOf { BookKind.EPUB }

/** A format's name for a book: its ebook reads "PDF" or "Comic" by kind, else "eBook". */
fun mediaLabelRes(type: BookType, kind: BookKind): StringResource = when (type) {
    BookType.EBOOK -> when (kind) {
        BookKind.PDF -> StringRes.books_media_pdf
        BookKind.COMIC -> StringRes.books_media_comic
        else -> StringRes.books_media_ebook
    }
    BookType.READALOUD -> StringRes.book_detail_read_along
    BookType.AUDIOBOOK -> StringRes.book_detail_audiobook
}

/**
 * The book screens' button, now only a call to [EmberButton]: [primary] is the one filled 52dp button,
 * [secondary] the soft one, any other an outline (so [neutral] no longer changes the look).
 */
@Composable
internal fun DetailButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: ImageVector? = null,
    secondary: Boolean = false,
    loading: Boolean = false,
    actionDescription: String? = null,
    neutral: Boolean = false,
    /** A primary beside other buttons takes the 48dp height of the row; alone it stays 52dp. */
    compact: Boolean = !primary,
) {
    EmberButton(
        text = text,
        onClick = onClick,
        modifier = if (actionDescription == null) modifier else modifier.semantics {
            contentDescription = actionDescription
        },
        style = when {
            primary -> EmberButtonStyle.Primary
            secondary -> EmberButtonStyle.Soft
            else -> EmberButtonStyle.Outline
        },
        enabled = enabled,
        // A primary ignored [destructive] before: its label asks first, the fill stays accent.
        destructive = destructive && !primary,
        compact = compact,
        loading = loading,
        icon = icon,
    )
}

/** Static even for indeterminate transfers: no infinite repaint on e-ink. */
@Composable
internal fun DetailProgressBar(progress: Float?, modifier: Modifier = Modifier, marker: Float? = null) {
    val colors = EmberTheme.colors
    if (marker != null) {
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Box(modifier.fillMaxWidth().height(12.dp), contentAlignment = Alignment.Center) {
            DetailProgressBar(progress)
            Canvas(Modifier.matchParentSize()) {
                val width = 2.dp.toPx()
                val fraction = marker.coerceIn(0f, 1f).let { if (rtl) 1f - it else it }
                val x = (size.width * fraction - width / 2).coerceIn(0f, size.width - width)
                drawRect(colors.ink, topLeft = Offset(x, 0f), size = Size(width, size.height))
            }
        }
        return
    }
    val shape = RoundedCornerShape(50)
    val fraction = progress?.coerceIn(0f, 1f) ?: 0f
    Box(
        modifier.fillMaxWidth().height(EmberTheme.style.detailProgressHeight)
            .clipFill(colors.track, shape)
            .then(if (EmberTheme.style.isEink) Modifier.border(1.dp, colors.line, shape)
                else Modifier)
            .semantics {
                progressBarRangeInfo = if (progress == null) ProgressBarRangeInfo.Indeterminate
                    else ProgressBarRangeInfo(fraction, 0f..1f)
            },
    ) {
        Box(Modifier.fillMaxWidth(fraction).height(EmberTheme.style.detailProgressHeight)
            .background(colors.accent))
    }
}
