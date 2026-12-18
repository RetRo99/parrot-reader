package com.retro99.reader.ui.reader

import com.retro99.base.bundledReaderFonts
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The weight range each bundled reader font declares (Android's @font-face, the web reader's
 * FontFace) must be the file's own wght axis: a narrower one fakes bold, a range on a static file
 * stops bold altogether.
 */
class BundledFontWeightsTest {

    @Test
    fun androidDeclaresEachFilesWeightAxis() {
        bundledReaderFonts.forEach { font ->
            assertEquals(wghtAxis(assetPath(font.file)), font.weights, font.cssFamily)
        }
    }

    @Test
    fun webReaderServesTheSameFiles() {
        val files = Regex("""const FILES = \{(.*?)\};""", RegexOption.DOT_MATCHES_ALL)
            .find(File(webReaderFit).readText())!!.groupValues[1]
        val web = Regex(""""([^"]+)": "([^"]+)"""").findAll(files).associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals(bundledReaderFonts.associate { it.cssFamily to it.file }, web - readiumFonts)
    }

    @Test
    fun theIphoneAppShipsEveryFontFile() {
        bundledReaderFonts.forEach { font ->
            listOfNotNull(font.file, font.boldFile).forEach {
                assertEquals(true, File("../../../iosApp/iosApp/reader-fonts/$it").isFile, it)
            }
        }
    }

    @Test
    fun webReaderDeclaresTheSameWeights() {
        val script = File(webReaderFit).readText()
        val declared = Regex("""const WEIGHTS = \{(.*?)\};""", RegexOption.DOT_MATCHES_ALL)
            .find(script)!!.groupValues[1]
        val web = Regex(""""([^"]+)": "(\d+) (\d+)"""").findAll(declared)
            .associate { it.groupValues[1] to it.groupValues[2].toInt()..it.groupValues[3].toInt() }
        assertEquals(
            bundledReaderFonts.mapNotNull { font -> wghtAxis(assetPath(font.file))?.let { font.cssFamily to it } }.toMap(),
            web,
        )
        val bold = Regex("""const BOLD = \{ "([^"]+)": "([^"]+)" \};""").find(script)!!.groupValues
        assertEquals(
            bundledReaderFonts.mapNotNull { font -> font.boldFile?.let { font.cssFamily to it } },
            listOf(bold[1] to bold[2]),
        )
    }

    @Test
    fun boldFilesAreStaticBold() {
        bundledReaderFonts.mapNotNull { it.boldFile?.let(::assetPath) }.forEach { path ->
            assertEquals(null, wghtAxis(path), path)
            val data = fontData(path)
            assertEquals(700, data.getShort(table(data, "OS/2")!! + 4).toInt(), path)
        }
    }

    private fun fontData(assetPath: String) = ByteBuffer.wrap(File("src/androidMain/assets/$assetPath").readBytes())

    /** Offset of the named table, or null when the font has none. */
    private fun table(data: ByteBuffer, tag: String): Int? = (0 until data.getShort(4).toInt()).map { 12 + 16 * it }
        .firstOrNull { String(ByteArray(4) { i -> data.get(it + i) }) == tag }
        ?.let { data.getInt(it + 8) }

    /** min..max of the font's fvar wght axis, or null when the file has none. */
    private fun wghtAxis(assetPath: String): IntRange? {
        val data = fontData(assetPath)
        val fvar = table(data, "fvar") ?: return null
        val axesOffset = data.getShort(fvar + 4).toInt()
        val axisCount = data.getShort(fvar + 8).toInt()
        val axisSize = data.getShort(fvar + 10).toInt()
        return (0 until axisCount).map { fvar + axesOffset + it * axisSize }
            .firstOrNull { String(ByteArray(4) { i -> data.get(it + i) }) == "wght" }
            ?.let { (data.getInt(it + 4) shr 16)..(data.getInt(it + 12) shr 16) }
    }

    /** The web's copies of Readium's own fonts, which Readium declares on the phones. */
    private val readiumFonts = setOf("AccessibleDfA", "IA Writer Duospace", "OpenDyslexic")

    private val webReaderFit = "../../../web/app/src/wasmJsMain/resources/reader-fit.mjs"
}
