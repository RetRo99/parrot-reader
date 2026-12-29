package com.retro99.reader.domain.tts.endpoint

import com.retro99.reader.domain.ask.AskConfigProblem
import com.retro99.reader.domain.ask.httpAddressProblem
import com.retro99.reader.domain.ask.parseUrl
import kotlinx.coroutines.flow.Flow

/** Why a typed-in speech server cannot be used. */
enum class SpeechConfigProblem { NO_URL, BAD_URL, INSECURE_URL, NO_MODEL, NO_VOICE, KEY_UNREADABLE, NO_KEY }

/**
 * How the server is asked. [OPENAI]: POST .../audio/speech, WAV bytes back. [MIMO]: Xiaomi MiMo-V2.5-TTS, POST .../chat/completions with
 * the text as the assistant message, base64 WAV back in choices[0].message.audio.data (mimo.mi.com, speech-synthesis-v2.5).
 */
enum class SpeechServerKind(val path: String) {
    OPENAI("/audio/speech"),
    MIMO("/chat/completions"),
}

const val MIMO_BASE_URL = "https://api.xiaomimimo.com/v1"
const val MIMO_MODEL = "mimo-v2.5-tts"
const val MIMO_DEFAULT_VOICE = "mimo_default"

/**
 * The speech server the reader typed in: an OpenAI-compatible [baseUrl] ("http://192.168.1.20:8880/v1"), a [model], a [voice] and an
 * [apiKey] (empty for a server that needs none). The key never appears in [toString]; the class is not serializable.
 */
data class SpeechEndpointConfig(
    val baseUrl: String = "",
    val model: String = "",
    val voice: String = "",
    val apiKey: String = "",
    /** A key was stored but could not be read back (the web's sealed key lost its browser key): it has to be typed again. */
    val keyUnreadable: Boolean = false,
    val kind: SpeechServerKind = SpeechServerKind.OPENAI,
    /** The stored server is of a kind this build does not know (a newer app made it). It is kept untouched, and this config is empty. */
    val fromNewerApp: Boolean = false,
) {
    override fun toString(): String = "SpeechEndpointConfig(kind=$kind, host=${host.orEmpty()}, model=$model, voice=$voice, key=${if (apiKey.isBlank()) "none" else "set"})"

    /** The host the book text and the key go to, or null when the address is not usable. */
    val host: String? get() = parseUrl(baseUrl.trim())?.host

    /** Where the book text and the key go: scheme, host and port ("https://tts.example.com:443"), or null when the address is not usable. */
    val origin: String? get() = speechOrigin(baseUrl)

    /** The first thing wrong with the setup, or null when it can be used. Addresses are read by the same rules as "Ask this book". */
    fun problem(): SpeechConfigProblem? {
        val url = baseUrl.trim()
        if (url.isEmpty()) return SpeechConfigProblem.NO_URL
        val parsed = parseUrl(url) ?: return SpeechConfigProblem.BAD_URL
        if (parsed.scheme == "http") when (httpAddressProblem(parsed.host)) {
            AskConfigProblem.BAD_URL -> return SpeechConfigProblem.BAD_URL
            AskConfigProblem.INSECURE_URL -> return SpeechConfigProblem.INSECURE_URL
            else -> Unit
        }
        if (model.isBlank()) return SpeechConfigProblem.NO_MODEL
        if (voice.isBlank()) return SpeechConfigProblem.NO_VOICE
        if (keyUnreadable) return SpeechConfigProblem.KEY_UNREADABLE
        // MiMo is a hosted service: without a key every sentence would be sent only to be refused.
        if (kind == SpeechServerKind.MIMO && apiKey.isBlank()) return SpeechConfigProblem.NO_KEY
        return null
    }

    /** The speech URL: the typed address plus [kind]'s path ("/audio/speech") unless it already ends so. Null when [problem] is not null. */
    val speechUrl: String?
        get() {
            if (problem() != null) return null
            val url = baseUrl.trim().trimEnd('/')
            return if (url.endsWith(kind.path)) url else "$url${kind.path}"
        }

    val isUsable: Boolean get() = problem() == null

    /** Names this server, model and voice: prepared audio made with one is never mixed with another. */
    val fingerprint: String
        get() = "ep1:" + ("${baseUrl.trim().trimEnd('/')}|${model.trim()}|${voice.trim()}" + if (kind == SpeechServerKind.OPENAI) "" else "|$kind")
            .hashCode().toUInt().toString(16)
}

