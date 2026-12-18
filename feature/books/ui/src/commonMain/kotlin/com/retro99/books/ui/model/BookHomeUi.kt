package com.retro99.books.ui.model

import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.components.homeShown
import com.retro99.server.api.ServerConfig

/**
 * The home badges show only when the list has books from more than one home. A linked book
 * counts with every home it has a copy in. Signed in to Parrot Cloud, this phone and the cloud
 * are two sources even once every book is in the cloud, so the words do not vanish when the
 * last local-only book is added.
 */
fun List<BookUiModel>.showHomeBadge(signedInToCloud: Boolean = false, bookStorageEnabled: Boolean): Boolean =
    availableHomes(bookStorageEnabled).size > 1 ||
        (signedInToCloud && bookStorageEnabled && any { book -> BookHome.ParrotCloud in book.homes })

/**
 * What tells apart two entries of one server type, by entry id: the entry's name, with its
 * host when the names are the same. Types with a single entry keep the type's name.
 */
fun List<ServerConfig>.entryLabels(): Map<String, String> =
    groupBy { server -> server.type }.values
        .filter { entries -> entries.size > 1 }
        .flatMap { entries ->
            val namesDiffer = entries.map { it.name }.distinct().size == entries.size
            entries.map { server ->
                val host = server.baseUrl.substringAfter("://").substringBefore('/')
                server.id to if (namesDiffer) server.name else "${server.name} ($host)"
            }
        }
        .toMap()

/** Every home in the list, linked copies included. */
fun List<BookUiModel>.availableHomes(bookStorageEnabled: Boolean): List<BookHome> =
    flatMap { book -> book.homes }.map { homeShown(it, bookStorageEnabled) }.distinct()

/**
 * Library books show the downloaded icon when they live in Parrot Cloud and have a device
 * copy. Server books keep today's rule: a cached file. A linked book also shows it when any
 * of its other copies is downloaded.
 */
fun BookUiModel.showDownloadedIcon(progressInfo: BookProgressInfoUiModel?): Boolean =
    hasDownloadedLinkedCopy() || when (this) {
        is BookUiModel.LibraryBook -> hasDeviceCopy && home == BookHome.ParrotCloud
        is BookUiModel.StorytellerBook -> progressInfo?.hasAnyCached == true
    }

/**
 * For the "Downloaded" quick filter: a device copy, or a cached server file, of this copy
 * or of any copy it is linked to.
 */
fun BookUiModel.isOnThisDevice(progressInfo: BookProgressInfoUiModel?): Boolean =
    hasDownloadedLinkedCopy() || when (this) {
        is BookUiModel.LibraryBook -> hasDeviceCopy
        is BookUiModel.StorytellerBook -> progressInfo?.hasAnyCached == true
    }

/** Books the Parrot Cloud banner can offer to add, before active-queue exclusions are applied. */
fun List<BookUiModel>.localOnlyBookCount(): Int = cloudBackupBooks().size

/** A linked book matches when any of its copies has that home. */
fun List<BookUiModel>.filterByHome(home: BookHome?, bookStorageEnabled: Boolean): List<BookUiModel> =
    if (home == null) {
        this
    } else {
        val shown = homeShown(home, bookStorageEnabled)
        filter { book -> shown in book.homes.map { homeShown(it, bookStorageEnabled) } }
    }

private fun BookUiModel.hasDownloadedLinkedCopy(): Boolean =
    linkedCopies.any { copy -> copy.isDownloaded }
