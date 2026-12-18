package com.retro99.database.implementation

import kotlin.test.Test
import kotlin.test.assertEquals

class DatabaseFilesOfProfileTest {

    @Test
    fun `the files of a profile database are the database its side files and its moved-aside copies`() {
        val names = listOf(
            "parrot_user_a.db",
            "parrot_user_a.db-wal",
            "parrot_user_a.db-shm",
            "parrot_user_a.db-journal",
            "parrot_user_a.db.recovery-20261017-101010-000",
            "parrot_user_a.db.recovery-20261017-101010-000-wal",
            "parrot_user_ab.db",
            "parrot_user_b.db",
            "parrot_user_b.db-wal",
        )

        val files = names.filter { name -> isDatabaseFileOf("parrot_user_a.db", name) }

        assertEquals(names.take(6), files)
    }
}