/**
 * The setup after the reader picks [kind]: MiMo fills its own address and model (and its default voice unless a MiMo voice was chosen);
 * back to OpenAI-compatible empties what MiMo filled in and keeps anything the reader typed. The key is left to [speechKeyFor].
 */
fun SpeechEndpointConfig.withKind(kind: SpeechServerKind): SpeechEndpointConfig = when (kind) {
    SpeechServerKind.MIMO -> copy(
        kind = kind, baseUrl = MIMO_BASE_URL, model = MIMO_MODEL,
        voice = voice.takeIf { this.kind == SpeechServerKind.MIMO && it.isNotBlank() } ?: MIMO_DEFAULT_VOICE,
    )
    SpeechServerKind.OPENAI ->
        if (baseUrl.trim().trimEnd('/') == MIMO_BASE_URL) copy(kind = kind, baseUrl = "", model = "", voice = "") else copy(kind = kind)
}

/** Scheme, host and port of [address], lower case, the port always written; null when the address cannot be read. */
fun speechOrigin(address: String): String? = parseUrl(address.trim())?.let { "${it.scheme}://${it.host}:${it.port}" }

/**
 * The key the setup shows and sends for [address]: what the reader [typed] (null: nothing typed since the sheet opened), else the [stored]
 * key but only while the address is still the stored server's origin. A key is never carried to another host, scheme or port.
 */
fun speechKeyFor(stored: SpeechEndpointConfig, address: String, typed: String?): String =
    typed ?: stored.apiKey.takeIf { stored.origin != null && stored.origin == speechOrigin(address) }.orEmpty()

/**
 * What the typed key becomes when the address goes from [old] to [new]: kept while the origin (scheme, host, port) is the same or when
 * it was typed before any address was usable, else dropped (null), because a key belongs to the origin it was entered for.
 */
fun speechTypedKeyAfterAddressChange(typed: String?, old: String, new: String): String? =
    typed?.takeIf { speechOrigin(old).let { before -> before == null || before == speechOrigin(new) } }

/** What can go wrong, in words the reader's screen can name; none carries the server's own message. */
enum class SpeechFailure {
    NOT_CONFIGURED, NOTICE_NEEDED, UNAUTHORIZED, NOT_FOUND, REFUSED, RATE_LIMITED, SERVER, INSECURE,
    /** Plain http to a private address, but the phone is not on Wi-Fi or Ethernet (mobile data, or unknown): that address is not this reader's network. */
    LOCAL_NETWORK_ONLY,
    TIMEOUT, NETWORK, BAD_AUDIO,
}

fun mapSpeechStatus(status: Int): SpeechFailure = when (status) {
    401, 403 -> SpeechFailure.UNAUTHORIZED
    404 -> SpeechFailure.NOT_FOUND
    408 -> SpeechFailure.TIMEOUT
    429 -> SpeechFailure.RATE_LIMITED
    in 400..499 -> SpeechFailure.REFUSED
    in 500..599 -> SpeechFailure.SERVER
    else -> SpeechFailure.BAD_AUDIO
}

sealed interface SpeechResult {
    /** A canonical 16-bit PCM WAV file's bytes. */
    class Audio(val wav: ByteArray) : SpeechResult
    data class Failed(val failure: SpeechFailure) : SpeechResult
}

/** Asks the typed-in server for speech. Never logs the text or the key. */
interface SpeechEndpointEngine {
    suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult
}

