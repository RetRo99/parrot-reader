package com.retro99.books.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_importing

/**
 * The library picker's "Importing book…" dialog, with the file's [name], while a book another app
 * handed over imports (Android's IncomingBook, the iPhone's IncomingBookBridge).
 */
@Composable
fun ImportingBookDialog(name: String) {
    EmberDialog(
        onDismissRequest = { },
        title = stringResource(StringRes.books_importing),
        actions = emptyList(),
        body = AnnotatedString(name),
        content = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(16.dp))
                CircularProgressIndicator(Modifier.size(48.dp))
                Spacer(Modifier.height(16.dp))
            }
        },
    )
}
