package com.retro99.dictionary

import app.cash.sqldelight.db.SqlDriver
import com.retro99.packs.PackDownloader
import com.retro99.packs.PackFile
import com.retro99.packs.PackManager
import com.retro99.packs.PackManifest
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

data class DictionaryPackState(
    val installed: Boolean = false,
    val bundled: Boolean = false,
    val downloading: Boolean = false,
    val percent: Int = 0,
    val error: String? = null,
    val updateAvailable: Boolean = false,
    val sizeBytes: Long = ENGLISH_PACK.files.sumOf { it.size },
    val updateSizeBytes: Long = sizeBytes,
    val checking: Boolean = false,
    val upToDate: Boolean = false,
    /** Settings pages showing the check's answer. Held here so a result and a page closing cannot interleave. */
    val pagesOpen: Int = 0,
)

fun DictionaryPackState.checking() = copy(checking = true, upToDate = false, error = null)
/** [pageOpen] is false when the result arrives while no page shows it: the answer must not greet the next visit. */
fun DictionaryPackState.checked(updateAvailable: Boolean, updateSizeBytes: Long, pageOpen: Boolean = true) =
    copy(checking = false, upToDate = pageOpen && !updateAvailable, updateAvailable = updateAvailable, updateSizeBytes = updateSizeBytes, error = null)
fun DictionaryPackState.checkFailed(message: String, pageOpen: Boolean = true) = copy(checking = false, upToDate = false, error = message.takeIf { pageOpen })

val ENGLISH_PACK = PackManifest("dictionary-en", "oewn-2025-3", listOf(PackFile(
    "english.sqlite",
    "https://github.com/RetRo99/tts-models/releases/download/oewn-2025-3/english.sqlite",
    44_273_664,
    "66f9360daa4da29291906b40fa2ff8beb6815e02257348d363b6acb893e31304",
)))

/** Older downloaded dictionaries do not contain the name indexes in the bundled edition. */
internal fun dictionaryRevision(version: String): Long {
    val parts = version.split('-')
    if (parts.size != 3 || parts[0] != "oewn") return -1
    val year = parts[1].toIntOrNull() ?: return -1
    val release = parts[2].toIntOrNull() ?: return -1
    return if (year >= 0 && release >= 0) (year.toLong() shl 32) + release else -1
}

internal fun obsoleteDictionaryVersion(version: String) =
    dictionaryRevision(version) in 0 until dictionaryRevision(ENGLISH_PACK.version)

