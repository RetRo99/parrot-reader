package com.retro99.books.ui.list

import androidx.compose.runtime.Composable

/**
 * True on a connection that costs the user data: metered (mobile data, a hotspot, metered Wi-Fi,
 * iOS Low Data Mode). The same rule as the prepared-chapter backup's PreparedBackupNetwork.
 */
@Composable
internal expect fun rememberIsOnMobileData(): Boolean
