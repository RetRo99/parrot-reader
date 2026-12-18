package com.retro99.analytics.api

/**
 * Book discovery and download related analytics events.
 */
sealed interface BookAnalyticsEvent : AnalyticsEvent {

    data class BookDownloadStarted(
        val bookUuid: String,
        val bookType: String,
    ) : BookAnalyticsEvent {
        override val name: String = "book_download_started"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
            "book_type" to bookType,
        )
    }

    data class BookDownloadCompleted(
        val bookUuid: String,
        val downloadDurationMs: Long,
    ) : BookAnalyticsEvent {
        override val name: String = "book_download_completed"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
            "download_duration_ms" to downloadDurationMs,
        )
    }

    data class BookDownloadFailed(
        val bookUuid: String,
        val errorType: String,
    ) : BookAnalyticsEvent {
        override val name: String = "book_download_failed"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
            "error_type" to errorType,
        )
    }

    data class BookDownloadCancelled(
        val bookUuid: String,
    ) : BookAnalyticsEvent {
        override val name: String = "book_download_cancelled"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
        )
    }

    /**
     * Tracks when user clicks read/play button - helps understand format preferences.
     */
    data class ReadButtonClicked(
        val bookUuid: String,
        val bookType: String,
    ) : BookAnalyticsEvent {
        override val name: String = "read_button_clicked"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
            "book_type" to bookType,
        )
    }

    /**
     * Tracks when user imports a local EPUB file.
     */
    data class BookImported(
        val bookUuid: String,
    ) : BookAnalyticsEvent {
        override val name: String = "book_imported"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
        )
    }

    data class BookImportFailed(
        val errorType: String,
    ) : BookAnalyticsEvent {
        override val name: String = "book_import_failed"
        override val parameters: Map<String, Any> = mapOf(
            "error_type" to errorType,
        )
    }

}

/**
 * Authentication related analytics events.
 */
sealed interface AuthAnalyticsEvent : AnalyticsEvent {

