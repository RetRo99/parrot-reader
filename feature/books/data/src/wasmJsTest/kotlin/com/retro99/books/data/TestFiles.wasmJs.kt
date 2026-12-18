package com.retro99.books.data

// Disk files do not exist in the browser: tests that need them are Android and iPhone tests (this actual only
// lets the module's shared tests compile for web).
internal actual object TestFiles {
    actual fun write(name: String, bytes: ByteArray): String = error("No disk on web")
    actual fun exists(path: String): Boolean = false
    actual fun delete(path: String) = Unit
}
