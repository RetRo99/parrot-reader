package com.retro99.reader.data

/**
 * Whether the account's answer is this phone's edit: every synced value of the row equal, text trimmed (the caller lists them the same way
 * for both sides). One rule for Ask and speech, used for the server's push answer and for a pulled row of the setup's own.
 */
internal fun confirmsEdit(held: List<Any>?, answered: List<Any>?): Boolean = held != null && held == answered
