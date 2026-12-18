@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.mobi.worker

import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiMetadata
import com.retro99.mobi.implementation.convertDocument

@JsFun("(a) => a.length") private external fun jsLength(a: JsAny): Int
@JsFun("(a, i) => a[i]") private external fun jsGet(a: JsAny, i: Int): Int
@JsFun("(n) => new Uint8Array(n)") private external fun jsNew(n: Int): JsAny
@JsFun("(a, i, v) => { a[i] = v }") private external fun jsSet(a: JsAny, i: Int, v: Int)

// The ready message matters: a message sent before onmessage is set would be lost.
@JsFun(
    """(convert) => {
        self.onmessage = (e) => {
            const reply = convert(e.data.bytes, e.data.name);
            self.postMessage(reply, reply.epub ? [reply.epub.buffer] : []);
        };
        self.postMessage({ ready: true });
    }""",
)
private external fun listen(convert: (JsAny, JsString) -> JsAny)

@JsFun("(metadata, epub) => ({ metadata: JSON.parse(metadata), epub })")
private external fun converted(metadata: String, epub: JsAny): JsAny

@JsFun("(failure, detail) => ({ failure, detail })")
private external fun failed(failure: String, detail: String): JsAny

private fun quoted(s: String?): String = if (s == null) "null" else buildString {
    append('"')
    for (c in s) when {
        c == '"' || c == '\\' -> append('\\').append(c)
        c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
        else -> append(c)
    }
    append('"')
}

private fun json(m: MobiMetadata) =
    """{"identifier":${quoted(m.identifier)},"title":${quoted(m.title)},"creators":[${m.creators.joinToString(",") { quoted(it) }}],""" +
        """"language":${quoted(m.language)},"publisher":${quoted(m.publisher)},"description":${quoted(m.description)},""" +
        """"subjects":[${m.subjects.joinToString(",") { quoted(it) }}],"date":${quoted(m.date)},"rights":${quoted(m.rights)},""" +
        """"format":"${m.format.name}","hasCover":${m.hasCover}}"""

// shortcut: bytes cross one call at a time (a few ms per MB, off the main thread), a copy through
// linear memory if a profile ever shows it.
private fun convert(array: JsAny, name: JsString): JsAny {
    val input = ByteArray(jsLength(array)) { jsGet(array, it).toByte() }
    return when (val r = convertDocument(input, name.toString())) {
        is MobiConversion.Failed -> failed(r.failure.name, r.detail)
        is MobiConversion.Converted -> {
            val out = jsNew(r.epub.size)
            r.epub.forEachIndexed { i, b -> jsSet(out, i, b.toInt() and 255) }
            converted(json(r.metadata), out)
        }
    }
}

fun main() = listen(::convert)