    data class WelcomeActionAttempted(
        val action: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "welcome_action_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "welcome",
            "action" to action,
            "outcome" to "started",
        )
    }

    data class WelcomeActionCompleted(
        val action: String,
        val outcome: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "welcome_action_completed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "welcome",
            "action" to action,
            "outcome" to outcome,
        )
    }

    data class ServerTypePickerAttempted(
        val serverType: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_server_type_picker_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "select_server_type",
            "operation" to "server_type_picker",
            "stage" to "menu_open",
            "outcome" to "started",
            "server_type" to serverType,
        )
    }

    data class ServerTypeSelected(
        val previousServerType: String,
        val serverType: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_server_type_selected"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "select_server_type",
            "operation" to "server_type_picker",
            "stage" to "terminal",
            "outcome" to "succeeded",
            "previous_server_type" to previousServerType,
            "server_type" to serverType,
        )
    }

    data class ServerTypePickerCancelled(
        val serverType: String,
        val reasonCode: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_server_type_picker_cancelled"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "select_server_type",
            "operation" to "server_type_picker",
            "stage" to "terminal",
            "outcome" to "cancelled",
            "server_type" to serverType,
            "reason_code" to reasonCode,
        )
    }

    data class LoginUrlHelpAttempted(
        val serverType: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_url_help_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "view_url_help",
            "operation" to "url_help_tooltip",
            "stage" to "started",
            "outcome" to "started",
            "server_type" to serverType,
        )
    }

    data class LoginUrlHelpOpened(
        val serverType: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_url_help_opened"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "view_url_help",
            "operation" to "url_help_tooltip",
            "stage" to "visible",
            "outcome" to "succeeded",
            "server_type" to serverType,
        )
    }

    data class LoginUrlHelpDismissed(
        val serverType: String,
        val reasonCode: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_url_help_dismissed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "view_url_help",
            "operation" to "url_help_tooltip",
            "stage" to "terminal",
            "outcome" to "cancelled",
            "server_type" to serverType,
            "reason_code" to reasonCode,
        )
    }

    data class LoginValidationFailed(
        val serverType: String,
        val field: String,
        val reasonCode: String,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_validation_failed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "validate_form",
            "operation" to "login_validation",
            "stage" to "terminal",
            "outcome" to "failed",
            "server_type" to serverType,
            "field" to field,
            "reason_code" to reasonCode,
        )
    }

    data class LoginPasswordVisibilityChanged(
        val isVisible: Boolean,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_password_visibility_changed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "toggle_password_visibility",
            "operation" to "password_visibility_toggle",
            "stage" to "terminal",
            "outcome" to "succeeded",
            "is_visible" to isVisible,
        )
    }

    data class LoginAttempted(
        val serverType: String,
        val authMethod: String,
        val isRetry: Boolean,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "sign_in",
            "server_type" to serverType,
            "auth_method" to authMethod,
            "is_retry" to isRetry,
            "outcome" to "started",
        )
    }

    data class LoginSucceeded(
        val serverType: String,
        val authMethod: String,
        val durationMs: Long,
        val isRetry: Boolean = false,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_succeeded"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "sign_in",
            "server_type" to serverType,
            "auth_method" to authMethod,
            "is_retry" to isRetry,
            "outcome" to "succeeded",
            "duration_ms" to durationMs,
        )
    }

    data class LoginFailed(
        val serverType: String,
        val authMethod: String,
        val errorType: String,
        val durationMs: Long,
        val isRetry: Boolean = false,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_failed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "sign_in",
            "server_type" to serverType,
            "auth_method" to authMethod,
            "error_type" to errorType,
            "is_retry" to isRetry,
            "outcome" to "failed",
            "duration_ms" to durationMs,
        )
    }

    data class LoginCancelled(
        val serverType: String,
        val authMethod: String,
        val reasonCode: String,
        val durationMs: Long,
        val isRetry: Boolean = false,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_cancelled"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "sign_in",
            "server_type" to serverType,
            "auth_method" to authMethod,
            "reason_code" to reasonCode,
            "is_retry" to isRetry,
            "outcome" to "cancelled",
            "duration_ms" to durationMs,
        )
    }

    data class LoginAbandoned(
        val serverType: String,
        val authMethod: String,
        val reasonCode: String,
        val durationMs: Long,
        val isRetry: Boolean = false,
    ) : AuthAnalyticsEvent {
        override val name: String = "login_abandoned"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "login",
            "action" to "sign_in",
            "server_type" to serverType,
            "auth_method" to authMethod,
            "reason_code" to reasonCode,
            "is_retry" to isRetry,
            "outcome" to "abandoned",
            "duration_ms" to durationMs,
        )
    }

    data class OAuthLoginStepFailed(
        val step: String,
        val errorType: String,
        val statusCode: Int? = null,
    ) : AuthAnalyticsEvent {
        override val name: String = "oauth_login_step_failed"
        override val parameters: Map<String, Any> = buildMap {
            put("screen", "login")
            put("auth_method", "oauth")
            put("step", step)
            put("error_type", errorType)
            put("outcome", "failed")
            statusCode?.let { put("status_code", it) }
        }
    }
}

/**
 * Navigation and screen view analytics events.
 */
sealed interface NavigationAnalyticsEvent : AnalyticsEvent {

    enum class AppVisibility(val value: String) {
        Foreground("foreground"),
        Background("background"),
    }

