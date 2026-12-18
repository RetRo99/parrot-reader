package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.literataFamily

/** The sentences as one running passage, the one in [highlighted] marked: underlined everywhere and filled outside E-ink. */
@Composable
internal fun passageText(sentences: List<String>, highlighted: Int?): AnnotatedString {
    val highlight = Ember.colors.welcomeHighlight
    val ink = Ember.colors.welcomePageInk
    val eink = Ember.style.isEink
    return remember(sentences, highlighted, highlight, ink, eink) {
        val mark = if (eink) SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Bold)
        else SpanStyle(textDecoration = TextDecoration.Underline, background = highlight, color = ink)
        buildAnnotatedString {
            sentences.forEachIndexed { i, sentence ->
                if (i > 0) append(" ")
                if (i == highlighted) withStyle(mark) { append(sentence) } else append(sentence)
            }
        }
    }
}

/** The style [SamplePassage] draws its text in, for measuring the passage before it is laid out (the layout is then the one the text will have). */
@Composable
internal fun passageStyle(sizeSp: Int): TextStyle =
    LocalTextStyle.current.merge(TextStyle(fontFamily = literataFamily(), fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.5f).sp))

/**
 * The sample's sentences as one running passage at [sizeSp] in [ink]. The sentence being read ([highlighted]) is underlined everywhere and
 * filled outside E-ink (never colour alone); with none the passage is plain (the test tags say which: `sample-idle` or `sample-reading`).
 * [textTag] names the text node itself. Used by the Welcome sample and the Ready step.
 */
@Composable
internal fun SamplePassage(
    sentences: List<String>, highlighted: Int?, sizeSp: Int, modifier: Modifier = Modifier,
    ink: Color = Ember.colors.ink, textTag: String = "sample-passage",
    onTextLayout: (TextLayoutResult) -> Unit = {},
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip,
) {
    val text = passageText(sentences, highlighted)
    Box(modifier.testTag(if (highlighted != null) "sample-reading" else "sample-idle")) {
        Text(text, color = ink, fontFamily = literataFamily(), fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.5f).sp, modifier = Modifier.testTag(textTag), maxLines = maxLines, overflow = overflow, onTextLayout = onTextLayout)
    }
}
