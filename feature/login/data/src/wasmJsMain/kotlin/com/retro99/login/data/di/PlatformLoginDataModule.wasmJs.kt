package com.retro99.login.data.di

import com.github.michaelbull.result.Err
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.login.data.oauth.StorytellerOAuthSessionLauncher
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformLoginDataModule {
    // Storyteller sends a single sign-on back only to storyteller://, which a web page cannot
    // receive (docs/web-storyteller-signin-plan.md); the web form shows a note instead of the button.
    @Single
    fun provideStorytellerOAuthSessionLauncher(): StorytellerOAuthSessionLauncher =
        object : StorytellerOAuthSessionLauncher {
            override suspend fun requestAppToken(serverUrl: String): AppResult<String> =
                Err(AppError.AuthError("Single sign-on works in the Parrot app on Android and iPhone. Here, sign in with your Storyteller user name and password."))
        }
}