    /** Records a real app visibility transition; configuration changes are not app backgrounding. */
    data class AppVisibilityChanged(
        val visibility: AppVisibility,
    ) : NavigationAnalyticsEvent {
        override val name: String = "app_visibility_changed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "app",
            "action" to "lifecycle",
            "operation" to "app_visibility",
            "stage" to visibility.value,
            "outcome" to when (visibility) {
                AppVisibility.Foreground -> "foregrounded"
                AppVisibility.Background -> "backgrounded"
            },
        )
    }

    /** Records the route selected by the completed startup/authentication check. */
    data class AppLaunchRouteResolved(
        val destination: String,
        val outcome: String = "success",
        val reasonCode: String? = null,
    ) : NavigationAnalyticsEvent {
        override val name: String = "app_launch_route_resolved"
        override val parameters: Map<String, Any> = buildMap {
            put("screen", destination)
            put("source_screen", "splash")
            put("entry_point", "app_launch")
            put("outcome", outcome)
            reasonCode?.let { put("reason_code", it) }
        }
    }

    data class ContinueReadingProfileStateResolved(
        val isAvailable: Boolean,
        val isProfileSwitch: Boolean,
    ) : NavigationAnalyticsEvent {
        override val name: String = "continue_reading_profile_state_resolved"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "home",
            "action" to "resolve_continue_reading_target",
            "operation" to "continue_reading_profile_rebind",
            "stage" to "terminal",
            "outcome" to if (isAvailable) "available" else "unavailable",
            "reason_code" to if (isProfileSwitch) "profile_switch" else "initial_load",
        )
    }

    data class ContinueReadingOpenAttempted(
        val entryPoint: ContinueReadingEntryPoint,
        val mediaType: String,
        val isRetry: Boolean,
    ) : NavigationAnalyticsEvent {
        override val name: String = "continue_reading_open_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "home",
            "source_screen" to "home",
            "entry_point" to entryPoint.value,
            "action" to "open_continue_reading",
            "operation" to "continue_reading_open",
            "stage" to if (isRetry) "retry" else "started",
            "outcome" to "started",
            "media_type" to mediaType,
            "is_retry" to isRetry,
        )
    }

    enum class ContinueReadingOpenOutcome(val value: String) {
        Succeeded("succeeded"),
        Failed("failed"),
        Cancelled("cancelled"),
    }

    enum class ContinueReadingOpenReasonCode(val value: String) {
        ServerNotAuthenticated("server_not_authenticated"),
        NetworkUnavailable("network_unavailable"),
        RequestTimeout("request_timeout"),
        ReaderInitializationFailed("reader_initialization_failed"),
        PublicationOpenFailed("publication_open_failed"),
        AudioContentUnavailable("audio_content_unavailable"),
        PlaybackConflictDismissed("playback_conflict_dismissed"),
        ClosedBeforeContent("closed_before_content"),
        ReaderOpenCancelled("reader_open_cancelled"),
    }

    data class ContinueReadingOpenCompleted(
        val entryPoint: ContinueReadingEntryPoint,
        val mediaType: String,
        val outcome: ContinueReadingOpenOutcome,
        val reasonCode: ContinueReadingOpenReasonCode? = null,
    ) : NavigationAnalyticsEvent {
        override val name: String = "continue_reading_open_completed"
        override val parameters: Map<String, Any> = buildMap {
            put("screen", if (outcome == ContinueReadingOpenOutcome.Cancelled) "home" else "reader")
            put("source_screen", "home")
            put("entry_point", entryPoint.value)
            put("action", "open_continue_reading")
            put("operation", "continue_reading_open")
            put("stage", "terminal")
            put("outcome", outcome.value)
            put("media_type", mediaType)
            reasonCode?.let { put("reason_code", it.value) }
        }
    }

    /**
     * Tracks when user opens search - helps understand search feature usage.
     */
    data class SearchOpened(
        val source: String,
    ) : NavigationAnalyticsEvent {
        override val name: String = "search_opened"
        override val parameters: Map<String, Any> = mapOf(
            "source" to source,
        )
    }

    data class ContinueReadingLaunched(
        val bookUuid: String,
    ) : NavigationAnalyticsEvent {
        override val name: String = "continue_reading_launched"
        override val parameters: Map<String, Any> = mapOf(
            "book_uuid" to bookUuid,
        )
    }

    /** Records a last-book attempt; defaults preserve initial app-launch attribution. */
    data class LastBookLaunchAttempted(
        val bookType: String,
        val stage: String = "navigation",
        val screen: String = "home",
        val sourceScreen: String = "splash",
        val entryPoint: String = "app_launch",
    ) : NavigationAnalyticsEvent {
        override val name: String = "last_book_launch_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to screen,
            "source_screen" to sourceScreen,
            "entry_point" to entryPoint,
            "action" to "open_last_book",
            "operation" to "reader_open",
            "stage" to stage,
            "outcome" to "started",
            "book_type" to bookType,
        )
    }

    enum class LastBookLaunchOutcome(val value: String) {
        Succeeded("succeeded"),
        Failed("failed"),
        Skipped("skipped"),
        Cancelled("cancelled"),
    }

    /** Records the terminal result of a startup/retry attempt without exposing book identity. */
    data class LastBookLaunchCompleted(
        val screen: String,
        val outcome: LastBookLaunchOutcome,
        val stage: String = "terminal",
        val reasonCode: String? = null,
        val bookType: String? = null,
        val sourceScreen: String = if (screen == "reader") "home" else "splash",
        val entryPoint: String = "app_launch",
    ) : NavigationAnalyticsEvent {
        override val name: String = "last_book_launch_completed"
        override val parameters: Map<String, Any> = buildMap {
            put("screen", screen)
            put("source_screen", sourceScreen)
            put("entry_point", entryPoint)
            put("action", "open_last_book")
            put("operation", "reader_open")
            put("stage", stage)
            put("outcome", outcome.value)
            reasonCode?.let { put("reason_code", it) }
            bookType?.let { put("book_type", it) }
        }
    }
}

