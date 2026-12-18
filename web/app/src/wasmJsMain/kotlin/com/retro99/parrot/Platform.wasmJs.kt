package com.retro99.parrot

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.retro99.base.ui.platform.isEinkDisplay

actual fun getPlatform(): Platform = object : Platform {
    override val name = "Web"
    override val isEink = isEinkDisplay()
}

@Composable
actual fun SetNavigationBarAppearance(isLight: Boolean, backgroundColor: Color) = Unit
