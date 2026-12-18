package com.retro99.login.ui.welcome

import com.retro99.base.ui.compose.WelcomeHeroPanel
import com.retro99.base.ui.compose.welcomeSideBySide
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.welcome_any_device
import resources.translations.welcome_build_debug
import resources.translations.welcome_letter_one
import resources.translations.welcome_connect_server
import resources.translations.welcome_connect_server_accessibility
import resources.translations.welcome_eink_ready
import resources.translations.welcome_have_account
import resources.translations.welcome_parrot_cloud
import resources.translations.welcome_phone_files
import resources.translations.welcome_phone_files_web
import resources.translations.welcome_phone_files_accessibility
import resources.translations.welcome_phone_files_accessibility_web
import resources.translations.welcome_sign_in_link
import resources.translations.welcome_subtitle
import resources.translations.welcome_title
import resources.translations.welcome_use_cloud_accessibility
import resources.translations.welcome_cloud_sign_in_accessibility
import resources.translations.welcome_where_books
import resources.translations.welcome_works_offline
import com.retro99.base.ui.compose.clipFill

/** Welcome's choices and the server sign-in form on wide windows (docs/wide-layout-plan.txt 2). */
internal val LoginColumnMaxWidth = 560.dp

/** Empty on Compact (today's layout); otherwise centred at [LoginColumnMaxWidth]. */
@Composable
internal fun Modifier.loginColumnWhenWide(): Modifier =
    if (LocalWindowWidthClass.current == WindowWidthClass.Compact) this else centredMaxWidth(LoginColumnMaxWidth)

@Composable
fun WelcomeScreen(
    isDebug: Boolean,
    onServerClick: () -> Unit,
    onCloudCreateAccountClick: () -> Unit,
    onCloudSignInClick: () -> Unit,
    onPhoneFilesClick: () -> Unit,
    onCompactLayoutAvailable: () -> Unit,
    modifier: Modifier = Modifier,
    iosPlatform: Boolean = isIosPlatform(),
) {
    val colors = Ember.colors
    val style = Ember.style

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .semantics { isTraversalGroup = true },
    ) {
        val isCompact = maxHeight < 600.dp
        LaunchedEffect(isCompact) {
            if (isCompact) onCompactLayoutAvailable()
        }

        // Short and not Compact (a phone turned sideways, a short browser window): the whole page
        // scrolls, so no choice falls below the window. Compact keeps today's fixed layout.
        // Large text (font scale above 1.3) also scrolls: the fixed layout pushed choices off screen.
        val scrollPage = welcomeScrollsPage(maxWidth, maxHeight, LocalWindowWidthClass.current, isLargeText())
        val choiceGap = if (iosPlatform && !scrollPage && LocalWindowWidthClass.current == WindowWidthClass.Compact) 16.dp else 0.dp

        // Reserve room for the title and choices. Let the illustration absorb the phone's minimum gap.
        val heroHeight = (maxHeight - 396.dp).coerceIn(230.dp, 450.dp) - choiceGap

        val boxHeight = maxHeight
        val fitArtwork = maxWidth > maxHeight && maxHeight < 600.dp
        if (welcomeSideBySide(maxWidth, maxHeight, isLargeText())) {
            // QA-BUG-2367: sideways the hero shrank and the choices fell below the window.
            // Hero and title on the left, the choices on the right, each column scrolls if it must.
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    WelcomeHeroPanel(
                        height = (boxHeight - 150.dp).coerceIn(120.dp, 250.dp),
                        chapterLabel = stringResource(StringRes.welcome_letter_one),
                        fitArtwork = true,
                        chipsModifier = Modifier.loginColumnWhenWide(),
                    )
                    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 12.dp, bottom = 12.dp)) {
                        Text(
                            text = stringResource(StringRes.welcome_title),
                            style = Ember.type.screenTitle.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
                            color = colors.ink,
                            maxLines = 1,
                            modifier = Modifier.semantics { heading(); traversalIndex = 0f },
                        )
                        Text(
                            text = stringResource(StringRes.welcome_subtitle),
                            style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp),
                            color = colors.ink2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { traversalIndex = 1f },
                        )
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).statusBarsPadding(),
                    verticalArrangement = Arrangement.Center,
                ) {
                    WelcomeChoices(onServerClick, onCloudCreateAccountClick, onCloudSignInClick, onPhoneFilesClick, Modifier.padding(vertical = 12.dp))
                }
            }
        } else Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (scrollPage) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            WelcomeHeroPanel(
                height = heroHeight,
                chapterLabel = stringResource(StringRes.welcome_letter_one),
                fitArtwork = fitArtwork,
                chipsModifier = Modifier.loginColumnWhenWide(),
            )

            Column(
                modifier = (if (scrollPage) Modifier else Modifier.weight(1f))
                    .fillMaxWidth()
                    .loginColumnWhenWide(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp)
                        .padding(top = 26.dp),
                ) {
                    Text(
                        text = stringResource(StringRes.welcome_title),
                        style = Ember.type.screenTitle.copy(
                            fontSize = 44.sp,
                            lineHeight = 52.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = colors.ink,
                        maxLines = 1,
                        modifier = Modifier.semantics {
                            heading()
                            traversalIndex = 0f
                        },
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(StringRes.welcome_subtitle),
                        style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp),
                        color = colors.ink2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { traversalIndex = 1f },
                    )
                }

                if (choiceGap > 0.dp) Spacer(Modifier.height(choiceGap))
                Spacer(modifier = if (scrollPage) Modifier.height(24.dp) else Modifier.weight(1f))

                WelcomeChoices(
                    onServerClick = onServerClick,
                    onCloudCreateAccountClick = onCloudCreateAccountClick,
                    onCloudSignInClick = onCloudSignInClick,
                    onPhoneFilesClick = onPhoneFilesClick,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }

        if (isDebug) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 16.dp),
                shape = CircleShape,
                color = colors.welcomeChip,
                border = if (style.isEink) androidx.compose.foundation.BorderStroke(2.dp, colors.line) else null,
            ) {
                Text(
                    text = stringResource(StringRes.welcome_build_debug),
                    style = Ember.type.eyebrow.copy(fontSize = 10.sp),
                    color = colors.accentText,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

/** The where-are-your-books label, the three choices and the sign-in link (one column on every layout). */
@Composable
private fun WelcomeChoices(
    onServerClick: () -> Unit,
    onCloudCreateAccountClick: () -> Unit,
    onCloudSignInClick: () -> Unit,
    onPhoneFilesClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
            Text(
                text = stringResource(StringRes.welcome_where_books),
                style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 18.sp),
                color = colors.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { traversalIndex = 3f },
            )

            WelcomeChoiceButton(
                label = stringResource(StringRes.welcome_parrot_cloud),
                accessibilityLabel = stringResource(StringRes.welcome_use_cloud_accessibility),
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Cloud,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                onClick = onCloudCreateAccountClick,
                orderIndex = 4f,
                primary = true,
            )

            WelcomeChoiceButton(
                label = stringResource(StringRes.welcome_connect_server),
                accessibilityLabel = stringResource(StringRes.welcome_connect_server_accessibility),
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Dns,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                onClick = onServerClick,
                orderIndex = 5f,
            )

            WelcomeChoiceButton(
                label = stringResource(if (isWebPlatform()) StringRes.welcome_phone_files_web else StringRes.welcome_phone_files),
                accessibilityLabel = stringResource(if (isWebPlatform()) StringRes.welcome_phone_files_accessibility_web else StringRes.welcome_phone_files_accessibility),
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                onClick = onPhoneFilesClick,
                orderIndex = 6f,
            )

            WelcomeSignInLink(
                onCloudSignInClick = onCloudSignInClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { traversalIndex = 7f },
            )
    }
}