/**
 * Server management related analytics events.
 */
sealed interface ServerManagementAnalyticsEvent : AnalyticsEvent {

    enum class Operation(
        val action: String,
        val operation: String,
        val attemptedEventName: String,
        val failedEventName: String,
        val cancelledEventName: String,
        val failureReasonCode: String,
    ) {
        Logout(
            action = "logout",
            operation = "server_logout",
            attemptedEventName = "server_logout_attempted",
            failedEventName = "server_logout_failed",
            cancelledEventName = "server_logout_cancelled",
            failureReasonCode = "server_logout_failed",
        ),
        Remove(
            action = "remove_server",
            operation = "server_remove",
            attemptedEventName = "server_remove_attempted",
            failedEventName = "server_remove_failed",
            cancelledEventName = "server_remove_cancelled",
            failureReasonCode = "server_remove_failed",
        ),
    }

    data object ServerAddAttempted : ServerManagementAnalyticsEvent {
        override val name: String = "server_add_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "server_management",
            "source_screen" to "server_management",
            "destination_screen" to "login",
            "entry_point" to "add_server_button",
            "action" to "add_server",
            "operation" to "server_add",
            "stage" to "navigation",
            "outcome" to "started",
        )
    }

    data class ServerLoginAttempted(
        val serverType: String,
        val isRetry: Boolean = false,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_login_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "server_management",
            "source_screen" to "server_management",
            "destination_screen" to "login",
            "entry_point" to "server_card_login",
            "action" to "reauthenticate_server",
            "operation" to "existing_server_login",
            "stage" to "navigation",
            "outcome" to "started",
            "server_type" to serverType,
            "is_retry" to isRetry,
        )
    }

    data class ServerListLoadAttempted(
        val isRetry: Boolean,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_list_load_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "server_management",
            "action" to "load_server_list",
            "operation" to "server_list_load",
            "stage" to if (isRetry) "retry" else "started",
            "outcome" to "started",
            "is_retry" to isRetry,
        )
    }

    enum class ServerListLoadOutcome(val value: String) {
        Succeeded("succeeded"),
        Failed("failed"),
        Cancelled("cancelled"),
    }

    data class ServerListLoadCompleted(
        val outcome: ServerListLoadOutcome,
        val isRetry: Boolean,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_list_load_completed"
        override val parameters: Map<String, Any> = buildMap {
            put("screen", "server_management")
            put("action", "load_server_list")
            put("operation", "server_list_load")
            put("stage", "terminal")
            put("outcome", outcome.value)
            put("is_retry", isRetry)
            when (outcome) {
                ServerListLoadOutcome.Failed -> put("reason_code", "server_list_load_failed")
                ServerListLoadOutcome.Cancelled -> put("reason_code", "server_list_load_cancelled")
                ServerListLoadOutcome.Succeeded -> Unit
            }
        }
    }

    data class ServerListObservationFailed(
        val isRetry: Boolean,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_list_observation_failed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "server_management",
            "action" to "observe_server_list",
            "operation" to "server_list_observation",
            "stage" to "terminal",
            "outcome" to "failed",
            "reason_code" to "server_list_observation_failed",
            "is_retry" to isRetry,
        )
    }

    data class ServerAdded(
        val serverType: String,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_added"
        override val parameters: Map<String, Any> = mapOf(
            "server_type" to serverType,
        )
    }

    data class ServerRemoved(
        val serverType: String,
        val isRetry: Boolean = false,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_removed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "server_management",
            "action" to Operation.Remove.action,
            "operation" to Operation.Remove.operation,
            "stage" to "terminal",
            "outcome" to "succeeded",
            "server_type" to serverType,
            "is_retry" to isRetry,
        )
    }

    data class ServerLoggedOut(
        val serverType: String,
        val isRetry: Boolean = false,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = "server_logged_out"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "server_management",
            "action" to Operation.Logout.action,
            "operation" to Operation.Logout.operation,
            "stage" to "terminal",
            "outcome" to "succeeded",
            "server_type" to serverType,
            "is_retry" to isRetry,
        )
    }

    data class OperationAttempted(
        val operation: Operation,
        val serverType: String,
        val isRetry: Boolean,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = operation.attemptedEventName
        override val parameters: Map<String, Any> = operationParameters(
            operation = operation,
            serverType = serverType,
            stage = "started",
            outcome = "started",
            isRetry = isRetry,
        )
    }

    data class OperationFailed(
        val operation: Operation,
        val serverType: String,
        val isRetry: Boolean,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = operation.failedEventName
        override val parameters: Map<String, Any> = operationParameters(
            operation = operation,
            serverType = serverType,
            stage = "terminal",
            outcome = "failed",
            isRetry = isRetry,
        ) + ("reason_code" to operation.failureReasonCode)
    }

    data class OperationCancelled(
        val operation: Operation,
        val serverType: String,
        val isRetry: Boolean,
    ) : ServerManagementAnalyticsEvent {
        override val name: String = operation.cancelledEventName
        override val parameters: Map<String, Any> = operationParameters(
            operation = operation,
            serverType = serverType,
            stage = "terminal",
            outcome = "cancelled",
            isRetry = isRetry,
        ) + ("reason_code" to "operation_cancelled")
    }

}

