package com.retro99.parrot.android.qa

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.retro99.server.dropbox.DropboxApi
import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxEntry
import com.retro99.server.dropbox.DropboxException
import com.retro99.server.dropbox.DropboxOAuth
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import com.retro99.server.dropbox.DropboxOAuthException
import com.retro99.server.dropbox.DropboxTokens
import com.retro99.server.dropbox.dropboxConfiguration
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

/**
 * Debug-only driver for the Dropbox proof run (docs/dropbox-proof-plan.md). It never ships:
 * the release build does not link this source set. Started over adb:
 *
 *   adb -s <serial> shell am start -n com.lunariastudios.retro99.parrot/com.retro99.parrot.android.qa.DropboxProofActivity --es step <step> [extras]
 *
 * Steps: `send-on` / `send-off` / `send-mobile-on` / `send-mobile-off` (the prepared-audio sender's switches), `signin` (extra `--es redirect <uri>` to try the db- address), `refresh`, `list`
 * (`--es path "" | id:... | /folder`, `--ez ids true`), `mkdir` / `put` / `rm` (`--es path /Parrot/Prepared audio/...`, `put` takes `--es text`; writes are refused outside that folder), `download` (`--es path id:...`,
 * optional `--el first N --el last M` for a Range), `forget`. Without an app key it does nothing.
 *
 * Output goes to logcat tag DropboxProof and to files/dropbox-proof.log. It holds counts, status
 * codes, timings and 8-character hashes of ids; never a name, path, id or token. The refresh
 * token is kept in files/dropbox-proof-refresh (private to the app, debug build only).
 */
