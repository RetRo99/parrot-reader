@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.settings.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.TextUnit
import com.retro99.base.ui.compose.toCss
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

// The bytes of the file the reader gives a page for this family (reader-fit.mjs): one of ours or
// one the reader added. Null for a family that comes from no file.
private fun jsFontBytes(family: String): Promise<JsAny?> = js("globalThis.parrotReaderFit.fontBytes(family)")
private fun jsLength(bytes: JsAny): Int = js("bytes.length")
// The browser's drawing of a label in a family (reader-fit.mjs): { data (RGBA), width, height }.
private fun jsDrawLabel(text: String, family: String, px: Double, color: String): JsAny =
    js("globalThis.parrotReaderFit.drawLabel(text, family, px, color)")
private fun jsWidth(label: JsAny): Int = js("label.width")
private fun jsHeight(label: JsAny): Int = js("label.height")
private fun jsData(label: JsAny): JsAny = js("label.data")
private fun jsCopyToWasm(memory: JsAny, bytes: JsAny, size: Int, address: Int) { js("new Int8Array(memory.buffer, address, size).set(bytes)") }

// One copy into the wasm memory, then read from there: a call per byte is far too slow.
private fun JsAny.toByteArray(): ByteArray {
    val size = jsLength(this)
    if (size == 0) return ByteArray(0)
    return withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(size)
        jsCopyToWasm(wasmMemory, this, size, memory.address.toInt())
        ByteArray(size) { i -> (memory + i).loadByte() }
    }
}

private val made = mutableMapOf<String, FontFamily?>() // family -> its face; null when it has no file

/**
 * Web: each chip in the face the reader gives the page, made from the same file's bytes, as
 * Android does from its assets. The generic family shows until the bytes have arrived.
 */
@Composable
actual fun FontFamilyUiModel.toPreviewFontFamily(): FontFamily {
    val family = cssValue
    val face = produceState(made[family], family) {
        if (family in made) return@produceState
        val bytes = runCatching { jsFontBytes(family).await<JsAny?>() }.getOrNull()
        made[family] = bytes?.let { FontFamily(Font(identity = family, data = it.toByteArray())) }
        value = made[family]
    }.value
    return face ?: genericFontFamily()
}

// As Android: the face only at normal weight (the files are single weights) or for an added font.
@Composable
actual fun FontFamilyUiModel.toWeightedPreviewFontFamily(fontWeight: Double): FontFamily =
    if (fontWeight == 1.0 || previewFilePath != null) toPreviewFontFamily() else genericFontFamily()

private fun FontFamilyUiModel.genericFontFamily(): FontFamily = when (cssValue) {
    FontFamilyUiModel.SERIF.cssValue, "Literata", "Merriweather", "Source Serif 4", "Noto Serif" -> FontFamily.Serif
    FontFamilyUiModel.MONOSPACE.cssValue, FontFamilyUiModel.IA_WRITER_DUOSPACE.cssValue -> FontFamily.Monospace
    FontFamilyUiModel.CURSIVE.cssValue -> FontFamily.Cursive
    else -> FontFamily.SansSerif
}

// The families the reader page leaves to the browser (Times, Helvetica, Apple Chancery on a Mac):
// no file of them reaches the page, so the browser draws these chips' names.
private val browserFamilies = listOf(
    FontFamilyUiModel.SERIF, FontFamilyUiModel.SANS_SERIF, FontFamilyUiModel.CURSIVE,
    FontFamilyUiModel.FANTASY, FontFamilyUiModel.MONOSPACE,
).map { it.cssValue }

@Composable
actual fun FontFamilyUiModel.browserDrawnLabel(text: String, fontSize: TextUnit, color: Color): ImageBitmap? {
    // The name is empty until the strings have loaded; skia aborts on that blank 1-pixel label.
    if (cssValue !in browserFamilies || text.isEmpty()) return null
    val px = with(LocalDensity.current) { fontSize.toPx() }
    return remember(cssValue, text, px, color) {
        runCatching {
            val label = jsDrawLabel(text, cssValue, px.toDouble(), color.toCss())
            val (width, height) = jsWidth(label) to jsHeight(label)
            val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
            Image.makeRaster(info, jsData(label).toByteArray(), width * 4).toComposeImageBitmap()
        }.getOrNull()
    }
}
