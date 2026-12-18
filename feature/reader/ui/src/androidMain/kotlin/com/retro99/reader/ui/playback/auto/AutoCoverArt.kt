package com.retro99.reader.ui.playback.auto

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.FileProvider
import com.retro99.reader.ui.playback.loadMediaArtwork
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString

/** Car browsers get read grants to individual images. The server address and credentials stay with Coil. */
internal class AutoCoverArt(private val context: Context) {
    suspend fun uri(coverUrl: String?): Uri? = withContext(Dispatchers.IO) {
        try {
            coverFile(coverUrl)?.let { file ->
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
        } catch (_: IOException) {
            Log.w("ParrotAuto", "Cover file unavailable")
            null
        } catch (_: IllegalArgumentException) {
            Log.w("ParrotAuto", "Cover cannot be shared")
            null
        } catch (_: SecurityException) {
            Log.w("ParrotAuto", "Cover could not be read")
            null
        }
    }

    internal suspend fun coverFile(coverUrl: String?): File? {
        val jpeg = loadMediaArtwork(context, coverUrl, "ParrotAuto") ?: return null
        return cacheThumbnail(jpeg)
    }

    // Content-derived names keep an old controller grant from ever exposing a replacement cover.
    @Synchronized
    private fun cacheThumbnail(jpeg: ByteArray): File {
        val directory = File(context.cacheDir, "auto-covers")
        val file = File(directory, "${jpeg.toByteString().sha256().hex()}.jpg")
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val target = AtomicFile(file)
        val out = target.startWrite()
        try {
            out.write(jpeg)
            target.finishWrite(out)
        } catch (e: IOException) {
            target.failWrite(out)
            throw e
        }
        var total = file.length()
        val older = directory.listFiles().orEmpty().filter { it != file && it.extension == "jpg" }
        for (entry in older.sortedByDescending { it.lastModified() }) {
            total += entry.length()
            if (total > 32L * 1024 * 1024) entry.delete()
        }
        return file
    }
}
