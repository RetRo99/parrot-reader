@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.onnxruntime.ORT_ENABLE_ALL
import com.retro99.onnxruntime.ONNXTensorElementDataType
import com.retro99.onnxruntime.ORT_API_VERSION
import com.retro99.onnxruntime.OrtAllocator
import com.retro99.onnxruntime.OrtArenaAllocator
import com.retro99.onnxruntime.OrtApi
import cnames.structs.OrtEnv
import com.retro99.onnxruntime.OrtGetApiBase
import com.retro99.onnxruntime.OrtLoggingLevel
import com.retro99.onnxruntime.OrtMemTypeDefault
import cnames.structs.OrtMemoryInfo
import cnames.structs.OrtModelMetadata
import cnames.structs.OrtRunOptions
import cnames.structs.OrtSession
import cnames.structs.OrtSessionOptions
import cnames.structs.OrtStatus
import cnames.structs.OrtTensorTypeAndShapeInfo
import cnames.structs.OrtValue
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.Pinned
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pin
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toCValues
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSLock
import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCompatibilityMapping
import platform.posix.memcpy

actual fun openOnnxSession(modelPath: String, numThreads: Int): OnnxSession =
    OrtCOnnxSession(modelPath, numThreads)

@Suppress("CAST_NEVER_SUCCEEDS")
internal actual fun nfkd(text: String): String = (text as NSString).decomposedStringWithCompatibilityMapping

/** onnxruntime's C API table, from the statically linked xcframework (iosApp/Frameworks). */
private val ort: OrtApi by lazy {
    val base = OrtGetApiBase() ?: error("onnxruntime: no API base")
    base.pointed.GetApi!!(ORT_API_VERSION.toUInt())?.pointed
        ?: error("onnxruntime: API version $ORT_API_VERSION not available")
}

/** One environment per process, as onnxruntime wants; sessions share it. */
private val ortEnv: CPointer<OrtEnv> by lazy {
    memScoped {
        val out = alloc<CPointerVar<OrtEnv>>()
        check(ort.CreateEnv!!(OrtLoggingLevel.ORT_LOGGING_LEVEL_WARNING, "parrot".cstr.ptr, out.ptr))
        out.value!!
    }
}

private val ortAllocator: CPointer<OrtAllocator> by lazy {
    memScoped {
        val out = alloc<CPointerVar<OrtAllocator>>()
        check(ort.GetAllocatorWithDefaultOptions!!(out.ptr))
        out.value!!
    }
}

/** Throws the onnxruntime error a call returned, freeing its status. */
private fun check(status: CPointer<OrtStatus>?) {
    if (status == null) return
    val message = ort.GetErrorMessage!!(status)?.toKString()
    ort.ReleaseStatus!!(status)
    throw IllegalStateException("onnxruntime: $message")
}

/** A string onnxruntime allocated with the default allocator, freed after reading. */
private fun takeString(pointer: CPointer<ByteVar>?): String {
    val text = pointer?.toKString().orEmpty()
    if (pointer != null) check(ort.AllocatorFree!!(ortAllocator, pointer))
    return text
}

internal fun <T> withVoiceOnnxOptions(numThreads: Int, use: (CPointer<OrtSessionOptions>) -> T): T = memScoped {
    val options = alloc<CPointerVar<OrtSessionOptions>>()
    check(ort.CreateSessionOptions!!(options.ptr))
    val live = options.value!!
    try {
        check(ort.SetIntraOpNumThreads!!(live, numThreads))
        check(ort.SetSessionGraphOptimizationLevel!!(live, ORT_ENABLE_ALL))
        // Keep spinning within inference so threads wake quickly for each operator.
        check(ort.AddSessionConfigEntry!!(live, "session.force_spinning_stop".cstr.ptr, "1".cstr.ptr))
        use(live)
    } finally {
        ort.ReleaseSessionOptions!!(live)
    }
}

/**
 * onnxruntime's C API through cinterop, the iPhone twin of Android's Java `OrtOnnxSession`:
 * positional inputs in the model's order, the first output back as floats.
 */
private class OrtCOnnxSession(modelPath: String, numThreads: Int) : OnnxSession {

    private var session: CPointer<OrtSession>? = createSession(modelPath, numThreads)
    private val runLock = NSLock()
    private var running: CPointer<OrtRunOptions>? = null
    private val inputNames: List<String>
    private val outputName: String
    override val metadata: Map<String, String>

