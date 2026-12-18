package com.retro99.books.data

import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Single

/** KOReader's document id of the file at a path on this device (web: the book's packed file). */
fun interface KosyncFileIds {
    /** Null when the file is not there or cannot be read. */
    suspend fun idOf(path: String): String?
}

@Single(binds = [KosyncFileIds::class])
internal class DefaultKosyncFileIds : KosyncFileIds {
    override suspend fun idOf(path: String): String? = try {
        openFileBytes(path)?.let { file -> KosyncDocumentId.compute(file) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
