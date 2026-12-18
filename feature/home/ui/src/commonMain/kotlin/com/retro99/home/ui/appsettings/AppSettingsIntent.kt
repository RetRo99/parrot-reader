package com.retro99.home.ui.appsettings

import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.compose.ThemeMode

sealed interface AppSettingsIntent : BaseIntent {
    data class OnOpenLastBookToggled(val enabled: Boolean) : AppSettingsIntent
    data class OnShowContinueReadingToggled(val enabled: Boolean) : AppSettingsIntent
    data class OnCloudRecapsToggled(val enabled: Boolean) : AppSettingsIntent
    data class OnUsageDataSharingToggled(val enabled: Boolean) : AppSettingsIntent
    data class OnThemeModeSelected(val themeMode: ThemeMode) : AppSettingsIntent
    data object OnClearCurrentBookClicked : AppSettingsIntent
    data class OnProfileSelected(val profileId: String) : AppSettingsIntent
    data object OnAddProfileClicked : AppSettingsIntent
    data class OnAddProfileConfirmed(val name: String) : AppSettingsIntent
    data class OnAddProfileDismissed(val entryPoint: String) : AppSettingsIntent
    data object OnProfileNameEdited : AppSettingsIntent
    data class OnProfileLongPressed(val profileId: String, val entryPoint: String) : AppSettingsIntent
    data class OnProfileMenuDismissed(val entryPoint: String) : AppSettingsIntent
    data class OnEditProfileSaved(val name: String, val colorIndex: Int) : AppSettingsIntent
    data object OnDeleteProfileClicked : AppSettingsIntent
    data object OnDeleteProfileConfirmed : AppSettingsIntent
    data class OnDeleteProfileDismissed(val entryPoint: String) : AppSettingsIntent
    data object OnProfileOperationFailedMessageShown : AppSettingsIntent
}