@OptIn(com.retro99.reader.ui.tts.DebugOnlyDropboxReceive::class)
class DropboxProofActivity : ComponentActivity() {
    private val log by lazy { File(filesDir, "dropbox-proof.log") }
    private val tokenFile by lazy { File(filesDir, "dropbox-proof-refresh") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val step = intent.getStringExtra("step").orEmpty()
        lifecycleScope.launch {
            try {
                run(step)
            } catch (e: DropboxException) {
                note("$step failed: ${e::class.simpleName} ${e.message}")
            } catch (e: DropboxOAuthException) {
                note("$step failed: ${e.message}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                note("$step failed: ${e::class.simpleName}")
            }
            finish()
        }
    }

    private suspend fun run(step: String) {
        val config = dropboxConfiguration(this)
        if (!config.isConfigured) return note("no app key: nothing done and no Dropbox host contacted")
        val http = HttpClient(OkHttp) { expectSuccess = false }
        try {
            when (step) {
                "signin" -> signIn(config, http)
                "refresh" -> {
                    tokens(config, http).accessToken()
                    note("refresh ok: access token obtained with the refresh token and no secret")
                }
                "list" -> list(config, http)
                "download" -> download(config, http)
                "mkdir" -> {
                    api(config, http).createFolder(intent.getStringExtra("path").orEmpty())
                    note("mkdir ok")
                }
                "put" -> {
                    val bytes = (intent.getStringExtra("text") ?: "parrot write check").toByteArray()
                    api(config, http).upload(intent.getStringExtra("path").orEmpty(), bytes)
                    note("put ok: bytes=${bytes.size}")
                }
                "rm" -> {
                    api(config, http).delete(intent.getStringExtra("path").orEmpty())
                    note("rm ok")
                }
                // Run 3's debug path to the sender's switches (the settings UI arrives in Run 5). The app's own
                // Dropbox sign-in is still needed; the running app notices the change and sweeps.
                "send-on", "send-off", "send-mobile-on", "send-mobile-off" -> {
                    val preferences = org.koin.core.context.GlobalContext.get().get<com.retro99.preferences.api.Preferences>()
                    val key = if ("mobile" in step) com.retro99.preferences.api.PreferencesKey.PreparedAudioDropboxMobileData
                    else com.retro99.preferences.api.PreferencesKey.PreparedAudioDropboxSend
                    preferences.putBoolean(key, step.endsWith("-on"))
                    note("$step ok")
                }
                // Re-consent of the APP's Dropbox server for write access (the UI for it arrives in Run 5).
                "reconsent" -> {
                    val koin = org.koin.core.context.GlobalContext.get()
                    val server = koin.get<com.retro99.server.api.ServerRegistry>().getAllServers()
                        .firstOrNull { it.type == com.retro99.base.server.ServerType.Dropbox }
                    if (server == null) return note("reconsent: no Dropbox server in the app")
                    val appContext = applicationContext
                    // Not this activity's scope: the browser trip ends the activity, and the sign-in must outlive it.
                    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                    kotlinx.coroutines.GlobalScope.launch {
                        val result = koin.get<com.retro99.server.dropbox.DropboxSignIn>().reconsentForWrite(server.id) { url ->
                            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        Log.i("DropboxProof", "reconsent: ${result::class.simpleName}")
                    }
                    note("reconsent started")
                }
                // Run 3 checks through the APP's Dropbox server: names (hex, extension) and sizes under the prepared-audio
                // folder; `send-clean` deletes the 32-hex book folders there and nothing else.
                "send-list", "send-clean" -> {
                    val koin = org.koin.core.context.GlobalContext.get()
                    val server = koin.get<com.retro99.server.api.ServerRegistry>().getAllServers()
                        .firstOrNull { it.type == com.retro99.base.server.ServerType.Dropbox }
                    if (server == null) return note("$step: no Dropbox server in the app")
                    val libraries = koin.get<com.retro99.server.dropbox.DropboxLibraries>()
                    val root = "/Parrot/Prepared audio"
                    val folders = libraries.reading(server.id) { it.listFolder(root, recursive = false).entries }
                        .filter { it.kind == DropboxEntry.Kind.Folder && Regex("[0-9a-f]{32}").matches(it.name.orEmpty()) }
                    for (folder in folders) {
                        if (step == "send-clean") {
                            libraries.writing(server.id) { it.delete("$root/${folder.name}") }
                            note("send-clean: deleted a book folder")
                        } else {
                            val files = libraries.reading(server.id) { it.listFolder("$root/${folder.name}", recursive = false).entries }
                            note("send-list: folder ${folder.name}: " + files.joinToString { "${it.name!!.take(8)}..${it.name!!.substringAfterLast('.')}=${it.size}" })
                        }
                    }
                    note("$step: ${folders.size} book folders")
                }
                // Run 4's debug path to the receiver (Run 5 brings the screens): extras `bookId` (library book id) and,
                // for `recv-download`, an optional `href` to fetch first. Fixed-format result, also in logcat.
                "recv-discover", "recv-download" -> {
                    val core = org.koin.core.context.GlobalContext.get().get<com.retro99.reader.ui.tts.TtsPreparedChapterBackup>()
                    val line = core.dropboxReceiveDebug(
                        step = step.removePrefix("recv-"),
                        bookId = intent.getStringExtra("bookId").orEmpty(),
                        currentHref = intent.getStringExtra("href"),
                    )
                    note("$step: $line")
                }
                "forget" -> note("forget: refresh token file deleted=${tokenFile.delete()}")
                else -> note("unknown step")
            }
        } finally {
            http.close()
        }
    }

    private suspend fun signIn(config: DropboxConfiguration, http: HttpClient) {
        val redirect = intent.getStringExtra("redirect") ?: DropboxOAuth.DEFAULT_REDIRECT_URI
        val oauth = DropboxOAuth(config, http, redirect)
        val auth = oauth.beginAuthorization()
        val code = DropboxOAuthCallbackRegistry.shared.awaitCode(auth.state) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(auth.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        val grant = oauth.exchangeCode(code, auth.verifier)
        tokenFile.writeText(grant.refreshToken)
        note("signin ok: redirect=${redirect.substringBefore("://")}:// account#${hash(grant.accountId.orEmpty())} expires_in=${grant.expiresInSeconds} writeGranted=${grant.writeGranted} scope=${grant.scope}")
    }

    private suspend fun list(config: DropboxConfiguration, http: HttpClient) {
        val api = api(config, http)
        val showIds = intent.getBooleanExtra("ids", false)
        val path = intent.getStringExtra("path").orEmpty()
        val start = SystemClock.elapsedRealtime()
        var pages = 1
        var page = api.listFolder(path)
        val all = page.entries.toMutableList()
        while (page.hasMore) {
            page = api.listFolderContinue(page.cursor)
            pages++
            all += page.entries
        }
        val ms = SystemClock.elapsedRealtime() - start
        note(
            "list ok: pages=$pages entries=${all.size} files=${all.count { it.kind == DropboxEntry.Kind.File }} " +
                "folders=${all.count { it.kind == DropboxEntry.Kind.Folder }} deleted=${all.count { it.kind == DropboxEntry.Kind.Deleted }} ms=$ms",
        )
        if (showIds) {
            all.forEach {
                note("entry ${it.kind} id#${hash(it.id.orEmpty())} path#${hash(it.pathLower.orEmpty())} rev#${hash(it.rev.orEmpty())} hash#${hash(it.contentHash.orEmpty())} size=${it.size}")
            }
        }
    }

    private suspend fun download(config: DropboxConfiguration, http: HttpClient) {
        // --el near N picks the file closest to N bytes, so no real name or id is ever typed or logged.
        val path = if (intent.hasExtra("near")) pathNear(config, http, intent.getLongExtra("near", 0)) else intent.getStringExtra("path").orEmpty()
        val first = if (intent.hasExtra("first")) intent.getLongExtra("first", 0) else null
        val last = if (intent.hasExtra("last")) intent.getLongExtra("last", 0) else null
        val start = SystemClock.elapsedRealtime()
        val result = api(config, http).download(path, first, last)
        note(
            "download ok: status=${result.status} content-length=${result.contentLength} content-range=${result.contentRange} " +
                "bytes=${result.bytesRead} ms=${SystemClock.elapsedRealtime() - start}",
        )
    }

    private suspend fun pathNear(config: DropboxConfiguration, http: HttpClient, size: Long): String {
        val api = api(config, http)
        var page = api.listFolder("")
        val all = page.entries.toMutableList()
        while (page.hasMore) {
            page = api.listFolderContinue(page.cursor)
            all += page.entries
        }
        val file = all.filter { it.kind == DropboxEntry.Kind.File && it.id != null }.minBy { kotlin.math.abs((it.size ?: 0) - size) }
        note("picked file id#${hash(file.id.orEmpty())} size=${file.size}")
        return file.id.orEmpty()
    }

    private fun tokens(config: DropboxConfiguration, http: HttpClient): DropboxTokens {
        val refresh = tokenFile.takeIf { it.isFile }?.readText() ?: throw DropboxException.ReconnectRequired()
        return DropboxTokens(DropboxOAuth(config, http), refresh)
    }

    private fun api(config: DropboxConfiguration, http: HttpClient) = DropboxApi(config, tokens(config, http), http)

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).take(4).joinToString("") { "%02x".format(it) }

    private fun note(line: String) {
        Log.i("DropboxProof", line)
        log.appendText(line + "\n")
    }
}
