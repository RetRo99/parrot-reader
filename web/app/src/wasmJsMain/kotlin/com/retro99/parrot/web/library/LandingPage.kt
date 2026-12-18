package com.retro99.parrot.web.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.frauncesFamily
import com.retro99.base.ui.compose.wideContentMaxWidth
import com.retro99.login.domain.usecase.SkipLoginUseCase
import com.retro99.parrot.appEmberMode
import com.retro99.parrot.frontPageHeaderHasActions
import com.retro99.parrot.navigation.RootDestination
import com.retro99.parrot.web.jsTakeGoogleReturnRoute
import com.retro99.parrot.web.jsGoTo
import com.retro99.parrot.navigation.RootNavigationIntent
import com.retro99.parrot.navigation.RootNavigationViewModel
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import com.retro99.books.ui.model.readableKindsLabel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.web_landing_body_sync_only
import resources.translations.web_landing_converter
import resources.translations.web_landing_kicker
import resources.translations.web_landing_listening
import resources.translations.web_landing_open
import resources.translations.web_landing_open_short
import resources.translations.web_landing_point_android_sync_only
import resources.translations.web_landing_point_browser
import resources.translations.web_landing_title
import resources.translations.welcome_sign_in_link
import resources.translations.welcome_works_offline
import com.retro99.base.ui.compose.clipFill

/**
 * Idea 4 (design/screens/web-ideas-2026-10-15/07-landing-page.png): a visitor whom the app would
 * greet with its first-run welcome sees the front page first. Anyone the app already knows (a
 * guest choice, a profile, books) goes straight in, decided by the app as it always is.
 */
@Composable
fun FrontPageGate(app: @Composable () -> Unit) {
    // The same view model the app's root navigation uses: one per page.
    val root = koinViewModel<RootNavigationViewModel>()
    val state by root.viewState.collectAsState()
    var passed by rememberSaveable { mutableStateOf(false) }
    // One reading of the stack for the check and the effect: the state can move on before the effect runs.
    val backStack = state.backStack
    val firstRun = backStack == listOf(RootDestination.Login(initial = true))
    // Once the app is past its start and its welcome, the page does not come back in this tab (not after a
    // sign-out either). Screens opened from here (Sign in) sit on the welcome, so back returns to this page.
    LaunchedEffect(backStack) {
        val start = backStack.firstOrNull()
        if (start != RootDestination.Splash && start != RootDestination.Login(initial = true)) passed = true
    }
    // The tab that left for "Continue with Google" comes back as a fresh page on the welcome (or
    // the library), and the sign-in finished in Main.kt has no screen: take the user to the
    // account screen, which shows "Connect this profile?" and then leaves for the library.
    // Only once the start route is known, or the route resolving later would replace the stack.
    LaunchedEffect(backStack) {
        val start = backStack.firstOrNull()
        if (start != null && start != RootDestination.Splash && jsTakeGoogleReturnRoute()) {
            root.onIntent(RootNavigationIntent.OnCloudAccountRequested(createAccount = false))
        }
    }
    if (passed || !firstRun) {
        app()
    } else {
        val skipLogin = koinInject<SkipLoginUseCase>()
        // The mode the app opens in, so going in or signing in changes no colours.
        ParrotTheme(mode = appEmberMode()) {
            LandingPage(
                onOpen = {
                    passed = true
                    // What the welcome's "Browse without account" does; if it cannot be kept, the welcome shows.
                    try {
                        skipLogin()
                        root.onIntent(RootNavigationIntent.OnGuestModeSelected)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        println("PARROTWEB guest mode not kept: ${e.message}")
                    }
                },
                onSignIn = {
                    root.onIntent(RootNavigationIntent.OnCloudAccountRequested(createAccount = false))
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LandingPage(onOpen: () -> Unit, onSignIn: () -> Unit) {
    val colors = Ember.colors
    val serif = frauncesFamily()
    val column = Modifier.centredMaxWidth(wideContentMaxWidth).padding(horizontal = 24.dp)
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg)) {
        val sideBySide = maxWidth >= 960.dp
        val headerActions = frontPageHeaderHasActions(maxWidth)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(column.height(72.dp), verticalAlignment = Alignment.CenterVertically) {
                Wordmark()
                // Phones: the wordmark alone; the hero's two buttons are right below.
                if (headerActions) {
                    Spacer(Modifier.weight(1f))
                    EmberButton(text = stringResource(StringRes.welcome_sign_in_link), onClick = onSignIn, style = EmberButtonStyle.Outline, compact = true)
                    Spacer(Modifier.size(12.dp))
                    EmberButton(text = stringResource(StringRes.web_landing_open_short), onClick = onOpen, compact = true)
                }
            }
            HorizontalDivider(color = colors.line)
            Row(column.padding(vertical = if (sideBySide) 64.dp else 32.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(StringRes.web_landing_kicker),
                        style = TextStyle(fontFamily = serif, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium, fontSize = 22.sp),
                        color = colors.accentText,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(StringRes.web_landing_title),
                        style = TextStyle(
                            fontFamily = serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (sideBySide) 64.sp else 40.sp,
                            lineHeight = if (sideBySide) 68.sp else 44.sp,
                        ),
                        color = colors.ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(24.dp))
                    // First run, before any sign-in: the book-storage flag cannot be read then, so sync-only wording.
                    Text(
                        stringResource(StringRes.web_landing_body_sync_only, readableKindsLabel()),
                        style = Ember.type.meta.copy(fontSize = 18.sp, lineHeight = 30.sp),
                        color = colors.ink2,
                        modifier = Modifier.widthIn(max = 580.dp),
                    )
                    Spacer(Modifier.height(32.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        EmberButton(text = stringResource(StringRes.web_landing_open), onClick = onOpen)
                        EmberButton(text = stringResource(StringRes.welcome_sign_in_link), onClick = onSignIn, style = EmberButtonStyle.Outline)
                        EmberButton(text = stringResource(StringRes.web_landing_converter), onClick = { jsGoTo("/ebook-to-audiobook") }, style = EmberButtonStyle.Text)
                    }
                    Spacer(Modifier.height(32.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Point(stringResource(StringRes.welcome_works_offline))
                        Point(stringResource(StringRes.web_landing_point_browser))
                        Point(stringResource(StringRes.web_landing_point_android_sync_only))
                    }
                }
                if (sideBySide) {
                    Spacer(Modifier.size(56.dp))
                    ReadingPicture()
                }
            }
        }
    }
}

@Composable
private fun Wordmark() {
    val colors = Ember.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clipFill(colors.accent, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 13.dp, height = 16.dp).clipFill(colors.bg, RoundedCornerShape(topStart = 8.dp, topEnd = 3.dp, bottomStart = 3.dp, bottomEnd = 8.dp)))
        }
        Spacer(Modifier.size(12.dp))
        Text("Parrot", style = TextStyle(fontFamily = frauncesFamily(), fontWeight = FontWeight.Bold, fontSize = 26.sp), color = colors.ink)
    }
}

