package com.retro99.parrot.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppResult
import com.retro99.books.data.EpubMetadata
import com.retro99.books.data.EpubMetadataExtractor
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.catalogue.data.CatalogueStagingFiles
import com.retro99.catalogue.data.StagingWriter
import com.retro99.cloud.implementation.CloudConfiguration
import com.retro99.cloud.implementation.CloudOAuthUrlLauncher
import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.SqlDriverFactory
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.setMain
import org.koin.core.Koin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.koinApplication
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/**
 * The app's own Koin graph: every module [ParrotKoinApp] lists, wired by the generated code.
 * Only what cannot exist on a build machine is replaced: the encrypted preferences, the
 * database file, the network engine and the staging folder (they need an Android Context or
 * the internet). Nothing between those edges is hand-built.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RealAppGraph(
    /** While true, moving a file into the library fails the way a full disk does. */
    private val libraryIsFull: () -> Boolean = { false },
    /** True: the library cannot copy a file (the web), only move it. */
    private val libraryCannotCopy: Boolean = false,
    /** True builds the app's own AppDropboxDevice instead of the stand-in (its reader files need a Context only when used). */
    private val realDropboxDevice: Boolean = false,
    /** Blank: Dropbox off, as in a release build. */
    private val dropboxKey: String = "",
    /** The phones' storage unless a test stands in for the web's seal. */
    private val dropboxTokens: com.retro99.server.dropbox.DropboxTokenStorage = com.retro99.server.dropbox.DropboxTokenStorage.Plain,
    /** More stand-ins for an outside edge (a server the test plays), declared last so they win. */
    private val edges: org.koin.core.module.Module.() -> Unit = {},
    private val respond: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { error("No network in this test") },
) : AutoCloseable {
    val stagingRoot: File = Files.createTempDirectory("real-graph-staging").toFile()
    val libraryRoot: File = Files.createTempDirectory("real-graph-library").toFile()
    /** The reader's download cache (filesDir/ebooks in the app). */
    /** Every path the library file store hashed, in order. */
    val hashed: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    val downloadsRoot: File = Files.createTempDirectory("real-graph-downloads").toFile()
    val serverDownloads = TempServerDownloads(downloadsRoot)
    private val databaseRoot: File = Files.createTempDirectory("real-graph-database").toFile()
    private val drivers = mutableListOf<SqlDriver>()

    /** Exceptions the app reported to analytics. */
    val reported = mutableListOf<Throwable>()

    private val application = koinApplication<ParrotKoinApp> {
        // Later definitions win.
        allowOverride(true)
        modules(
            module {
                single<Preferences> { InMemoryPreferences() }
                single<SqlDriverFactory> {
                    object : SqlDriverFactory {
                        // One file per profile, like the app: the database is opened more than
                        // once in a run and must be the same database each time.
                        override fun createDriver(userId: String): SqlDriver {
                            // Registers the SQLite driver with this class loader's own copy: DriverManager only
                            // offers a driver its caller's loader can see, and the first test of a run found none.
                            Class.forName("org.sqlite.JDBC")
                            val file = File(databaseRoot, "$userId.db")
                            val isNew = !file.exists()
                            return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").also { driver ->
                                if (isNew) AppDatabase.Schema.create(driver)
                                drivers += driver
                            }
                        }

                        override fun deleteUserDatabase(userId: String) = File(databaseRoot, "$userId.db").delete()
                    }
                }
                single<HttpClientEngineFactory<*>> {
                    object : HttpClientEngineFactory<MockEngineConfig> {
                        override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine =
                            MockEngine { request -> respond(request) }
                    }
                }
                single<CatalogueStagingFiles> { TempStagingFiles(stagingRoot) }
                // Firebase in the app. Errors are kept so a test can show what went wrong.
                single<Analytics> {
                    object : Analytics {
                        override fun logException(throwable: Throwable, message: String?) { reported += throwable }
                        override fun logEvent(event: AnalyticsEvent) = Unit
                        override fun setUserId(userId: String?) = Unit
                    }
                }
                // The library's files and its EPUB reader (Readium) are Android-only too.
                single<BookFileTransferFileStore> { TempLibraryFiles(libraryRoot, libraryIsFull, libraryCannotCopy, hashed) }
                single<com.retro99.books.domain.ServerDownloadFiles> { serverDownloads }
                single<EpubMetadataExtractor> {
                    object : EpubMetadataExtractor {
                        override suspend fun extractMetadata(filePath: String): AppResult<EpubMetadata> =
                            Ok(EpubMetadata("A Catalogue Book", "A. Writer", null, byteArrayOf(1, 2, 3), false, null))
                    }
                }
                // Read from the Android manifest in the app. Blank means "Parrot Cloud is not set up".
                single { CloudConfiguration(supabaseUrl = "", publishableKey = "") }
                // The reader's Continue reading (the real listener) needs an Android Context; the graph has none.
                single<com.retro99.books.domain.DeletedBookListener> { com.retro99.books.domain.DeletedBookListener { } }
                // The reader's downloaded files need an Android Context; the graph has none.
                if (!realDropboxDevice) single<com.retro99.server.dropbox.DropboxDevice> { com.retro99.server.dropbox.NoDropboxDevice }
                // Read from the Android manifest in the app. Blank means Dropbox is off.
                single { DropboxConfiguration(dropboxKey) }
                single { dropboxTokens }
                // Read from the connectivity service in the app; the graph has no Context. Unknown means metered.
                single { com.retro99.server.dropbox.DropboxNetwork { false } }
                single<CloudOAuthUrlLauncher> {
                    object : CloudOAuthUrlLauncher {
                        override fun open(url: String) = error("No browser in this test")
                    }
                }
                edges()
            },
        )
    }

    init {
        installMain()
    }

    val koin: Koin get() = application.koin

    /** For code that reads the global Koin (the reader's ViewModel does). */
    val koinApplication: org.koin.core.KoinApplication get() = application

    override fun close() {
        // The queue's scope is the app's, never closed by Koin; a download left running would read the deleted database (QA-BUG-2255).
        (koin.getOrNull<com.retro99.catalogue.domain.CatalogueAcquisitionManager>() as? com.retro99.catalogue.data.CatalogueAcquisitionQueue)?.let { queue ->
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(10_000) { queue.closeAndJoin() } }
        }
        application.close()
        drivers.forEach { driver -> runCatching { driver.close() } }
        stagingRoot.deleteRecursively()
        libraryRoot.deleteRecursively()
        downloadsRoot.deleteRecursively()
        databaseRoot.deleteRecursively()
    }
}

