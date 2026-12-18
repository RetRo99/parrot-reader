package com.retro99.epub.implementation.smil

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.epub.api.SmilClip
import kotlinx.serialization.Serializable
import nl.adaptivity.xmlutil.serialization.XML
import nl.adaptivity.xmlutil.serialization.XmlSerialName
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Parses SMIL XML and extracts the raw clip list.
 * Uses Kotlin serialization with xmlutil for multiplatform parsing.
 *
 * This class is managed as a singleton by Koin to reuse the XML parser instance
 * across multiple parsing operations.
 *
 * @param xml The XML parser instance for deserializing SMIL content
 * @param clockParser Parser for SMIL clock values
 */
@Single
class SmilParser(
    private val xml: XML,
    private val clockParser: SmilClockParser,
    @Provided private val analytics: Analytics,
) {

    fun parseClips(content: String): List<SmilClip> {
        if (content.isBlank()) return emptyList()

        val document = runCatching {
            xml.decodeFromString(SmilDocument.serializer(), content)
        }.onFailure { e ->
            analytics.logException(e, DiagnosticContext(operation = "parse_smil_document", outcome = "failed"))
        }.getOrNull() ?: return emptyList()

        val pars = collectPars(document.body?.children.orEmpty())

        return pars.mapNotNull { par ->
            val textSrc = par.text?.src?.trim().orEmpty()
            val audioSrc = par.audio?.src?.trim().orEmpty()
            if (textSrc.isEmpty() || audioSrc.isEmpty()) return@mapNotNull null

            val clipBegin = clockParser.parse(par.audio?.clipBegin) ?: 0.0
            val clipEnd = clockParser.parse(par.audio?.clipEnd) ?: 0.0

            SmilClip(
                textSrc = textSrc,
                audioSrc = audioSrc,
                clipBegin = clipBegin,
                clipEnd = clipEnd,
            )
        }
    }
}

private const val SMIL_NAMESPACE = "http://www.w3.org/ns/SMIL"

@Serializable
@XmlSerialName("smil", SMIL_NAMESPACE, "")
private data class SmilDocument(
    val body: SmilBody? = null,
)

@Serializable
private sealed interface SmilNode

@Serializable
@XmlSerialName("body", SMIL_NAMESPACE, "")
private data class SmilBody(
    val children: List<SmilNode> = emptyList(),
)

@Serializable
@XmlSerialName("seq", SMIL_NAMESPACE, "")
private data class SmilSeq(
    val children: List<SmilNode> = emptyList(),
) : SmilNode

@Serializable
@XmlSerialName("par", SMIL_NAMESPACE, "")
private data class SmilPar(
    val text: SmilText? = null,
    val audio: SmilAudio? = null,
) : SmilNode

private fun collectPars(nodes: List<SmilNode>): List<SmilPar> = buildList {
    for (node in nodes) {
        when (node) {
            is SmilPar -> add(node)
            is SmilSeq -> addAll(collectPars(node.children))
        }
    }
}

@Serializable
@XmlSerialName("text", SMIL_NAMESPACE, "")
private data class SmilText(
    val src: String? = null,
)

@Serializable
@XmlSerialName("audio", SMIL_NAMESPACE, "")
private data class SmilAudio(
    val src: String? = null,
    val clipBegin: String? = null,
    val clipEnd: String? = null,
)