    init {
        try {
            inputNames = List(count { ort.SessionGetInputCount!!(live(), it) }) { i ->
                name { ort.SessionGetInputName!!(live(), i.toULong(), ortAllocator, it) }
            }
            outputName = name { ort.SessionGetOutputName!!(live(), 0u, ortAllocator, it) }
            metadata = readMetadata()
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    private fun live(): CPointer<OrtSession> = session ?: error("onnxruntime session closed")

    override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats = memScoped {
        val memoryInfo = alloc<CPointerVar<OrtMemoryInfo>>()
        check(ort.CreateCpuMemoryInfo!!(OrtArenaAllocator, OrtMemTypeDefault, memoryInfo.ptr))
        val values = allocArray<CPointerVar<OrtValue>>(inputs.size) { value = null }
        val pins = mutableListOf<Pinned<*>>()
        try {
            inputs.forEachIndexed { i, input -> createTensor(input, memoryInfo.value, pins, (values + i)!!) }
            val names = allocArrayOf(inputNames.map { it.cstr.ptr })
            val outputNames = allocArrayOf(outputName.cstr.ptr)
            val output = alloc<CPointerVar<OrtValue>>().apply { value = null }
            val options = alloc<CPointerVar<OrtRunOptions>>()
            check(ort.CreateRunOptions!!(options.ptr))
            runLock.locked { running = options.value }
            try {
                check(ort.Run!!(live(), options.value, names, values, inputs.size.toULong(), outputNames, 1u, output.ptr))
                readFloats(output.value!!)
            } finally {
                runLock.locked { running = null }
                ort.ReleaseRunOptions!!(options.value)
                output.value?.let { ort.ReleaseValue!!(it) }
            }
        } finally {
            for (i in inputs.indices) values[i]?.let { ort.ReleaseValue!!(it) }
            pins.forEach { it.unpin() }
            ort.ReleaseMemoryInfo!!(memoryInfo.value)
        }
    }

    override fun terminate() {
        runLock.locked { running?.let { check(ort.RunOptionsSetTerminate!!(it)) } }
    }

    override fun close() {
        session?.let { ort.ReleaseSession!!(it) }
        session = null
    }

    private fun MemScope.createTensor(
        input: OnnxTensorData,
        memoryInfo: CPointer<OrtMemoryInfo>?,
        pins: MutableList<Pinned<*>>,
        out: CPointer<CPointerVar<OrtValue>>,
    ) {
        // onnxruntime reads the Kotlin array in place, so it stays pinned until the run ends.
        val (address, bytes, type) = when (input) {
            is OnnxTensorData.Floats -> input.data.pin().also { pins += it }.let {
                Triple(it.addressOf(0), input.data.size * 4, ONNXTensorElementDataType.ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT)
            }
            is OnnxTensorData.Longs -> input.data.pin().also { pins += it }.let {
                Triple(it.addressOf(0), input.data.size * 8, ONNXTensorElementDataType.ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64)
            }
        }
        check(
            ort.CreateTensorWithDataAsOrtValue!!(
                memoryInfo, address, bytes.toULong(), input.shape.toCValues().getPointer(this),
                input.shape.size.toULong(), type, out,
            ),
        )
    }

    private fun readFloats(value: CPointer<OrtValue>): OnnxTensorData.Floats = memScoped {
        val info = alloc<CPointerVar<OrtTensorTypeAndShapeInfo>>()
        check(ort.GetTensorTypeAndShape!!(value, info.ptr))
        try {
            val rank = count { ort.GetDimensionsCount!!(info.value, it) }
            val dims = allocArray<LongVar>(rank)
            check(ort.GetDimensions!!(info.value, dims, rank.toULong()))
            val elements = count { ort.GetTensorShapeElementCount!!(info.value, it) }
            val data = alloc<COpaquePointerVar>()
            check(ort.GetTensorMutableData!!(value, data.ptr))
            val floats = FloatArray(elements)
            if (elements > 0) floats.usePinned { memcpy(it.addressOf(0), data.value, (elements * 4).toULong()) }
            OnnxTensorData.Floats(floats, LongArray(rank) { i -> dims[i] })
        } finally {
            ort.ReleaseTensorTypeAndShapeInfo!!(info.value)
        }
    }

    private fun readMetadata(): Map<String, String> = memScoped {
        val meta = alloc<CPointerVar<OrtModelMetadata>>()
        check(ort.SessionGetModelMetadata!!(live(), meta.ptr))
        try {
            val keys = alloc<CPointerVar<CPointerVar<ByteVar>>>()
            val keyCount = alloc<LongVar>()
            check(ort.ModelMetadataGetCustomMetadataMapKeys!!(meta.value, ortAllocator, keys.ptr, keyCount.ptr))
            val names = List(keyCount.value.toInt()) { i -> takeString(keys.value!![i]) }
            keys.value?.let { check(ort.AllocatorFree!!(ortAllocator, it)) }
            names.associateWith { key ->
                name { ort.ModelMetadataLookupCustomMetadataMap!!(meta.value, ortAllocator, key.cstr.ptr, it) }
            }
        } finally {
            ort.ReleaseModelMetadata!!(meta.value)
        }
    }

    private companion object {
        fun createSession(modelPath: String, numThreads: Int): CPointer<OrtSession> = withVoiceOnnxOptions(numThreads) { options ->
            memScoped {
                val out = alloc<CPointerVar<OrtSession>>()
                check(ort.CreateSession!!(ortEnv, modelPath.cstr.ptr, options, out.ptr))
                out.value!!
            }
        }

        /** A size_t the call writes. */
        inline fun count(call: (CPointer<ULongVar>) -> CPointer<OrtStatus>?): Int = memScoped {
            val out = alloc<ULongVar>()
            check(call(out.ptr))
            out.value.toInt()
        }

        /** A string the call allocates. */
        inline fun name(call: (CPointer<CPointerVar<ByteVar>>) -> CPointer<OrtStatus>?): String = memScoped {
            val out = alloc<CPointerVar<ByteVar>>()
            check(call(out.ptr))
            takeString(out.value)
        }
    }
}