private fun operationParameters(
    operation: ServerManagementAnalyticsEvent.Operation,
    serverType: String,
    stage: String,
    outcome: String,
    isRetry: Boolean,
): Map<String, Any> = mapOf(
    "screen" to "server_management",
    "action" to operation.action,
    "operation" to operation.operation,
    "stage" to stage,
    "outcome" to outcome,
    "server_type" to serverType,
    "is_retry" to isRetry,
)

/**
 * App settings related analytics events.
 */
sealed interface AppSettingsAnalyticsEvent : AnalyticsEvent {

    enum class ProfileOperation(
        val action: String,
        val operation: String,
    ) {
        Create("create_profile", "profile_create"),
        Switch("switch_profile", "profile_switch"),
        Rename("rename_profile", "profile_rename"),
        Delete("delete_profile", "profile_delete"),
    }

    data class ProfileOperationAttempted(
        val profileOperation: ProfileOperation,
        val isRetry: Boolean,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_operation_attempted"
        override val parameters: Map<String, Any> = profileOperationParameters(
            profileOperation,
            stage = "started",
            outcome = "started",
        ) + ("is_retry" to isRetry)
    }

    data class ProfileOperationFailed(
        val profileOperation: ProfileOperation,
        val isRetry: Boolean,
        val reasonCode: String = "profile_operation_failed",
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_operation_failed"
        override val parameters: Map<String, Any> = profileOperationParameters(
            profileOperation,
            stage = "terminal",
            outcome = "failed",
        ) + mapOf("reason_code" to reasonCode, "is_retry" to isRetry)
    }

    data class ProfileOperationCancelled(
        val profileOperation: ProfileOperation,
        val entryPoint: String,
        val isRetry: Boolean? = null,
        val reasonCode: String = "user_cancelled",
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_operation_cancelled"
        override val parameters: Map<String, Any> = profileOperationParameters(
            profileOperation,
            stage = "terminal",
            outcome = "cancelled",
        ) + mapOf(
            "entry_point" to entryPoint,
            "reason_code" to reasonCode,
        ) + (isRetry?.let { mapOf("is_retry" to it) } ?: emptyMap())
    }

