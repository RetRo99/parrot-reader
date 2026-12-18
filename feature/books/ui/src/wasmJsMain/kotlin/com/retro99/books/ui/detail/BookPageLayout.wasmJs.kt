package com.retro99.books.ui.detail

import io.github.vinceglb.filekit.dialogs.FileKitType

// A website's book page (B6): cover and actions left, description and details right.
internal actual val twoColumnBookPage: Boolean = true

// An <input type=file> that offers JPEG, PNG and WebP files.
internal actual val coverPickerType: FileKitType = FileKitType.File(extensions = listOf("jpg", "jpeg", "png", "webp"))
