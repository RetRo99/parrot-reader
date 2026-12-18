package com.retro99.catalogue.ui.starter

import com.retro99.catalogue.ui.navigation.CataloguePlace
import com.retro99.catalogue.ui.navigation.CatalogueRouteReferences
import com.retro99.server.api.CatalogueTarget
import com.retro99.server.api.PublicCatalogueSources
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A free book shown on an empty library. [address] is its page in the starter catalogue. */
data class StarterBook(val title: String, val author: String, val address: String)

/** The shipped starter books and the id of their source. */
data class StarterBooks(val catalogueId: String, val books: List<StarterBook>)

/** Reads and validates the shipped starter book file. Only HTTPS book pages ship. */
fun parseStarterBooks(json: String): StarterBooks {
    val root = Json.parseToJsonElement(json).jsonObject
    val catalogueId = requireNotNull(root["catalogue"]?.jsonPrimitive?.contentOrNull) { "Missing starter field: catalogue" }
    val books = requireNotNull(root["books"]) { "Missing starter field: books" }.jsonArray.map { element ->
        val entry = element.jsonObject
        fun required(key: String) = requireNotNull(entry[key]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)) { "Missing starter field: $key" }
        StarterBook(title = required("title"), author = required("author"), address = required("address"))
    }
    require(books.all { it.address.startsWith("https://", ignoreCase = true) }) { "Starter book addresses must use HTTPS" }
    require(books.map { it.address }.distinct().size == books.size) { "Starter book addresses must be unique" }
    return StarterBooks(catalogueId, books)
}

/** Where tapping a starter book leads. */
sealed interface StarterBookDestination {
    /** A page of the catalogue [sourceId]; [pageRef] is null for its first page. */
    data class Catalogue(val sourceId: String, val pageRef: String?) : StarterBookDestination

    /** The catalogue could not be added or opened: Get books, where the user can see why. */
    data object GetBooks : StarterBookDestination
}

/** Publish the exact bundled edition's route without registering a catalogue. */
internal fun starterBookDestination(
    book: StarterBook,
    target: CatalogueTarget?,
    references: CatalogueRouteReferences,
): StarterBookDestination {
    if (target == null) return StarterBookDestination.GetBooks
    val sourceId = PublicCatalogueSources.BUNDLED_ID
    val place = CataloguePlace(target, book.title, fromEntryWithoutFiles = true)
    return StarterBookDestination.Catalogue(sourceId, references.referenceTo(sourceId, place))
}
