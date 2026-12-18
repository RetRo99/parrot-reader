package com.retro99.sync.domain

/**
 * Gives every book the id its file and owner name (`docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md`, stage S1).
 * A sync pass calls it before it binds queued changes to the account, so a book imported while signed out
 * is first pushed under its account id and never under its profile id.
 */
fun interface BookIdReconciler {
    suspend fun reconcile()
}
