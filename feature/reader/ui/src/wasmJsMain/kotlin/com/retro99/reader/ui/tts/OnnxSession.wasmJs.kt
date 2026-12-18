package com.retro99.reader.ui.tts

// The web's voices run asynchronously on onnxruntime-web (WebKokoroVoice, WebSupertonicVoice), never through this.
actual fun openOnnxSession(modelPath: String, numThreads: Int): OnnxSession =
    throw UnsupportedOperationException("onnxruntime is not wired in the browser")

internal actual fun nfkd(text: String): String = jsNfkd(text)

private fun jsNfkd(text: String): String = js("text.normalize('NFKD')")
