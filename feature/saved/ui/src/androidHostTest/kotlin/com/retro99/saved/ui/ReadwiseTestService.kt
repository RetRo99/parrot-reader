package com.retro99.saved.ui

import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.readwise.ReadwiseApi
import com.retro99.saved.domain.readwise.ReadwiseHighlight
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.domain.readwise.ReadwiseResult
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.saved.domain.readwise.ReadwiseStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Instant

/** A ReadwiseService with a store that holds [local] and an api that accepts everything, for screens that koinInject it. */
fun fakeReadwiseService(local: ReadwiseLocal) = ReadwiseService(
    api = object : ReadwiseApi {
        override suspend fun checkToken(token: String) = ReadwiseResult.Ok
        override suspend fun send(token: String, highlights: List<ReadwiseHighlight>) = ReadwiseResult.Ok
    },
    store = object : ReadwiseStore {
        override val local: Flow<ReadwiseLocal> = MutableStateFlow(local)
        override suspend fun token(): String? = null
        override suspend fun saveToken(token: String) = Unit
        override suspend fun forget() = Unit
        override suspend fun setExpired() = Unit
        override suspend fun acceptNotice() = Unit
        override suspend fun markSent(highlights: List<ReadwiseHighlight>, at: Instant) = Unit
        override suspend fun setLastSent(at: Instant, count: Int) = Unit
    },
    repository = object : SavedItemsRepository {
        override fun observeForBook(bookKeys: Set<String>, bookUuids: Set<String>): Flow<List<SavedItem>> = emptyFlow()
        override fun observeAll(): Flow<List<SavedItem>> = emptyFlow()
        override suspend fun get(id: String): SavedItem? = null
        override suspend fun save(items: List<SavedItem>) = Unit
        override suspend fun delete(id: String): SavedItem? = null
        override suspend fun addTag(itemId: String, tag: String) = Unit
        override suspend fun removeTag(itemId: String, tag: String) = Unit
        override suspend fun getSnippetPending(bookUuid: String): List<SavedItem> = emptyList()
        override fun observePendingSyncCount(): Flow<Long> = emptyFlow()
    },
)
