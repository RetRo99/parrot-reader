package com.retro99.base.ui.sharing

import androidx.compose.ui.graphics.ImageBitmap

/** The bitmap as PNG bytes, for saving or sharing an image Parrot drew. */
expect fun ImageBitmap.encodeToPng(): ByteArray
