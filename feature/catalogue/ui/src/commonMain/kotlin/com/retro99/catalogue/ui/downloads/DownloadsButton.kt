package com.retro99.catalogue.ui.downloads

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.accentOnNavActive
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.onAccentOnNavActive
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.shape.CircleShape
import resources.translations.catalogue_downloads_count_accessibility
import resources.translations.catalogue_downloads_title

/** The permanent Downloads entry in the catalogue hub. */
@Composable
fun DownloadsButton(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = if (count == 0) {
        stringResource(StringRes.catalogue_downloads_title)
    } else {
        stringResource(StringRes.catalogue_downloads_count_accessibility, count)
    }
    EmberButton(
        text = stringResource(StringRes.catalogue_downloads_title),
        onClick = onClick,
        style = EmberButtonStyle.Soft,
        compact = true,
        modifier = modifier.semantics { contentDescription = description },
        trailing = if (count > 0) {
            {
                Box(
                    Modifier.size(28.dp).clipFill(accentOnNavActive(Ember.colors), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Text(
                        count.toString(),
                        style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = onAccentOnNavActive(Ember.colors),
                    )
                }
            }
        } else null,
    )
}
