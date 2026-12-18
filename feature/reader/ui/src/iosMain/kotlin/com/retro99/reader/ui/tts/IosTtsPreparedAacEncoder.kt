@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.use
import platform.AVFAudio.AVAudioFile
import platform.AudioToolbox.AudioConverterRefVar
import platform.AudioToolbox.AudioConverterSetProperty
import platform.AudioToolbox.AudioFileIDVar
import platform.AudioToolbox.AudioFileSetProperty
import platform.AudioToolbox.kAudioCodecBitRateControlMode_Constant
import platform.AudioToolbox.kAudioCodecPropertyBitRateControlMode
import platform.AudioToolbox.kAudioFilePropertyReserveDuration
import platform.AudioToolbox.kExtAudioFileProperty_AudioFile
import platform.AudioToolbox.ExtAudioFileCreateWithURL
import platform.AudioToolbox.ExtAudioFileDispose
import platform.AudioToolbox.ExtAudioFileGetProperty
import platform.AudioToolbox.ExtAudioFileRefVar
import platform.AudioToolbox.ExtAudioFileSetProperty
import platform.AudioToolbox.ExtAudioFileWrite
import platform.AudioToolbox.kAudioConverterEncodeBitRate
import platform.AudioToolbox.kAudioFileFlags_EraseFile
import platform.AudioToolbox.kAudioFileM4AType
import platform.AudioToolbox.kExtAudioFileProperty_AudioConverter
import platform.AudioToolbox.kExtAudioFileProperty_ClientDataFormat
import platform.AudioToolbox.kExtAudioFileProperty_ConverterConfig
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.kAudioFormatFlagIsPacked
import platform.CoreAudioTypes.kAudioFormatFlagIsSignedInteger
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.CoreAudioTypes.kMPEG4Object_AAC_LC
import platform.CoreFoundation.CFPropertyListRefVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFURLRef
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSURL
import org.koin.core.annotation.Single

/**
 * iPhone twin of `AndroidTtsPreparedAacEncoder`: AAC-LC, mono, 48 kbit/s, the voice's sample
 * rate, in an `.m4a`. ExtAudioFile rather than AVAudioFile because the core hands us a `.part`
 * staging file and AVAudioFile picks the container from the extension; ExtAudioFile takes it
 * explicitly. R16 binds it in Koin.
 */
@Single(binds = [TtsPreparedAudioEncoder::class])
class IosTtsPreparedAacEncoder : TtsPreparedAudioEncoder {
    private val core = TtsPreparedAudioEncoderCore { wav, pcm, staging -> encodeAac(wav, pcm, staging) }

    override suspend fun encode(wav: Path, output: Path): PreparedAudioEncoding =
        withContext(Dispatchers.IO) { core.encode(wav, output) }
}

private const val BIT_RATE = 48_000u
private const val CHUNK_FRAMES = 4_096