/** Font scale above 1.3: Welcome's fixed one-screen layout no longer fits. */
@Composable
private fun isLargeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f

@Composable
private fun WelcomeChoiceButton(
    label: String,
    accessibilityLabel: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    orderIndex: Float,
    modifier: Modifier = Modifier,
    /** The one filled button on the screen (Rule 1); the others are outlined. */
    primary: Boolean = false,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val shape = CircleShape
    val contentColor = when {
        isEink -> colors.ink
        primary -> colors.onAccent
        else -> colors.accentText
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clipFill(if (primary && !isEink) colors.accent else if (isEink) colors.surface else Color.Transparent, shape)
            .then(
                when {
                    isEink -> Modifier.border(2.dp, colors.line, shape)
                    primary -> Modifier
                    else -> Modifier.border(1.5.dp, colors.chipBorder, shape)
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = accessibilityLabel
                traversalIndex = orderIndex
            }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProviderContentColor(icon = icon, color = contentColor)
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            color = contentColor,
            style = Ember.type.label.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
            // Wraps under large text instead of being cut off; one line otherwise (pinned pictures).
            textAlign = if (isLargeText()) TextAlign.Center else null,
            maxLines = if (isLargeText()) Int.MAX_VALUE else 1,
            softWrap = isLargeText(),
        )
    }
}

@Composable
private fun CompositionLocalProviderContentColor(icon: @Composable () -> Unit, color: Color) {
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides color,
        content = icon,
    )
}

@Composable
private fun WelcomeSignInLink(
    onCloudSignInClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val cloudSignInAccessibility = stringResource(StringRes.welcome_cloud_sign_in_accessibility)
    val cloudSignInOrder = 7f
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(StringRes.welcome_have_account),
            // Wraps under large text and leaves room for the link; one line otherwise (pinned pictures).
            modifier = Modifier.alignByBaseline().then(if (isLargeText()) Modifier.weight(1f, fill = false) else Modifier),
            style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp),
            color = colors.ink2,
            textAlign = if (isLargeText()) TextAlign.End else null,
            maxLines = if (isLargeText()) Int.MAX_VALUE else 1,
            softWrap = isLargeText(),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = stringResource(StringRes.welcome_sign_in_link),
            modifier = Modifier
                .alignByBaseline()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onCloudSignInClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = cloudSignInAccessibility
                    traversalIndex = cloudSignInOrder
                }
                .padding(horizontal = 4.dp, vertical = 12.dp),
            style = Ember.type.label.copy(fontSize = 14.sp, lineHeight = 20.sp),
            color = colors.accentText,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Whether the whole Welcome page scrolls so no choice falls below the window (QA-BUG-0021): a short
 * window that is not Compact, a short window wider than tall (a small phone or split screen sideways,
 * even under 600 dp), or large text. Short and upright keeps today's fixed layout.
 */
internal fun welcomeScrollsPage(width: Dp, height: Dp, widthClass: WindowWidthClass, largeText: Boolean): Boolean {
    val short = height < 600.dp
    return (short && (widthClass != WindowWidthClass.Compact || width > height)) || largeText
}

