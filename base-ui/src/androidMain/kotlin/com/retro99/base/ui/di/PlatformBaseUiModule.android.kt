package com.retro99.base.ui.di

import android.content.Context
import com.retro99.base.AppInitializer
import com.retro99.base.ui.lookup.AndroidTextHandoff
import com.retro99.base.ui.lookup.TextHandoff
import com.retro99.base.ui.sharing.AndroidFileSharer
import com.retro99.base.ui.translate.MlKitSentenceTranslator
import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.sharing.FileSharer
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

/**
 * Android implementation of platform-specific BaseUi module.
 * Registers AndroidFileSharer as the FileSharer implementation.
 *
 * Context is automatically provided by Koin when using androidContext(this) in Koin initialization.
 */
@Module
actual class PlatformBaseUiModule {

    // An initializer so it starts watching screens at app start (the save dialog needs the screen in front).
    @Single(binds = [FileSharer::class, AppInitializer::class])
    fun provideFileSharer(context: Context): AndroidFileSharer {
        return AndroidFileSharer(context)
    }

    @Single
    fun provideTextHandoff(context: Context): TextHandoff = AndroidTextHandoff(context)

    @Single
    fun provideSentenceTranslator(): SentenceTranslator = MlKitSentenceTranslator()
}