    data class ProfileDialogOpened(
        val profileOperation: ProfileOperation,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_operation_dialog_opened"
        override val parameters: Map<String, Any> = profileOperationParameters(
            profileOperation,
            stage = "presented",
            outcome = "shown",
        )
    }

    enum class ProfileNameValidationReason(val reasonCode: String) {
        DuplicateName("duplicate_name"),
    }

    data class ProfileNameValidationFailed(
        val profileOperation: ProfileOperation,
        val reason: ProfileNameValidationReason,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_name_validation_failed"
        override val parameters: Map<String, Any> = profileOperationParameters(
            profileOperation,
            stage = "validation",
            outcome = "rejected",
        ) + ("reason_code" to reason.reasonCode)
    }

    data class ProfileMenuOpened(
        val entryPoint: String,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_menu_opened"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "app_settings",
            "action" to "manage_profile",
            "operation" to "profile_menu",
            "entry_point" to entryPoint,
            "stage" to "presented",
            "outcome" to "shown",
        )
    }

    data class ProfileMenuDismissed(
        val entryPoint: String,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_menu_dismissed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "app_settings",
            "action" to "manage_profile",
            "operation" to "profile_menu",
            "entry_point" to entryPoint,
            "stage" to "terminal",
            "outcome" to "dismissed",
            "reason_code" to "dismiss_request",
        )
    }

    data class ProfileCreated(val isRetry: Boolean = false) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_created"
        override val parameters: Map<String, Any> = profileOperationParameters(
            ProfileOperation.Create,
            stage = "terminal",
            outcome = "succeeded",
        ) + ("is_retry" to isRetry)
    }

    data class ProfileDeleted(val isRetry: Boolean = false) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_deleted"
        override val parameters: Map<String, Any> = profileOperationParameters(
            ProfileOperation.Delete,
            stage = "terminal",
            outcome = "succeeded",
        ) + ("is_retry" to isRetry)
    }

    data class ProfileSwitched(val isRetry: Boolean = false) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_switched"
        override val parameters: Map<String, Any> = profileOperationParameters(
            ProfileOperation.Switch,
            stage = "terminal",
            outcome = "succeeded",
        ) + ("is_retry" to isRetry)
    }

    data class ProfileRenamed(val isRetry: Boolean = false) : AppSettingsAnalyticsEvent {
        override val name: String = "profile_renamed"
        override val parameters: Map<String, Any> = profileOperationParameters(
            ProfileOperation.Rename,
            stage = "terminal",
            outcome = "succeeded",
        ) + ("is_retry" to isRetry)
    }

    enum class SettingToggle(
        val settingName: String,
        val operation: String,
    ) {
        FileLogging("file_logging", "file_logging"),
        CrashOnlyLogging("crash_only_logging", "crash_only_logging"),
        OpenLastBookOnLaunch("open_last_book_on_launch", "open_last_book_on_launch"),
        ShowContinueReading("show_continue_reading", "show_continue_reading"),
    }

    data class SettingToggleFailed(
        val setting: SettingToggle,
        val isEnabled: Boolean,
        val isRetry: Boolean,
        val reasonCode: String = "preference_write_failed",
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "app_setting_toggle_failed"
        override val parameters: Map<String, Any> = settingToggleParameters(
            setting = setting,
            isEnabled = isEnabled,
            stage = "terminal",
            outcome = "failed",
            isRetry = isRetry,
        ) + ("reason_code" to reasonCode)
    }

    data class LogShareAttempted(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "log_share_attempted"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "share_logs",
            stage = "started",
            outcome = "started",
            isRetry = isRetry,
        )
    }

    data class LogShareUnavailable(val reasonCode: String, val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "log_share_unavailable"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "share_logs",
            stage = "terminal",
            outcome = "unavailable",
            reasonCode = reasonCode,
            isRetry = isRetry,
        )
    }

    data class LogShareFailed(val reasonCode: String, val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "log_share_failed"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "share_logs",
            stage = "terminal",
            outcome = "failed",
            reasonCode = reasonCode,
            isRetry = isRetry,
        )
    }

    data class LogShareCancelled(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "log_share_cancelled"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "share_logs",
            stage = "terminal",
            outcome = "cancelled",
            isRetry = isRetry,
        )
    }

    /** The chooser was closed without choosing an app. */
    data class LogShareChooserDismissed(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "log_share_chooser_dismissed"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "share_logs",
            stage = "chooser_result",
            outcome = "dismissed",
            isRetry = isRetry,
        )
    }

    /** An app was chosen in the chooser; never its identity, and no claim that anything was sent. */
    data class LogShareAppChosen(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "log_share_app_chosen"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "share_logs",
            stage = "chooser_result",
            outcome = "app_chosen",
            isRetry = isRetry,
        )
    }

    data class LogsClearAttempted(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "logs_clear_attempted"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "clear_logs",
            stage = "started",
            outcome = "started",
            isRetry = isRetry,
        )
    }

    data class LogsClearFailed(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "logs_clear_failed"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "clear_logs",
            stage = "terminal",
            outcome = "failed",
            reasonCode = "logs_clear_failed",
            isRetry = isRetry,
        )
    }

    data class LogsClearCancelled(val isRetry: Boolean) : AppSettingsAnalyticsEvent {
        override val name: String = "logs_clear_cancelled"
        override val parameters: Map<String, Any> = appSettingsLogOperationParameters(
            action = "clear_logs",
            stage = "terminal",
            outcome = "cancelled",
            isRetry = isRetry,
        )
    }

    data class CurrentBookClearAttempted(
        val isRetry: Boolean,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "current_book_clear_attempted"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "app_settings",
            "action" to "clear_current_book",
            "operation" to "clear_current_book",
            "stage" to "started",
            "outcome" to "started",
            "is_retry" to isRetry,
        )
    }

    data class CurrentBookClearFailed(
        val isRetry: Boolean,
    ) : AppSettingsAnalyticsEvent {
        override val name: String = "current_book_clear_failed"
        override val parameters: Map<String, Any> = mapOf(
            "screen" to "app_settings",
            "action" to "clear_current_book",
            "operation" to "clear_current_book",
            "stage" to "terminal",
            "outcome" to "failed",
            "reason_code" to "current_book_clear_failed",
            "is_retry" to isRetry,
        )
    }

    companion object {
        private fun appSettingsLogOperationParameters(
            action: String,
            stage: String,
            outcome: String,
            reasonCode: String? = null,
            isRetry: Boolean,
        ): Map<String, Any> = buildMap {
            put("screen", "app_settings")
            put("action", action)
            put("operation", action)
            put("stage", stage)
            put("outcome", outcome)
            reasonCode?.let { put("reason_code", it) }
            put("is_retry", isRetry)
        }

        private fun profileOperationParameters(
            operation: ProfileOperation,
            stage: String,
            outcome: String,
        ): Map<String, Any> = mapOf(
            "screen" to "app_settings",
            "action" to operation.action,
            "operation" to operation.operation,
            "stage" to stage,
            "outcome" to outcome,
        )

        private fun settingToggleParameters(
            setting: SettingToggle,
            isEnabled: Boolean,
            stage: String,
            outcome: String,
            isRetry: Boolean,
        ): Map<String, Any> = mapOf(
            "screen" to "app_settings",
            "action" to "toggle_setting",
            "operation" to setting.operation,
            "setting_name" to setting.settingName,
            "is_enabled" to isEnabled,
            "stage" to stage,
            "outcome" to outcome,
            "is_retry" to isRetry,
        )
    }
}