private suspend fun encodeAac(wav: Path, pcm: PreparedPcmWav, staging: Path): Long {
    val url = NSURL.fileURLWithPath(staging.toString())
    memScoped {
        val aac = alloc<AudioStreamBasicDescription>().apply {
            mSampleRate = pcm.sampleRate.toDouble()
            mFormatID = kAudioFormatMPEG4AAC
            mFormatFlags = kMPEG4Object_AAC_LC.convert()
            mChannelsPerFrame = 1u
            mFramesPerPacket = 1_024u
        }
        val client = alloc<AudioStreamBasicDescription>().apply {
            mSampleRate = pcm.sampleRate.toDouble()
            mFormatID = kAudioFormatLinearPCM
            mFormatFlags = kAudioFormatFlagIsSignedInteger or kAudioFormatFlagIsPacked
            mBitsPerChannel = 16u
            mChannelsPerFrame = 1u
            mBytesPerFrame = 2u
            mFramesPerPacket = 1u
            mBytesPerPacket = 2u
        }
        val file = alloc<ExtAudioFileRefVar>()
        val cfUrl = CFBridgingRetain(url) as CFURLRef
        try {
            check(ExtAudioFileCreateWithURL(cfUrl, kAudioFileM4AType, aac.ptr, null, kAudioFileFlags_EraseFile, file.ptr) == 0)
        } finally {
            CFRelease(cfUrl)
        }
        try {
            // Without this the M4A writer reserves about 30 KB of header space, more than a sentence's audio.
            val audioFile = alloc<AudioFileIDVar>()
            val idSize = alloc<UIntVar>().apply { value = sizeOf<AudioFileIDVar>().convert() }
            check(ExtAudioFileGetProperty(file.value, kExtAudioFileProperty_AudioFile, idSize.ptr, audioFile.ptr) == 0)
            val seconds = alloc<DoubleVar>().apply { value = pcm.durationMs / 1_000.0 }
            check(AudioFileSetProperty(audioFile.value, kAudioFilePropertyReserveDuration, sizeOf<DoubleVar>().convert(), seconds.ptr) == 0)
            check(ExtAudioFileSetProperty(file.value, kExtAudioFileProperty_ClientDataFormat, sizeOf<AudioStreamBasicDescription>().convert(), client.ptr) == 0)
            val converter = alloc<AudioConverterRefVar>()
            val size = alloc<UIntVar>().apply { value = sizeOf<AudioConverterRefVar>().convert() }
            check(ExtAudioFileGetProperty(file.value, kExtAudioFileProperty_AudioConverter, size.ptr, converter.ptr) == 0)
            // Constant bit rate, as MediaCodec does by default: 48 kbit/s whatever the content.
            val mode = alloc<UIntVar>().apply { value = kAudioCodecBitRateControlMode_Constant.convert() }
            check(AudioConverterSetProperty(converter.value, kAudioCodecPropertyBitRateControlMode, sizeOf<UIntVar>().convert(), mode.ptr) == 0)
            val bitRate = alloc<UIntVar>().apply { value = BIT_RATE }
            check(AudioConverterSetProperty(converter.value, kAudioConverterEncodeBitRate, sizeOf<UIntVar>().convert(), bitRate.ptr) == 0)
            // A null config makes ExtAudioFile pick up the converter change.
            val config = alloc<CFPropertyListRefVar>()
            check(ExtAudioFileSetProperty(file.value, kExtAudioFileProperty_ConverterConfig, sizeOf<CFPropertyListRefVar>().convert(), config.ptr) == 0)

            val bytes = ByteArray(CHUNK_FRAMES * 2)
            val list = alloc<AudioBufferList>()
            FileSystem.SYSTEM.openReadOnly(wav).use { source ->
                var offset = 0L
                while (offset < pcm.dataBytes) {
                    currentCoroutineContext().ensureActive()
                    val want = minOf(bytes.size.toLong(), pcm.dataBytes - offset).toInt()
                    var read = 0
                    while (read < want) {
                        val n = source.read(pcm.dataOffset + offset + read, bytes, read, want - read)
                        check(n > 0) { "WAV ended early" }
                        read += n
                    }
                    bytes.usePinned { pinned ->
                        list.mNumberBuffers = 1u
                        list.mBuffers[0].mNumberChannels = 1u
                        list.mBuffers[0].mDataByteSize = read.convert()
                        list.mBuffers[0].mData = pinned.addressOf(0)
                        check(ExtAudioFileWrite(file.value, (read / 2).convert(), list.ptr) == 0)
                    }
                    offset += read
                }
            }
        } finally {
            ExtAudioFileDispose(file.value)
        }
    }
    // Never substitute the WAV duration: the format gate needs the actual container duration.
    val written = AVAudioFile(forReading = url, error = null)
    checkNotNull(written)
    check(written.fileFormat.channelCount == 1u)
    return written.length * 1_000 / written.fileFormat.sampleRate.toLong()
}
