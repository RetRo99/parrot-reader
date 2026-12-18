package com.retro99.saved.ui.dictionary

/** A row's title and small subtitle. */
internal data class LookupRowText(val title: String, val subtitle: String?)

/**
 * One rule for every app row: the action is the title ("Ask ChatGPT"), the app name the small subtitle when it
 * differs. An app with no separate action, or whose action is its own name, shows just the app name.
 */
internal fun lookupRowText(appName: String, actionLabel: String?): LookupRowText {
    val action = actionLabel?.trim().orEmpty()
    return if (action.isEmpty() || action.equals(appName, ignoreCase = true)) LookupRowText(appName, null) else LookupRowText(action, appName)
}
