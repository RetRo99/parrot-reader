package com.retro99.base.ui.di

import com.retro99.base.ui.lookup.IosTextHandoff
import com.retro99.base.ui.lookup.TextHandoff
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.ui.sharing.IosFileSharer
import com.retro99.base.ui.translate.NoSentenceTranslator
import com.retro99.base.ui.translate.SentenceTranslator
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

/**
 * iOS implementation of platform-specific BaseUi module.
 * Registers IosFileSharer as the FileSharer implementation.
 */
@Module
actual class PlatformBaseUiModule {

    @Single
    fun provideFileSharer(): FileSharer {
        return IosFileSharer()
    }

    @Single
    fun provideTextHandoff(): TextHandoff = IosTextHandoff()

    // The Apple Translation framework needs a SwiftUI bridge: a later run.
    @Single
    fun provideSentenceTranslator(): SentenceTranslator = NoSentenceTranslator
}

