package com.retro99.base.file

/**
 * An audio file's format from its first bytes. [extension] names Storyteller uploads (it tells
 * audio by the name) and [mimeType] is what iPhone's player needs for an extensionless track.
 */
enum class AudioFormat(val extension: String, val mimeType: String) {
    MP3("mp3", "audio/mpeg"),
    M4B("m4b", "audio/mp4"),
    OGG("ogg", "audio/ogg"),
    FLAC("flac", "audio/flac"),
    WAV("wav", "audio/wav"),
    ;

    companion object {
        /** The format [head] shows (ID3 or an MPEG frame sync, ftyp, OggS, fLaC, RIFF), or null. */
        fun detect(head: ByteArray): AudioFormat? {
            fun at(offset: Int, text: String) = head.size >= offset + text.length &&
                text.indices.all { i -> head[offset + i] == text[i].code.toByte() }
            return when {
                at(4, "ftyp") -> M4B
                at(0, "ID3") || (head.size >= 2 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0) -> MP3
                at(0, "OggS") -> OGG
                at(0, "fLaC") -> FLAC
                at(0, "RIFF") -> WAV
                else -> null
            }
        }
    }
}
