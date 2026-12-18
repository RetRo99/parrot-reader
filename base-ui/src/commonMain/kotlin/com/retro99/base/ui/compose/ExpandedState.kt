package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_collapsed
import resources.translations.general_expanded

/** For a row that opens or closes a group below it: TalkBack says "Expanded" or "Collapsed" after its name. */
@Composable
fun Modifier.expandedState(expanded: Boolean): Modifier {
    val text = stringResource(if (expanded) StringRes.general_expanded else StringRes.general_collapsed)
    return semantics { stateDescription = text }
}
