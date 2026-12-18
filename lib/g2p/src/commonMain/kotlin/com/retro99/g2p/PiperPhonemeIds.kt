package com.retro99.g2p

/**
 * Piper's phoneme -> id step for a voice whose `phoneme_id_map` is [idMap] (the voice's `.onnx.json`): `^` (1) and a 0
 * pad, then each phoneme's id followed by a 0, then `$` (2). A symbol the map lacks is dropped, as Piper does.
 */
class PiperPhonemeIds(private val idMap: Map<String, List<Int>>) {
    fun ids(phonemes: String): IntArray {
        val pad = idMap.getValue("_")
        val out = ArrayList<Int>(phonemes.length * 2 + 3)
        out += idMap.getValue("^")
        out += pad
        for (c in phonemes) {
            val id = idMap[c.toString()] ?: continue
            out += id
            out += pad
        }
        out += idMap.getValue("$")
        return out.toIntArray()
    }

    companion object {
        /** Reads `phoneme_id_map` out of a Piper voice's `.onnx.json` text (`"x": [id]` pairs), no JSON library needed. */
        fun fromVoiceJson(json: String): PiperPhonemeIds {
            val start = json.indexOf('{', json.indexOf("\"phoneme_id_map\""))
            val map = HashMap<String, List<Int>>()
            var i = start + 1
            var depth = 1
            while (i < json.length && depth > 0) {
                when (json[i]) {
                    '}' -> depth--
                    '"' -> {
                        val key = StringBuilder()
                        i++
                        while (json[i] != '"') {
                            if (json[i] == '\\') {
                                i++
                                if (json[i] == 'u') { key.append(json.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 } else key.append(json[i])
                            } else {
                                key.append(json[i])
                            }
                            i++
                        }
                        val open = json.indexOf('[', i)
                        val close = json.indexOf(']', open)
                        map[key.toString()] = json.substring(open + 1, close).split(',').mapNotNull { it.trim().toIntOrNull() }
                        i = close
                    }
                }
                i++
            }
            return PiperPhonemeIds(map)
        }
    }
}