/**
 * Statistics screen related analytics events.
 */
sealed interface StatisticsAnalyticsEvent : AnalyticsEvent {

    data class StatisticsLoadAttempted(
        val action: String,
        val isRetry: Boolean,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_load_attempted"
        override val parameters: Map<String, Any> = statisticsLoadParameters(
            action = action,
            stage = "started",
            outcome = "started",
            isRetry = isRetry,
        )
    }

    data class StatisticsLoadSucceeded(
        val action: String,
        val isRetry: Boolean,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_load_succeeded"
        override val parameters: Map<String, Any> = statisticsLoadParameters(
            action = action,
            stage = "terminal",
            outcome = "succeeded",
            isRetry = isRetry,
        )
    }

    data class StatisticsLoadFailed(
        val action: String,
        val isRetry: Boolean,
        val reasonCode: String,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_load_failed"
        override val parameters: Map<String, Any> = statisticsLoadParameters(
            action = action,
            stage = "terminal",
            outcome = "failed",
            isRetry = isRetry,
            reasonCode = reasonCode,
        )
    }

    data class StatisticsDetailLoadAttempted(
        val action: String,
        val detailType: String,
        val period: String? = null,
        val isRetry: Boolean,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_detail_load_attempted"
        override val parameters: Map<String, Any> = statisticsDetailLoadParameters(
            action = action,
            detailType = detailType,
            period = period,
            stage = "started",
            outcome = "started",
            isRetry = isRetry,
        )
    }

