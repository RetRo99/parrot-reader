package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable

/**
 * Shows the "Chapter audio" sheet wherever the app is, when something outside the reader
 * asks for it — the Settings row, or the preparation notification's "Open queue" action.
 *
 * It sits at the app's root, inside the theme, because the two things that ask for it are
 * not the reader: Settings is another screen, and a notification tap can arrive with no book
 * open at all. The reader screen keeps drawing its own copy of the sheet from its own state;
 * this is the one for everywhere else.
 *
 * The ask arrives through `ChapterAudioQueueStatus`, the domain seam. On a platform that
 * prepares nothing there are no asks and this draws nothing.
 */
@Composable
expect fun ChapterAudioQueueHost()
