package com.retro99.onboarding.domain

/** One maintained e-ink device family. With no model rule every model of the maker matches; else any one rule does. */
data class EinkDevice(
    val manufacturer: String,
    val modelPrefixes: List<String> = emptyList(),
    val modelContains: List<String> = emptyList(),
) {
    fun matchesModel(model: String): Boolean =
        (modelPrefixes.isEmpty() && modelContains.isEmpty()) ||
            modelPrefixes.any { model.startsWith(it) } || modelContains.any { it in model }
}

/** The e-ink list as data (spec 5). Owner of the list is an open question in the spec. */
object EinkDevices {
    val list: List<EinkDevice> = listOf(
        EinkDevice("onyx"),
        EinkDevice("kobo"),
        EinkDevice("pocketbook"),
        EinkDevice("remarkable"),
        EinkDevice("amazon", modelContains = listOf("kindle")),
        EinkDevice("hisense", listOf("a5", "a7", "a9", "infinity")),
        EinkDevice("bigme"),
        EinkDevice("meebook"),
    )

    fun matches(manufacturer: String?, model: String?): Boolean {
        val maker = manufacturer?.trim()?.lowercase().orEmpty()
        val name = model?.trim()?.lowercase().orEmpty()
        return maker.isNotEmpty() && list.any { d ->
            d.manufacturer in maker && d.matchesModel(name)
        }
    }
}

object ModeDetection {
    /** Saved mode always wins; else e-ink device; else the system dark setting (spec 5). */
    fun detect(manufacturer: String?, model: String?, systemDark: Boolean, saved: ModeChoice?): ModeChoice = when {
        saved != null -> saved
        EinkDevices.matches(manufacturer, model) -> ModeChoice(OnboardingTheme.Eink, ModeReason.Device)
        systemDark -> ModeChoice(OnboardingTheme.Night, ModeReason.System)
        else -> ModeChoice(OnboardingTheme.Day, ModeReason.System)
    }
}
