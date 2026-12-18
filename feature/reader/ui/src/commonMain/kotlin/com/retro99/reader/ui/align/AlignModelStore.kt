package com.retro99.reader.ui.align

import com.retro99.base.file.systemFileSystem
import com.retro99.packs.PackDownloader
import com.retro99.packs.PackFile
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path

/** A speech model for the pairing: its files, each with the size and sha256 it must have. */
internal class AlignModelSpec(val id: String, val version: String, val files: List<PackFile>) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

private const val CONFORMER_BASE =
    "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-ctc-en-conformer-small/resolve/808a1d9d688b060b008b4fb50817e0b1cb51e572"

/**
 * NVIDIA NeMo `stt_en_conformer_ctc_small` (CC-BY-4.0), int8, as k2-fsa's sherpa-onnx packages it. English only.
 * Attribution: docs/THIRD_PARTY_TTS.md.
 */
internal val NEMO_CONFORMER_CTC_SMALL = AlignModelSpec(
    id = "nemo-conformer-ctc-small-en",
    version = "808a1d9d",
    files = listOf(
        PackFile("model.int8.onnx", "$CONFORMER_BASE/model.int8.onnx", 46_419_854L, "66cfde4ce0b6da9e1a4352e58f0c968f87da23070cf229c81ae0d520cddad2a2"),
        PackFile("tokens.txt", "$CONFORMER_BASE/tokens.txt", 11_611L, "1adce7866285e6a4aac6208b120d5b8e4302b7cae5f2ae541c343097773fd988"),
    ),
)

class AlignModelFiles(val model: Path, val tokens: Path)

/**
 * Downloads the speech model into `<root>/<id>/<version>/`. Each file comes down to `<name>.part` with Range
 * resume and its sha256 checked ([PackDownloader]); only a verified file is moved into place, so what is in the
 * folder is whole. The model is large for a phone, so [downloadBytesNeeded] lets the screen say so first.
 */
internal class AlignModelStore(
    private val root: Path,
    client: HttpClient,
    private val freeBytes: () -> Long,
    private val spec: AlignModelSpec = NEMO_CONFORMER_CTC_SMALL,
    private val fileSystem: FileSystem = systemFileSystem,
) {
    private val downloader = PackDownloader(client, fileSystem)
    private val directory get() = root / spec.id / spec.version

    /** The files when all are installed (sizes checked; their hashes were checked as they were installed). */
    fun filesIfPresent(): AlignModelFiles? {
        if (spec.files.any { fileSystem.metadataOrNull(directory / it.path)?.size != it.size }) return null
        return AlignModelFiles(directory / spec.files[0].path, directory / spec.files[1].path)
    }

    fun availableBytes(): Long = freeBytes()

    /** Bytes still to download: nothing when installed, less when a partial download is waiting. */
    fun downloadBytesNeeded(): Long = spec.files.sumOf { file ->
        if (fileSystem.metadataOrNull(directory / file.path)?.size == file.size) 0L
        else file.size - (fileSystem.metadataOrNull(partial(file))?.size ?: 0L).coerceIn(0L, file.size)
    }

    /** Downloads what is missing and returns the files. [onProgress] gets (bytes so far, total bytes). */
    suspend fun ensure(onProgress: (Long, Long) -> Unit = { _, _ -> }): AlignModelFiles {
        filesIfPresent()?.let { return it }
        withContext(Dispatchers.IO) {
            if (freeBytes() < downloadBytesNeeded() + MARGIN_BYTES) throw NotEnoughStorage()
            fileSystem.createDirectories(directory)
            var finished = 0L
            for (file in spec.files) {
                val target = directory / file.path
                if (fileSystem.metadataOrNull(target)?.size != file.size) {
                    val partial = partial(file)
                    downloader.download(file, partial) { bytes -> onProgress(finished + bytes, spec.totalBytes) }
                    fileSystem.atomicMove(partial, target)
                }
                finished += file.size
                onProgress(finished, spec.totalBytes)
            }
        }
        return checkNotNull(filesIfPresent())
    }

    /** Removes the model and any partial download. */
    suspend fun delete() = withContext(Dispatchers.IO) {
        fileSystem.deleteRecursively(root / spec.id, mustExist = false)
    }

    private fun partial(file: PackFile) = directory / "${file.path}.part"

    private companion object {
        const val MARGIN_BYTES = 64L * 1024 * 1024
    }
}

/** The model does not fit on the phone: the pairing reports "no space" rather than a failed download. */
class NotEnoughStorage : IllegalStateException("Not enough storage. Free some space and try again.")
