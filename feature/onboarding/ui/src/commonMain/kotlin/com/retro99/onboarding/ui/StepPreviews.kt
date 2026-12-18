package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.literataFamily
import com.retro99.onboarding.domain.StarterBook

/** Fades the last 28dp of a clipped block into [into], so a page that runs on reads as cut by the card and not by a bug. */
internal fun Modifier.fadeBottom(into: Color): Modifier = drawWithContent {
    drawContent()
    val fade = 28.dp.toPx().coerceAtMost(size.height)
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, into), startY = size.height - fade, endY = size.height))
}

/**
 * The book's opening page at [sizeSp]: the chapter line, the first sentence marked (underline everywhere, the highlight colour
 * outside E-ink) and the rest running on. It fills whatever height its card gives it and fades out at the bottom; the four
 * setup previews (book, voice, text size, ready) share it.
 */
@Composable
internal fun PageText(book: StarterBook, sizeSp: Int, modifier: Modifier = Modifier, fadeInto: Color = Ember.colors.surface) {
    val colors = Ember.colors
    val mark = if (Ember.style.isEink) SpanStyle(textDecoration = TextDecoration.Underline)
    else SpanStyle(textDecoration = TextDecoration.Underline, background = colors.welcomeHighlight, color = colors.welcomePageInk)
    val text = buildAnnotatedString {
        withStyle(mark) { append(book.text.first()) }
        book.text.drop(1).forEach { append(" "); append(it) }
    }
    Column(modifier.clipToBounds().fadeBottom(fadeInto), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(book.where, color = colors.ink, fontFamily = literataFamily(), fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.5f).sp)
        Text(text, color = colors.ink, fontFamily = literataFamily(), fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.5f).sp)
    }
}