    data class StatisticsDetailLoadSucceeded(
        val action: String,
        val detailType: String,
        val period: String? = null,
        val isRetry: Boolean,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_detail_load_succeeded"
        override val parameters: Map<String, Any> = statisticsDetailLoadParameters(
            action = action,
            detailType = detailType,
            period = period,
            stage = "terminal",
            outcome = "succeeded",
            isRetry = isRetry,
        )
    }

    data class StatisticsDetailLoadFailed(
        val action: String,
        val detailType: String,
        val period: String? = null,
        val isRetry: Boolean,
        val reasonCode: String,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_detail_load_failed"
        override val parameters: Map<String, Any> = statisticsDetailLoadParameters(
            action = action,
            detailType = detailType,
            period = period,
            stage = "terminal",
            outcome = "failed",
            isRetry = isRetry,
            reasonCode = reasonCode,
        )
    }

    data class StatisticsDetailLoadCancelled(
        val action: String,
        val detailType: String,
        val period: String? = null,
        val isRetry: Boolean,
        val reasonCode: String,
    ) : StatisticsAnalyticsEvent {
        override val name: String = "statistics_detail_load_cancelled"
        override val parameters: Map<String, Any> = statisticsDetailLoadParameters(
            action = action,
            detailType = detailType,
            period = period,
            stage = "terminal",
            outcome = "cancelled",
            isRetry = isRetry,
            reasonCode = reasonCode,
        )
    }
}

private fun statisticsLoadParameters(
    action: String,
    stage: String,
    outcome: String,
    isRetry: Boolean,
    reasonCode: String? = null,
): Map<String, Any> = buildMap {
    put("screen", "statistics")
    put("action", action)
    put("operation", "statistics_load")
    put("stage", stage)
    put("outcome", outcome)
    put("is_retry", isRetry)
    reasonCode?.let { put("reason_code", it) }
}

private fun statisticsDetailLoadParameters(
    action: String,
    detailType: String,
    period: String?,
    stage: String,
    outcome: String,
    isRetry: Boolean,
    reasonCode: String? = null,
): Map<String, Any> = buildMap {
    put("screen", "statistics")
    put("action", action)
    put("operation", "statistics_detail_load")
    put("detail_type", detailType)
    period?.let { put("period", it) }
    put("stage", stage)
    put("outcome", outcome)
    put("is_retry", isRetry)
    reasonCode?.let { put("reason_code", it) }
}

/**
 * Network-related analytics events for debugging connectivity issues.
 */
sealed interface NetworkAnalyticsEvent : AnalyticsEvent {

    /**
     * Tracks network request failures - helps identify connectivity patterns and server issues.
     * The endpoint is the API path (e.g., "/api/v2/books/positions") without the base URL for privacy.
     */
    data class NetworkRequestFailed(
        val endpoint: String,
        val errorType: String,
        val isTimeout: Boolean,
        val isConnectivity: Boolean,
        val statusCode: Int? = null,
        /** Failures of this kind held back since the last event sent (NetworkFailureThrottle); 0 sends nothing. */
        val suppressedCount: Int = 0,
    ) : NetworkAnalyticsEvent {
        override val name: String = "network_request_failed"
        override val parameters: Map<String, Any> = buildMap {
            put("endpoint", endpoint)
            put("error_type", errorType)
            put("is_timeout", isTimeout)
            put("is_connectivity", isConnectivity)
            statusCode?.let { put("status_code", it) }
            if (suppressedCount > 0) put("suppressed_count", suppressedCount.toLong())
        }
    }
}
