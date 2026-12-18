package com.retro99.database.implementation.dao.books

import com.retro99.database.implementation.DatabaseManager

/**
 * SQLDelight DAO for authors table operations.
 * Handles standalone creators from /api/v2/creators endpoint.
 */
internal class AuthorsSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val authorQueries get() = databaseManager.getDatabase().authorQueries

    suspend fun upsertAuthor(author: PersonSqlDelightEntity) {
        databaseManager.write {
            authorQueries.upsertAuthor(
                uuid = author.uuid,
                name = author.name,
                file_as = author.fileAs,
                created_at = author.createdAt,
                updated_at = author.updatedAt,
            )
        }
    }

    suspend fun getAllAuthors(): List<PersonSqlDelightEntity> {
        return databaseManager.read {
            authorQueries.getAllAuthors().executeAsList().map { row ->
                PersonSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    fileAs = row.file_as,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun getAuthorByUuid(uuid: String): PersonSqlDelightEntity? {
        return databaseManager.read {
            authorQueries.getAuthorByUuid(uuid).executeAsOneOrNull()?.let { row ->
                PersonSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    fileAs = row.file_as,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun deleteAllAuthors() {
        databaseManager.write {
            authorQueries.deleteAllAuthors()
        }
    }

    suspend fun deleteAuthor(uuid: String) {
        databaseManager.write {
            authorQueries.deleteAuthor(uuid)
        }
    }

    suspend fun getAuthorsCount(): Long {
        return databaseManager.read {
            authorQueries.getAuthorsCount().executeAsOne()
        }
    }
}

