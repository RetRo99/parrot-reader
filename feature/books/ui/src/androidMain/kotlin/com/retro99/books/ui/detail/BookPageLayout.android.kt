package com.retro99.books.ui.detail

import io.github.vinceglb.filekit.dialogs.FileKitType

// Touch tablets keep the one centred column.
internal actual val twoColumnBookPage: Boolean = false

// The Photo Picker.
internal actual val coverPickerType: FileKitType = FileKitType.Image
