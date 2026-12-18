package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReaderTextAlignUi

/**
 * A page script that puts Center or End on the page. Readium Kotlin turns both into Start
 * (EpubSettings maps TextAlign.START, CENTER and END to CSS "start"), though its stylesheet aligns
 * by whatever the --USER__textAlign variable says: the web reader does the same in reader-glue.mjs.
 * For Start and Justify the script only takes back a centre or end it put there earlier.
 */
internal fun alignPageScript(align: ReaderTextAlignUi): String = when (align) {
    ReaderTextAlignUi.CENTER, ReaderTextAlignUi.END -> {
        val value = if (align == ReaderTextAlignUi.CENTER) "center" else "end"
        "(function(){var s=document.documentElement.style;" +
            "if(s.getPropertyValue('--USER__textAlign')&&s.getPropertyValue('--USER__textAlign')!=='$value')" +
            "s.setProperty('--USER__textAlign','$value');return true;})()"
    }
    else ->
        "(function(){var s=document.documentElement.style,n=s.getPropertyValue('--USER__textAlign');" +
            "if(n==='center'||n==='end')s.setProperty('--USER__textAlign','start');return true;})()"
}

/** [alignPageScript] by the setting's name ("CENTER", "END", ...), for the Swift bridge, which holds the name. */
fun alignPageScriptNamed(align: String): String =
    alignPageScript(ReaderTextAlignUi.entries.firstOrNull { it.name == align } ?: ReaderTextAlignUi.START)

/**
 * [alignPageScript] that stays on the page: the iPhone's Readium writes its own alignment into the
 * page after the page loaded (and on every settings change), so a script run once is undone. The
 * chosen alignment is kept in `window.__parrotAlign`, and an observer on the page's style puts it back.
 * Readium writes its properties with !important, so the new value is written with it too. Only an existing --USER__textAlign is changed: with the book's formatting kept Readium writes none.
 * Running it again updates the alignment and the optional prose hyphenation. The low-specificity
 * rule also works with publisher formatting enabled, where Readium skips its hyphenation preference.
 */
fun alignKeepScriptNamed(align: String, hyphenateProse: Boolean = false): String {
    val value = when (ReaderTextAlignUi.entries.firstOrNull { it.name == align }) {
        ReaderTextAlignUi.CENTER -> "center"
        ReaderTextAlignUi.END -> "end"
        else -> "start"
    }
    val hyphens = if (hyphenateProse) {
        "if (!document.getElementById('parrot-phone-hyphens') && document.head) {" +
            "var rule = document.createElement('style'); rule.id = 'parrot-phone-hyphens';" +
            "rule.textContent = ':where(p, li) { -webkit-hyphens: auto; hyphens: auto; }'; document.head.appendChild(rule); }"
    } else {
        "var rule = document.getElementById('parrot-phone-hyphens'); if (rule) rule.remove();"
    }
    return "(function(){window.__parrotAlign = '$value';\n" +
        "if (!window.__parrotAlignKeep) {\n" +
        "  window.__parrotAlignKeep = function(){var v = window.__parrotAlign, s = document.documentElement.style, n = s.getPropertyValue('--USER__textAlign');\n" +
        "    if (v === 'center' || v === 'end') { if (n && n !== v) s.setProperty('--USER__textAlign', v, 'important'); }\n" +
        "    else if (n === 'center' || n === 'end') s.setProperty('--USER__textAlign', 'start', 'important'); };\n" +
        "  new MutationObserver(window.__parrotAlignKeep).observe(document.documentElement, {attributes: true, attributeFilter: ['style']});\n" +
        "}\n" +
        "window.__parrotAlignKeep(); $hyphens return true;})()"
}
