package com.retro99.server.parrotcloud.prefs

/**
 * The classes release 1.0.2 syncs, copied from `git show v1.0.2:lib/server-parrot-cloud/src/commonMain/kotlin/com/retro99/server/parrotcloud/prefs/AppPreferenceSyncPolicy.kt`
 * (the `synced(...)` calls of `treatment`; every other class is Local there). Checked-in data, not derived from today's table,
 * so a change to today's policy cannot move what "an older build" means (QA-BUG-0588).
 */
internal object Release102Classification {
    private val synced = listOf(
        "ThemeMode", "AudioSkipSilence", "AudioVolumeBoostDb", "AudioSmartRewind", "SleepTimerCustomMinutes",
        "SleepTimerFadeOut", "LookupChoice", "WebTranslator", "TranslateEnabled", "LanguageTarget",
        "QuoteCardStyle", "QuoteCardFormat", "HighlightExportFormat", "OpenLastBookOnLaunch",
        "ShowContinueReading", "StatisticsRange", "ReadLaterShelfId", "HardcoverEnabled",
        "ComicReader", "BookListFilterSort", "UpdateLinkedCopies", "RecapPresentation",
        "StarterLibraryOffered", "CloudBackupNoteDismissed", "CastEnabled", "HardcoverLink",
        "BookLanguageMode", "ComicRightToLeft", "PronunciationRules", "AudiobookQueue",
    )

    /** Release 1.0.2: Hardcover rows are classified Synced. */
    val treatment: Map<String, PrefTreatment> = synced.associateWith { PrefTreatment.Synced("v1.0.2") }

    /** A build from before the Hardcover feature: the same table without its two rows. */
    val beforeHardcover: Map<String, PrefTreatment> = treatment - "HardcoverEnabled" - "HardcoverLink"
}
