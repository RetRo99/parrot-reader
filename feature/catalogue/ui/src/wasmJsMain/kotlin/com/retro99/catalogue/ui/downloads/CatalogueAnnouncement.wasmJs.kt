package com.retro99.catalogue.ui.downloads

import androidx.compose.runtime.Composable
import com.retro99.base.ui.compose.announceOnWeb

/** Compose draws on a canvas and carries no live region, so downloads are spoken through the page's hidden one. */
internal val webCatalogueAnnouncer: (String) -> Unit = ::announceOnWeb

@Composable
internal actual fun catalogueAnnouncementSender(): (String) -> Unit = webCatalogueAnnouncer
