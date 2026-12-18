package com.retro99.base.ui.replay

import androidx.compose.ui.Modifier

/**
 * Keeps this component out of session replay: the recording shows a blank box where it is. Android replay masks all text
 * and all images already (owner, 2026-11-18); this is the second layer on everything that shows a book's text (the reader,
 * highlights and notes, search results, popups) and the mask on every cover and loaded image, which the SDK's image
 * switch misses when a node has no content description.
 *
 * Android: PostHog's own mask (a semantics key it reads). The web has replay off; its reader pages carry the CSS class
 * `ph-no-capture` (reader-glue.mjs, pdf-glue.mjs). iPhone: PostHog is not on there yet.
 */
expect fun Modifier.noSessionReplay(): Modifier
