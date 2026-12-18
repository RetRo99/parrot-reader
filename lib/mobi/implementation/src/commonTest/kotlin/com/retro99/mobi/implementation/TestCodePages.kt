package com.retro99.mobi.implementation

/** Writes a text out in the code page a real file would use; fails when the page has no byte for a letter. */
internal object TestCodePages {
    // Each code page from 0x80 on, written out here on its own: the test must not share the tables it checks.
    private val cp1252Upper = "€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008DŽ\u008F\u0090‘’“”•–—˜™š›œ\u009DžŸ" +
        "\u00A0¡¢£¤¥¦§¨©ª«¬\u00AD®¯°±²³´µ¶·¸¹º»¼½¾¿ÀÁÂÃÄÅÆÇÈÉÊËÌÍÎÏÐÑÒÓÔÕÖ×ØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõö÷øùúûüýþÿ"
    private val cp1250Upper = "€\u0081‚\u0083„…†‡\u0088‰Š‹ŚŤŽŹ\u0090‘’“”•–—\u0098™š›śťžź" +
        "\u00A0ˇ˘Ł¤Ą¦§¨©Ş«¬\u00AD®Ż°±˛ł´µ¶·¸ąş»Ľ˝ľż" +
        "ŔÁÂĂÄĹĆÇČÉĘËĚÍÎĎĐŃŇÓÔŐÖ×ŘŮÚŰÜÝŢßŕáâăäĺćçčéęëěíîďđńňóôőö÷řůúűüýţ˙"
    private val iso2Upper = (0x80..0x9F).map { it.toChar() }.joinToString("") +
        "\u00A0Ą˘Ł¤ĽŚ§¨ŠŞŤŹ\u00ADŽŻ°ą˛ł´ľśˇ¸šşťź˝žż" +
        "ŔÁÂĂÄĹĆÇČÉĘËĚÍÎĎĐŃŇÓÔŐÖ×ŘŮÚŰÜÝŢßŕáâăäĺćçčéęëěíîďđńňóôőö÷řůúűüýţ˙"

    fun encode(text: String, encoding: String): ByteArray {
        val upper = when (encoding) { "1252" -> cp1252Upper; "1250" -> cp1250Upper; else -> iso2Upper }
        return ByteArray(text.length) { i ->
            val c = text[i]
            (if (c.code < 0x80) c.code else 0x80 + upper.indexOf(c).also { check(it >= 0) { "no $encoding byte for $c" } }).toByte()
        }
    }
}
