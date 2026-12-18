package com.retro99.server.api

/** Profile-independent definitions. Looking one up never creates a saved source. */
object PublicCatalogueSources {
    const val CHECK_TIMEOUT_MILLIS = 8_000L
    const val BUNDLED_ID = "bundled-standard-ebooks"

    fun idFor(presetId: String): String = "public-catalogue-$presetId"

    private fun preset(id: String, name: String, address: String) =
        ServerConfig(idFor(id), name, ServerType.Opds, address, addedAt = 0)

    private val sources = listOf(
        preset("wikisource-en", "Wikisource", "https://ws-export.wmcloud.org/opds/en/Ready_for_export.xml"),
        preset("project-gutenberg", "Project Gutenberg", "https://www.gutenberg.org/ebooks.opds/").copy(
            listEntriesAreBooks = true, searchTemplate = "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}",
        ),
        preset("unglue-it", "Unglue.it", "https://unglue.it/api/opds/"),
        preset("ebooks-libres-et-gratuits", "Ebooks libres et gratuits", "https://www.ebooksgratuits.com/opds/"),
        preset("textos-info", "textos.info", "https://www.textos.info/catalogo.atom"),
    ).associateBy { it.id }

    val bundled = ServerConfig(BUNDLED_ID, "Standard Ebooks", ServerType.Opds, "https://standardebooks.org", addedAt = 0)

    val all: Collection<ServerConfig> get() = sources.values

    fun find(sourceId: String): ServerConfig? = sources[sourceId]

    fun savedFor(preset: ServerConfig, saved: Collection<ServerConfig>): ServerConfig? =
        saved.firstOrNull { it.id == preset.id }
            ?: saved.firstOrNull { it.type == ServerType.Opds && matchesAddress(preset, it.baseUrl) }

    /** Saving a preview changes its registration time. An in-flight catalogue session can keep its pages and downloads. */
    fun sessionConfig(source: ServerConfig): ServerConfig {
        val preset = find(source.id) ?: return source
        return if (source.copy(addedAt = 0, lastConnectedAt = null) == preset) preset else source
    }

    /** Removing an unmodified public bookmark leaves its public session and transfers available. */
    fun isShortcut(source: ServerConfig, hasAccount: Boolean): Boolean =
        !hasAccount && find(source.id) == sessionConfig(source)

    fun matchesAddress(source: ServerConfig, address: String): Boolean =
        source.baseUrl.trimEnd('/') == address.trimEnd('/') ||
            source.id == idFor("unglue-it") && address.trimEnd('/') == "https://unglue.it/api/opds/epub"
}

/** Bundled editions can use the regular publication and acquisition flow offline. */
interface BundledClassicRepository : ServerCatalogueRepository, CatalogueAcquisitionRepository