/** Reads a private constructor property, to compare instances without changing production code. */
internal fun Any.privateField(name: String): Any? =
    javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

private class TempStagingFiles(private val root: File) : CatalogueStagingFiles {
    override fun newPartPath(profileId: String): String =
        File(File(root, profileId), "${UUID.randomUUID()}${CatalogueStagingFiles.PART_SUFFIX}").absolutePath

    override suspend fun openForWriting(path: String): StagingWriter {
        File(path).parentFile?.mkdirs()
        val output = FileOutputStream(path, false)
        return object : StagingWriter {
            override fun write(buffer: ByteArray, length: Int) = output.write(buffer, 0, length)
            override fun close() = output.close()
        }
    }

    override suspend fun freeSpaceBytes(): Long? = null
    override suspend fun size(path: String) = File(path).length()
    override suspend fun sha256(path: String): String =
        MessageDigest.getInstance("SHA-256").digest(File(path).readBytes()).joinToString("") { "%02x".format(it) }
    override suspend fun rename(from: String, to: String) = File(from).renameTo(File(to))
    override suspend fun delete(path: String) { File(path).delete() }
    override suspend fun list(profileId: String): List<String> =
        File(root, profileId).listFiles().orEmpty().filter { it.isFile }.map { it.absolutePath }
    override suspend fun deleteFoldersExcept(profileIds: Set<String>) {
        root.listFiles().orEmpty().filter { it.isDirectory && it.name !in profileIds }.forEach { it.deleteRecursively() }
    }
}

