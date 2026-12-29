@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.onnxruntime.ORT_API_VERSION
import com.retro99.onnxruntime.OrtGetApiBase
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

class IosOnnxSessionOptionsTest {
    @Test
    fun `voice workers stop spinning after an inference`() = memScoped {
        val api = OrtGetApiBase()!!.pointed.GetApi!!(ORT_API_VERSION.toUInt())!!.pointed
        val value = allocArray<ByteVar>(2)
        val size = alloc<ULongVar>().apply { this.value = 2u }
        withVoiceOnnxOptions(numThreads = 4) { options ->
            val error = api.GetSessionConfigEntry!!(options, "session.force_spinning_stop".cstr.ptr, value, size.ptr)
            if (error != null) {
                val message = api.GetErrorMessage!!(error)?.toKString()
                api.ReleaseStatus!!(error)
                fail(message ?: "Could not read the ONNX session option")
            }
            assertEquals("1", value.toKString())
        }
    }
}
