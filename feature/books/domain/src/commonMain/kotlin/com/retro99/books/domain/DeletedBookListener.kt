package com.retro99.books.domain

/** Told when a library book has left this device, so nothing keeps pointing at it (Continue reading). */
fun interface DeletedBookListener {
    /** [bookUuid]: the id the reader opened the book with. */
    fun onDeletedFromDevice(bookUuid: String)
}
