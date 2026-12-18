package com.retro99.statistics.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.stringTextWrapper
import com.retro99.statistics.ui.model.ReadingSessionUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.statistics_sessions_no_sessions
import resources.translations.statistics_sessions_title
import resources.translations.statistics_sessions_total

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsDetailBottomSheet(
    sessionsDetailState: SessionsDetailState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSessionClick: (Long) -> Unit,
    onSessionDetailBack: () -> Unit,
    onGenerateRecap: () -> Unit,
    modifier: Modifier = Modifier,
    onSignIn: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    com.retro99.base.ui.compose.EmberBottomSheet(
        onDismiss = onDismiss,
        modifier = modifier,
    ) {
        val selected = sessionsDetailState.selected
        if (selected != null) {
            // Back leaves the detail for the list, not the whole sheet.
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = onSessionDetailBack,
            )
            SessionDetailContent(
                detail = selected,
                onBack = onSessionDetailBack,
                onGenerateRecap = onGenerateRecap,
                onSignIn = onSignIn,
            )
            return@EmberBottomSheet
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        ) {
            com.retro99.base.ui.compose.EmberSheetTitle(stringResource(StringRes.statistics_sessions_title), Modifier.padding(bottom = 4.dp))
            Text(
                text = stringResource(
                    StringRes.statistics_sessions_total,
                    sessionsDetailState.totalSessions,
                ),
                style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = Ember.colors.ink2,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            when {
                sessionsDetailState.isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                sessionsDetailState.error != null || sessionsDetailState.isCancelled -> {
                    StatisticsDetailLoadErrorContent(onRetry = onRetry)
                }

                sessionsDetailState.sessions.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(StringRes.statistics_sessions_no_sessions),
                            style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp),
                            color = Ember.colors.ink2,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(sessionsDetailState.sessions) { index, session ->
                            SessionItem(
                                session = session,
                                modifier = Modifier.clickable(role = Role.Button) { onSessionClick(session.id) },
                            )
                            if (index < sessionsDetailState.sessions.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = Ember.colors.line,
                                )
                            }
                        }
                        item {
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionItem(
    session: ReadingSessionUiModel,
    modifier: Modifier = Modifier,
) {
    val spokenTime = spokenReadingTime(session.durationMs)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Schedule,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = Ember.colors.accent,
        )

        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = session.bookTitle,
                style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
                color = Ember.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = session.dateFormatted,
                style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = Ember.colors.ink2,
            )
        }

        Text(
            text = stringTextWrapper(session.durationFormatted),
            modifier = Modifier.semantics { contentDescription = spokenTime },
            style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
            color = Ember.colors.accentText,
        )
    }
}
