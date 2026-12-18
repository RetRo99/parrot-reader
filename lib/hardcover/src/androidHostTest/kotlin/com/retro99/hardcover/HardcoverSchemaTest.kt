package com.retro99.hardcover

import graphql.language.OperationDefinition
import graphql.parser.Parser
import graphql.schema.idl.SchemaParser
import graphql.schema.idl.UnExecutableSchemaGenerator
import graphql.validation.Validator
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every operation Parrot sends is checked against Hardcover's real published schema (hardcover-schema.graphql in this module's
 * test resources, from the hardcover-docs repository; its first lines say where and when). Hardcover refuses introspection without
 * a token, so this file is the only way to know field, argument and input-object names before a reader's token meets them.
 */
class HardcoverSchemaTest {
    private val sent = mutableListOf<String>()

    private val api = HardcoverHttpApi(
        HttpClient(MockEngine { request ->
            sent += Json.parseToJsonElement((request.body as TextContent).text).jsonObject["query"]!!.jsonPrimitive.content
            respond("""{"data":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(HttpTimeout) },
        { "http://stub" },
    )

    private val schema = UnExecutableSchemaGenerator.makeUnExecutableSchema(
        SchemaParser().parse(checkNotNull(javaClass.getResourceAsStream("/hardcover-schema.graphql")).bufferedReader().readText()),
    )

    @Test
    fun everyOperationParrotSendsIsValidAgainstHardcoversSchema() = runTest {
        api.me("t")
        api.findByIsbn("t", listOf("9780547928227", "0547928220"))
        api.search("t", "The Hobbit Tolkien")
        api.entry("t", 12)
        api.insertEntry("t", 12, null, 1)
        api.insertEntry("t", 12, 77, 2)
        api.setStatus("t", 1001, 3)
        api.setRating("t", 1001, 3.5)
        api.setRating("t", 1001, null)
        api.setProgress("t", 1002, 33)
        api.startRead("t", 1001, null, 33)
        api.startRead("t", 1001, 77, 33)
        api.finishRead("t", 1002, "2026-11-14")
        assertEquals(13, sent.size)
        val problems = sent.flatMap { query ->
            Validator().validateDocument(schema, Parser().parseDocument(query), Locale.ENGLISH).map { "${it.message} in: $query" }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun theValidatorReallyRejectsAnOperationTheSchemaDoesNotHave() {
        val wrongField = Validator().validateDocument(schema, Parser().parseDocument("query { me { id user_name } }"), Locale.ENGLISH)
        val wrongInput = Validator().validateDocument(
            schema,
            Parser().parseDocument("mutation { update_user_book(id: 1, object: {rating_value: 3}) { error } }"),
            Locale.ENGLISH,
        )
        assertTrue(wrongField.isNotEmpty() && wrongInput.isNotEmpty())
        assertTrue(Parser().parseDocument("query { me { id } }").definitions.single() is OperationDefinition)
    }
}
