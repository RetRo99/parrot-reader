package com.retro99.base.ui.compose

import androidx.compose.ui.Modifier

/** Touch apps have no link addresses: a press does what the element does. */
actual fun Modifier.siteLink(address: String?): Modifier = this
