package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.lookup.HandoffResult
import com.retro99.base.ui.lookup.LookupChoice
import com.retro99.base.ui.lookup.TextHandoff
import com.retro99.saved.ui.dictionary.LookupSettings

internal enum class HandoffKind { Opened, NoApp, NoDefinition, Failed, Blocked, EmptySelection, NeedsNotice, Off }

/** What a hand-over did. [trimmed]: the text was cut to the limit, and the person is told. */
internal data class HandoffOutcome(val kind: HandoffKind, val trimmed: Boolean = false)

/**
 * "Look up in..." and Translate on the selection card: the settings decide, [TextHandoff] does the platform's part.
 * Kept free of the reader's state so the decisions can be tested with a fake [TextHandoff].
 */
internal class TextHandoffActions(private val handoff: TextHandoff, private val settings: LookupSettings) {
    /** Parrot's own definition strip shows only while the lookup choice is Parrot's dictionary. */
    val showsBuiltInDefinition: Boolean get() = settings.choice == LookupChoice.Parrot

    val translateOffered: Boolean get() = handoff.canTranslate && settings.translateEnabled

    fun lookUp(selection: String, bookLanguage: String?): HandoffOutcome {
        val text = handoff.prepare(selection)
        if (text.text.isEmpty()) return HandoffOutcome(HandoffKind.EmptySelection)
        return outcome(handoff.lookUp(text.text, settings.choice, bookLanguage), text.trimmed)
    }

    fun translate(selection: String): HandoffOutcome {
        if (!translateOffered) return HandoffOutcome(HandoffKind.Off)
        val text = handoff.prepare(selection)
        if (text.text.isEmpty()) return HandoffOutcome(HandoffKind.EmptySelection)
        // The text leaves the device, so the first Translate waits for the person's yes.
        if (!settings.translateNoticeAccepted) return HandoffOutcome(HandoffKind.NeedsNotice)
        val translators = handoff.translators().map { it.id }
        val translator = settings.webTranslator?.takeIf { it in translators } ?: translators.firstOrNull()
        return outcome(handoff.translate(text.text, translator), text.trimmed)
    }

    fun acceptNotice() { settings.translateNoticeAccepted = true }

    fun turnOffTranslate() { settings.translateEnabled = false }

    private fun outcome(result: HandoffResult, trimmed: Boolean) = when (result) {
        HandoffResult.Opened -> HandoffOutcome(HandoffKind.Opened, trimmed)
        // Where nothing else can be picked (iPhone), no app means no definition in the system's Look Up.
        HandoffResult.NoApp -> HandoffOutcome(if (handoff.canAsk) HandoffKind.NoApp else HandoffKind.NoDefinition)
        HandoffResult.Failed -> HandoffOutcome(HandoffKind.Failed)
        HandoffResult.Blocked -> HandoffOutcome(HandoffKind.Blocked)
    }
}
