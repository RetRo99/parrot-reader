package com.retro99.reader.ui.tts

import com.retro99.reader.ui.reader.OwnVoiceFailure
import okio.FileSystem
import okio.HashingSink
import okio.IOException
import okio.Path
import okio.blackholeSink
import okio.buffer
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream

/** The six models and two small tables the Pocket TTS bundle needs; the archive also carries real people's test clips, never unpacked. */
internal val OWN_VOICE_MODEL_FILES = listOf(
    "lm_flow.int8.onnx", "lm_main.int8.onnx", "encoder.onnx", "decoder.int8.onnx",
    "text_conditioner.onnx", "vocab.json", "token_scores.json",
)

/**
 * Where the model comes from: the sherpa-onnx release the spike measured (CC-BY-4.0 weights, a third-party ONNX export of
 * Kyutai's Pocket TTS). Moving it to the owner's `RetRo99/tts-models` release means changing this constant and the two below.
 */
internal const val OWN_VOICE_MODEL_URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-pocket-tts-int8-2026-01-26.tar.bz2"
internal const val OWN_VOICE_MODEL_SHA256 = "f4da7c7bd465f7b91e89191487fe90504396a51d6f0bcf94d0787633e2657293"
internal const val OWN_VOICE_MODEL_ARCHIVE_BYTES = 98_337_865L

/** Unpacked size, for the free-space check (about 198 MB). */
internal const val OWN_VOICE_MODEL_UNPACKED_BYTES = 198_000_000L

/** Unpacks the wanted files of [archive] into [target] (made whole or not at all). Throws an IOException when the archive is wrong. */
internal fun installOwnVoiceArchive(fs: FileSystem, archive: Path, target: Path, wanted: List<String> = OWN_VOICE_MODEL_FILES) {
    val parent = checkNotNull(target.parent)
    val staging = parent / (target.name + ".staging")
    val old = parent / (target.name + ".old")
    fs.deleteRecursively(staging, mustExist = false)
    fs.deleteRecursively(old, mustExist = false)
    fs.createDirectories(staging)
    try {
        val seen = mutableSetOf<String>()
        try {
            TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(fs.source(archive).buffer().inputStream()))).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (!entry.isFile) continue
                    val parts = entry.name.split('/').filter { it.isNotEmpty() && it != "." }
                    if (parts.any { it == ".." }) throw IOException("The model archive has an unsafe path")
                    // Only files in the bundle's own folder: its test_wavs/ (real people's voices) are not ours to keep.
                    val name = parts.lastOrNull() ?: continue
                    if (parts.size > 2 || name !in wanted || !seen.add(name)) continue
                    fs.write(staging / name) { outputStream().use { out -> tar.copyTo(out) } }
                }
            }
        } catch (error: IOException) {
            throw error
        } catch (error: RuntimeException) {
            throw IOException("The model archive could not be read", error)
        }
        val missing = wanted - seen
        if (missing.isNotEmpty()) throw IOException("The model archive lacks ${missing.joinToString()}")
        // The completion marker is written last, inside the staging folder, so it moves into place with the files:
        // a folder without it (an interrupted unpack, files copied in by hand) is not an installed model.
        writeMarker(fs, staging, wanted)
        if (fs.exists(target)) fs.atomicMove(target, old)
        try {
            fs.atomicMove(staging, target)
        } catch (error: IOException) {
            if (fs.exists(old)) fs.atomicMove(old, target)
            throw error
        }
        fs.deleteRecursively(old, mustExist = false)
    } finally {
        fs.deleteRecursively(staging, mustExist = false)
    }
}


private const val MARKER = "installed.txt"

private fun sha256Of(fs: FileSystem, file: Path): String {
    val hashing = HashingSink.sha256(blackholeSink())
    fs.source(file).buffer().use { it.readAll(hashing) }
    return hashing.hash.hex()
}

/** One line per file: name, size, SHA-256. */
private fun writeMarker(fs: FileSystem, directory: Path, wanted: List<String>) {
    val lines = wanted.joinToString("\n") { name -> "$name\t${fs.metadata(directory / name).size}\t${sha256Of(fs, directory / name)}" }
    fs.write(directory / MARKER) { writeUtf8(lines) }
}

private fun readMarker(fs: FileSystem, directory: Path): Map<String, Pair<Long, String>>? {
    val text = runCatching { fs.read(directory / MARKER) { readUtf8() } }.getOrNull() ?: return null
    return text.lineSequence().filter { it.isNotBlank() }.associate { line ->
        val parts = line.split('\t')
        if (parts.size != 3) return null
        val size = parts[1].toLongOrNull() ?: return null
        parts[0] to (size to parts[2])
    }
}

/**
 * Whether [directory] holds a whole, finished model install: the completion marker is there and every file has the size it
 * had when the install finished. Cheap enough for every look at the voice list; [verifyOwnVoiceModelHashes] is the full check.
 */
internal fun ownVoiceModelComplete(fs: FileSystem, directory: Path, wanted: List<String> = OWN_VOICE_MODEL_FILES): Boolean {
    val marker = readMarker(fs, directory) ?: return false
    return wanted.all { name ->
        val entry = marker[name] ?: return false
        runCatching { fs.metadata(directory / name).size == entry.first }.getOrDefault(false)
    }
}

/** Hashes every model file against the marker written at install: the check made before the engine loads them. */
internal fun verifyOwnVoiceModelHashes(fs: FileSystem, directory: Path, wanted: List<String> = OWN_VOICE_MODEL_FILES): Boolean {
    if (!ownVoiceModelComplete(fs, directory, wanted)) return false
    val marker = readMarker(fs, directory) ?: return false
    return wanted.all { name -> runCatching { sha256Of(fs, directory / name) == marker[name]?.second }.getOrDefault(false) }
}

/** The message words a full disk leaves in an exception (Linux, Android and okio spell it differently). */
private val FULL_DISK = listOf("no space left", "enospc", "disk quota", "not enough space")

/** What a failed install means for the person: no space on the phone, a damaged download, or the network. */
internal fun classifyOwnVoiceInstallFailure(error: Throwable): OwnVoiceFailure {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    if (chain.any { cause -> cause.message?.lowercase()?.let { message -> FULL_DISK.any { it in message } } == true }) return OwnVoiceFailure.NoSpace
    val corrupt = error.message?.contains("verification", ignoreCase = true) == true || error is IOException && error.message?.contains("archive") == true
    return if (corrupt) OwnVoiceFailure.Corrupt else OwnVoiceFailure.Network
}

/** Removes what a failed or cancelled install leaves behind: the download and the staging folder; the replaced copy only once the model is whole again. */
internal fun discardPartialOwnVoiceInstall(fs: FileSystem, archive: Path, target: Path) {
    val parent = target.parent ?: return
    val staging = parent / (target.name + ".staging")
    val old = parent / (target.name + ".old")
    fs.delete(archive, mustExist = false)
    fs.deleteRecursively(staging, mustExist = false)
    if (!fs.exists(target) && fs.exists(old)) fs.atomicMove(old, target)
    if (ownVoiceModelComplete(fs, target)) fs.deleteRecursively(old, mustExist = false)
}