/** The typed-in server and the note about it, kept on this device (the key never leaves it). */
interface SpeechEndpointSettings {
    val config: Flow<SpeechEndpointConfig>
    suspend fun current(): SpeechEndpointConfig
    /**
     * Saves [config] as the one record. [keyTyped] is true when the key in it was typed by the reader in this edit; a key that was not typed
     * and equals the stored one is kept only while the origin is the stored origin, never carried to another host, scheme or port.
     */
    suspend fun save(config: SpeechEndpointConfig, keyTyped: Boolean = false)
    suspend fun clear()

    /** Whether the reader accepted, on this device, that the book's text goes to [origin] ([SpeechEndpointConfig.origin]: scheme, host and port). */
    fun noticeAccepted(origin: String): Flow<Boolean>
    suspend fun isNoticeAccepted(origin: String): Boolean
    suspend fun acceptNotice(origin: String)
}

/** A server's answer made safe to store and play. */
object SpeechWav {
    /** A canonical 16-bit PCM WAV, or null for unsupported or empty audio. May repair the header of the caller-owned [bytes] in place. */
    fun normalize(bytes: ByteArray): ByteArray? {
        if (bytes.size < 12 || !bytes.hasTag(0, "RIFF") || !bytes.hasTag(8, "WAVE")) return null
        var channels = 0
        var rate = 0L
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val size = bytes.u32(pos + 4)
            val body = pos + 8
            if (bytes.hasTag(pos, "fmt ")) {
                if (size < 16 || body + 16 > bytes.size) return null
                if (bytes.u16(body) != 1 || bytes.u16(body + 14) != 16) return null // PCM, 16 bit
                channels = bytes.u16(body + 2)
                rate = bytes.u32(body + 4)
                if (channels !in 1..2 || rate !in 4_000..192_000) return null
            } else if (bytes.hasTag(pos, "data")) {
                if (channels == 0) return null // the audio came before its format
                val frame = channels * 2
                val room = (bytes.size - body).toLong()
                // A streamed file declares 0 or 0xFFFFFFFF: the audio is what arrived.
                var length = if (size == 0L || size > room) room else size
                length -= length % frame
                if (length <= 0) return null
                val pcmSize = length.toInt()
                val out = if (body == WAV_HEADER_SIZE && length == room) {
                    bytes
                } else {
                    ByteArray(WAV_HEADER_SIZE + pcmSize).also { normalized ->
                        bytes.copyInto(normalized, WAV_HEADER_SIZE, body, body + pcmSize)
                    }
                }
                writeHeader(out, channels, rate.toInt(), pcmSize)
                return out
            }
            if (size > bytes.size - body) return null
            pos = (body + size + (size and 1)).toInt()
        }
        return null
    }

    private const val WAV_HEADER_SIZE = 44

    private fun writeHeader(out: ByteArray, channels: Int, rate: Int, length: Int) {
        val frameSize = channels * 2
        out.writeTag(0, "RIFF")
        out.writeLe(4, WAV_HEADER_SIZE - 8 + length, 4)
        out.writeTag(8, "WAVEfmt ")
        out.writeLe(16, 16, 4)
        out.writeLe(20, 1, 2)
        out.writeLe(22, channels, 2)
        out.writeLe(24, rate, 4)
        out.writeLe(28, rate * frameSize, 4)
        out.writeLe(32, frameSize, 2)
        out.writeLe(34, 16, 2)
        out.writeTag(36, "data")
        out.writeLe(40, length, 4)
    }

    private fun ByteArray.writeTag(at: Int, tag: String) {
        for (index in tag.indices) this[at + index] = tag[index].code.toByte()
    }

    private fun ByteArray.writeLe(at: Int, value: Int, count: Int) {
        for (index in 0 until count) this[at + index] = (value ushr (8 * index)).toByte()
    }

    private fun ByteArray.hasTag(at: Int, tag: String) = at + 4 <= size && (0 until 4).all { this[at + it] == tag[it].code.toByte() }
    private fun ByteArray.u16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
    private fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
}
