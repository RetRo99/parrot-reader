package com.retro99.parrot.android

/** The debug-only QA fixture (androidApp/src/debug: faults, the reader's test hook); the release test proves none of it ships. */
val QA_FIXTURE_CLASSES = listOf(
    "com.retro99.parrot.android.qa.QaFaults",
    "com.retro99.parrot.android.qa.FaultingPreferences",
    "com.retro99.parrot.android.qa.FaultingSqlDriver",
    "com.retro99.parrot.android.qa.ReaderHighlightTestHook",
)
