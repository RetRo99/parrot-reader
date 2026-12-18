package com.retro99.web.shims

import okio.Buffer
import okio.FileHandle
import okio.FileMetadata
import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Sink
import okio.Source
import okio.Timeout

// shortcut: a browser has no file system, so pack files (the dictionary) live in the page's memory
// and are gone on reload; shared code then reads the bundled dictionary again. Move to browser
// storage (OPFS) when downloaded packs must survive a reload.
object BrowserFileSystem : FileSystem() {
    private val files = mutableMapOf<Path, ByteArray>()
    private val folders = mutableSetOf<Path>()
    // Files whose bytes now live elsewhere (handOver): only the size stays, reading them fails.
    private val handedOver = mutableMapOf<Path, Long>()

    /** Gives [file]'s bytes to [use] without a copy, then forgets them and keeps only the size. */
    fun <T> handOver(file: Path, use: (ByteArray) -> T): T =
        use(bytes(file)).also { handedOver[file] = files.remove(file)!!.size.toLong() }

    private fun bytes(file: Path) = files[file] ?: throw FileNotFoundException("No such file: $file")

    override fun canonicalize(path: Path): Path = path.also { metadataOrNull(it) ?: throw FileNotFoundException("No such file: $it") }
    override fun metadataOrNull(path: Path): FileMetadata? = when {
        path in files -> FileMetadata(isRegularFile = true, size = files.getValue(path).size.toLong())
        path in handedOver -> FileMetadata(isRegularFile = true, size = handedOver.getValue(path))
        path in folders || path.isRoot -> FileMetadata(isDirectory = true)
        else -> null
    }
    override fun list(dir: Path): List<Path> = listOrNull(dir) ?: throw FileNotFoundException("No such folder: $dir")
    override fun listOrNull(dir: Path): List<Path>? =
        if (metadataOrNull(dir)?.isDirectory == true) (files.keys + handedOver.keys + folders).filter { it.parent == dir }.sorted() else null
    override fun openReadOnly(file: Path): FileHandle = throw IOException("No file handles in the browser")
    // UnsupportedOperationException, not IOException: TtsPreparedStore's file sync (syncFileOn) reads it as "nothing to flush here".
    override fun openReadWrite(file: Path, mustCreate: Boolean, mustExist: Boolean): FileHandle = throw UnsupportedOperationException("No file handles in the browser")
    override fun source(file: Path): Source = Buffer().write(bytes(file))
    override fun sink(file: Path, mustCreate: Boolean): Sink {
        if (mustCreate && file in files) throw IOException("$file already exists")
        return sinkOnto(file, Buffer())
    }
    override fun appendingSink(file: Path, mustExist: Boolean): Sink =
        sinkOnto(file, Buffer().apply { (if (mustExist) bytes(file) else files[file])?.let { write(it) } })
    // The file appears when the sink is closed, whole.
    private fun sinkOnto(file: Path, buffer: Buffer) = object : Sink {
        override fun write(source: Buffer, byteCount: Long) = buffer.write(source, byteCount)
        override fun flush() = Unit
        override fun timeout() = Timeout.NONE
        override fun close() { files[file] = buffer.readByteArray(); handedOver -= file }
    }
    override fun createDirectory(dir: Path, mustCreate: Boolean) {
        if (mustCreate && dir in folders) throw IOException("$dir already exists")
        folders += dir
    }
    override fun atomicMove(source: Path, target: Path) {
        files[target] = files.remove(source) ?: throw FileNotFoundException("No such file: $source")
    }
    override fun delete(path: Path, mustExist: Boolean) {
        if (files.remove(path) == null && handedOver.remove(path) == null && !folders.remove(path) && mustExist) throw FileNotFoundException("No such file: $path")
    }
    override fun createSymlink(source: Path, target: Path) = throw IOException("No links in the browser")
}
