package com.retro99.reader.ui.reader

/**
 * Where a reader or audiobook player was opened from, for analytics. One value because
 * parametersOf matches by type at a moving index and a null does not move it: two nullable
 * Strings passed on their own sent every later value to the first one of its type.
 */
data class ReaderOpenTrace(val entryPoint: String?, val correlationId: String?)