@Composable
private fun Point(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Check, contentDescription = null, tint = Ember.colors.ink2, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(6.dp))
        Text(text, style = Ember.type.meta.copy(fontSize = 15.sp), color = Ember.colors.ink2)
    }
}

/** A book and its open page with a sentence marked as it is read aloud. Only a picture. */
@Composable
private fun ReadingPicture() {
    val colors = Ember.colors
    val serif = frauncesFamily()
    Box(
        Modifier
            .size(width = 420.dp, height = 470.dp)
            .clipFill(colors.welcomeHero, RoundedCornerShape(24.dp))
            .clearAndSetSemantics { },
    ) {
        Box(
            Modifier
                .offset(x = 28.dp, y = 56.dp)
                .rotate(-6f)
                .size(width = 176.dp, height = 256.dp)
                .shadow(8.dp, RoundedCornerShape(4.dp))
                .background(colors.welcomeCoverRed)
                .padding(20.dp),
        ) {
            Text("Pride and Prejudice", style = TextStyle(fontFamily = serif, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 26.sp), color = colors.catalogueCoverInk)
            Text("JANE AUSTEN", style = Ember.type.label.copy(fontSize = 12.sp, letterSpacing = 1.sp), color = colors.catalogueCoverInk, modifier = Modifier.align(Alignment.BottomStart))
        }
        Box(
            Modifier
                .offset(x = 200.dp, y = 40.dp)
                .size(width = 200.dp, height = 300.dp)
                .shadow(6.dp, RoundedCornerShape(4.dp))
                .background(colors.welcomePage)
                .padding(22.dp),
        ) {
            Text(
                buildAnnotatedString {
                    append("It is a truth universally acknowledged, that a single man in possession of a good fortune ")
                    withStyle(SpanStyle(background = colors.welcomeHighlight)) { append("must be in want of a wife.") }
                },
                // Fraunces, which the page has loaded already: Literata here alone cost 400 KB on a first visit (docs/web-launch-report.txt).
                style = TextStyle(fontFamily = serif, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 25.sp),
                color = colors.welcomePageInk,
            )
        }
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .offset(y = (-48).dp)
                .shadow(4.dp, CircleShape)
                .background(colors.surface, CircleShape)
                .padding(start = 10.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.size(12.dp))
            Text(stringResource(StringRes.web_landing_listening), style = Ember.type.label.copy(fontSize = 15.sp), color = colors.ink)
        }
    }
}