/** Device-scoped pack; download lifetime is independent of the selection and reader. */
@Single
class DictionaryService(
    @Provided private val platform: DictionaryPlatform,
    // The app's engine: on the web it turns a failed fetch into the IOException PackManager catches.
    @Provided engine: HttpClientEngineFactory<*>,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = HttpClient(engine) { install(HttpTimeout) { connectTimeoutMillis = 15_000; socketTimeoutMillis = 30_000 } }
    private val manager = PackManager(platform.packRoot.toPath(), PackDownloader(client), platform::availableBytes)
    private val bundled = BundledDictionaryPack(platform.packRoot.toPath(), platform::availableBytes,
        readBytes = platform::readBundled,
        install = { path, file -> platform.installBundled(path.toString(), file.size, file.sha256) },
        discardDownloads = { files -> manager.discardObsolete(ENGLISH_PACK.id, files, ::obsoleteDictionaryVersion) })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private var driver: SqlDriver? = null
    private var database: DictionaryDatabase? = null
    private var readers = 0
    private var latest = ENGLISH_PACK
    private val mutableState = MutableStateFlow(DictionaryPackState(installed = true,
        bundled = activeDownload() == null))
    val state: StateFlow<DictionaryPackState> = mutableState

    private fun activeDownload() = manager.activeVersion(ENGLISH_PACK.id)
        ?.takeIf { dictionaryRevision(it) >= dictionaryRevision(ENGLISH_PACK.version) }
        ?.let { manager.activeFile(ENGLISH_PACK.id, "english.sqlite") }

    private suspend fun preparedFile(downloaded: Path?) =
        downloaded?.also { bundled.discardObsolete() } ?: bundled.file()

    suspend fun acquire() = withContext(Dispatchers.IO) { mutex.withLock {
        // Prepare the file when the reader opens, keeping the SQLite index lazy.
        try { preparedFile(activeDownload()) }
        catch (error: CancellationException) { throw error }
        catch (error: Exception) { mutableState.update { it.copy(error = error.message) } }
        readers++
    } }
    suspend fun release() = withContext(Dispatchers.IO) { mutex.withLock {
        readers = (readers - 1).coerceAtLeast(0)
        if (readers == 0) closeIndex()
    } }

    /** No network or download is reachable from this method. */
    suspend fun lookup(selection: String, language: String? = null): DictionaryEntry? = withContext(Dispatchers.IO) {
        val word = dictionaryWord(selection) ?: return@withContext null
        mutex.withLock {
            try {
                val downloaded = activeDownload()
                val path = preparedFile(downloaded)
                val db = database ?: platform.open(path.toString()).let { opened ->
                    driver = opened
                    DictionaryDatabase(opened).also {
                        check(it.dictionaryQueries.version().executeAsOne() ==
                            if (downloaded != null) manager.activeVersion(ENGLISH_PACK.id) else ENGLISH_PACK.version)
                        database = it
                    }
                }
                val queries = db.dictionaryQueries
                lookupSelection(word, language,
                    word = { selected -> lookupDictionary(selected,
                        exact = { queries.entry(it).executeAsOneOrNull()?.let { entry -> json.decodeFromString<DictionaryEntry>(entry) } },
                        forms = { queries.forms(it).executeAsList() }) },
                    name = { queries.nameEntry(it).executeAsOneOrNull()?.let { entry -> json.decodeFromString<DictionaryEntry>(entry) } },
                    places = { key, country ->
                        val matches = queries.placeMatches(key, country).executeAsList()
                        matches.firstOrNull()?.let { first ->
                            val senses = matches.map { match ->
                                DictionarySense(if (match.name == first.name) match.gloss else "${match.name} — ${match.gloss}")
                            }
                            DictionaryEntry(first.name, groups = listOf(DictionaryGroup("place", senses)))
                        }
                    },
                    people = { selected, slovene ->
                        wikidataEntry(selected, slovene, queries.personMatches(selected.lowercase()).executeAsList())
                    })
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                closeIndex()
                mutableState.update { it.copy(error = error.message?.takeIf { m -> m.startsWith("Not enough storage") }
                    ?: "Dictionary could not be opened. Reinstall the app or remove the downloaded update.") }
                null
            }
        }
    }

    fun download() {
        if (mutableState.value.downloading) return
        mutableState.update { it.copy(downloading = true, error = null, percent = 0) }
        scope.launch {
            try {
                val installing = latest
                manager.install(installing, onProgress = { percent ->
                    // Five-percent steps avoid repeated e-ink refreshes.
                    val coarse = percent / 5 * 5
                    if (coarse != mutableState.value.percent) mutableState.update { it.copy(percent = coarse) }
                }, validateInstalled = { directory ->
                    platform.open((directory / "english.sqlite").toString()).let { opened ->
                        try {
                            val queries = DictionaryDatabase(opened).dictionaryQueries
                            check(queries.version().executeAsOne() == installing.version) { "Dictionary version is invalid. Try again." }
                            // Open the name indexes before allowing the download to replace the active file.
                            queries.nameEntry("").executeAsOneOrNull()
                            queries.placeMatches("", "").executeAsList()
                            queries.personMatches("").executeAsList()
                        } finally { opened.close() }
                    }
                })
                mutex.withLock { closeIndex() }
                mutableState.update { DictionaryPackState(installed = true, sizeBytes = installing.files.sumOf { it.size }, pagesOpen = it.pagesOpen) }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                mutableState.update { it.copy(downloading = false,
                    error = error.message?.takeIf { m -> m.startsWith("Not enough storage") } ?: "Could not download dictionary. Try again when online.") }
            }
        }
    }

    fun remove() {
        if (mutableState.value.downloading) return
        scope.launch {
            mutex.withLock { closeIndex(); manager.remove(ENGLISH_PACK.id) }
            mutableState.update { DictionaryPackState(installed = true, bundled = true,
                updateAvailable = latest.version != ENGLISH_PACK.version,
                updateSizeBytes = latest.files.sumOf { it.size }, pagesOpen = it.pagesOpen) }
        }
    }

    /** The settings page shows the check's answer while it is open; an answer that comes when none is open is dropped. */
    fun pageOpened() { mutableState.update { it.copy(pagesOpen = it.pagesOpen + 1) } }

    /** Only the last page closing clears the answer: another page may still be showing it. */
    fun pageClosed() {
        mutableState.update {
            val open = (it.pagesOpen - 1).coerceAtLeast(0)
            if (open > 0) it.copy(pagesOpen = open)
            else it.copy(pagesOpen = 0, upToDate = false, error = it.error.takeUnless { e -> e == UPDATE_CHECK_FAILED })
        }
    }

    val canCheckForUpdates: Boolean get() = platform.canUpdate

    /** Explicit settings action. Merely opening a reader or selecting text never checks online. */
    fun checkForUpdates() {
        if (mutableState.value.checking) return
        mutableState.update { it.checking() }
        scope.launch {
            updateCheckFailure {
                val response = client.get("https://github.com/RetRo99/tts-models/releases/download/dictionary/english-manifest.json")
                check(response.status.value == 200)
                val manifest = json.decodeFromString<PackManifest>(response.bodyAsText())
                manifest.validate()
                check(manifest.id == ENGLISH_PACK.id && manifest.files.size == 1 && manifest.files[0].path == "english.sqlite")
                latest = if (dictionaryRevision(manifest.version) > dictionaryRevision(ENGLISH_PACK.version)) manifest else ENGLISH_PACK
                val installedRevision = if (activeDownload() == null) dictionaryRevision(ENGLISH_PACK.version)
                    else dictionaryRevision(manager.activeVersion(manifest.id).orEmpty())
                val updateAvailable = dictionaryRevision(latest.version) > installedRevision
                mutableState.update { it.checked(updateAvailable, latest.files.sumOf { f -> f.size }, pageOpen = it.pagesOpen > 0) }
            }?.let { failure -> mutableState.update { it.checkFailed(failure, pageOpen = it.pagesOpen > 0) } }
        }
    }

    private fun closeIndex() { database = null; driver?.close(); driver = null }
}

internal const val UPDATE_CHECK_FAILED = "Could not check for updates. Try again when online."

/**
 * Runs an update check and returns what to say when it fails, null when it worked. Catches
 * Throwable: Kotlin/Wasm surfaces a refused browser fetch as kotlin.Error, not an Exception.
 */
internal suspend fun updateCheckFailure(check: suspend () -> Unit): String? = try {
    check()
    null
} catch (error: CancellationException) {
    throw error
} catch (_: Throwable) {
    UPDATE_CHECK_FAILED
}