/** The reader cache's names: `<uuid>_<type>.epub`, or an audiobook's `<uuid>_audiobook/01, 02...` folder. */
internal class TempServerDownloads(private val root: File) : com.retro99.books.domain.ServerDownloadFiles {
    override fun downloaded(bookUuid: String, type: com.retro99.books.domain.model.BookType, downloadRecord: String?): com.retro99.books.domain.ServerDownload? {
        val folder = File(root, "${bookUuid}_${type.value}")
        if (folder.isDirectory && !folder.list().isNullOrEmpty()) {
            // As the reader cache counts a multi-file record ("a|b|c").
            val expected = downloadRecord?.takeIf { '|' in it }?.split('|')?.count { it.isNotEmpty() }
            return com.retro99.books.domain.ServerDownload(folder.absolutePath, folder.list()!!.sorted(), expected)
        }
        return File(root, "${bookUuid}_${type.value}.epub").takeIf { it.isFile }?.let { com.retro99.books.domain.ServerDownload(it.absolutePath) }
    }

    /** Books whose files a test makes impossible to delete. */
    var undeletable = emptySet<String>()
    override fun delete(bookUuid: String, type: com.retro99.books.domain.model.BookType): Boolean {
        if (bookUuid in undeletable) return false
        // As EbookFiles.deleteEbookCache: the download and its unfinished leftovers.
        listOf("", ".part", ".unpacking").forEach { suffix -> File(root, "${bookUuid}_${type.value}$suffix").deleteRecursively() }
        File(root, "${bookUuid}_${type.value}.epub").delete()
        return true
    }

    /** Books whose prepared audio was deleted. */
    val preparedAudioDeleted = mutableListOf<String>()
    override suspend fun deletePreparedAudio(bookUuid: String) {
        preparedAudioDeleted += bookUuid
    }
}

private class TempLibraryFiles(
    private val root: File,
    private val isFull: () -> Boolean,
    private val cannotCopy: Boolean = false,
    private val hashed: MutableList<String> = mutableListOf(),
) : BookFileTransferFileStore {
    override fun stagingPath(transferId: String) = File(root, "staging/$transferId.part").absolutePath
    override fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String) =
        File(root, "library/${libraryBookId}_$mediaType.$extension").absolutePath
    override suspend fun exists(path: String) = File(path).exists()
    override suspend fun size(path: String) = File(path).length()
    override fun contentHash(path: String): String {
        hashed += path
        return MessageDigest.getInstance("SHA-256").digest(File(path).readBytes()).joinToString("") { "%02x".format(it) }
    }
    override suspend fun truncate(path: String) { File(path).apply { parentFile.mkdirs() }.writeBytes(byteArrayOf()) }
    override suspend fun write(path: String, offset: Long, bytes: ByteArray) = error("No cloud transfers in this test")
    override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) {
        if (isFull()) throw java.io.IOException("No space left on device")
        val destination = File(destinationPath).apply { parentFile.mkdirs() }
        // As the real stores: an empty or partial file or folder already there is replaced.
        if (destination.exists()) destination.deleteRecursively()
        check(File(stagingPath).renameTo(destination)) { "Could not move the file into the library" }
    }
    override suspend fun copyToImportedStore(sourcePath: String, destinationPath: String) {
        if (cannotCopy) throw UnsupportedOperationException("Copying a book file is not supported on this platform")
        if (isFull()) throw java.io.IOException("No space left on device")
        File(sourcePath).copyRecursively(File(destinationPath).apply { parentFile.mkdirs() }, overwrite = true)
    }
    override fun coverPath(libraryBookId: String) = File(root, "covers/$libraryBookId.png").absolutePath
    override suspend fun writeCover(libraryBookId: String, bytes: ByteArray): String {
        if (isFull()) throw java.io.IOException("No space left on device")
        val cover = File(coverPath(libraryBookId)).apply { parentFile.mkdirs() }
        cover.writeBytes(bytes)
        return cover.absolutePath
    }
    override suspend fun delete(path: String): Boolean = File(path).let { file -> !file.exists() || file.deleteRecursively() }
}

private val mainForTests: Unit by lazy { Dispatchers.setMain(Dispatchers.Unconfined) }

/** Main for the tests, set once and never reset (Unconfined has no test scheduler, so runTest in other tests keeps its own clock): leftover coroutines of an earlier graph still use it (QA-BUG-0418). */
internal fun installMain() = mainForTests
