package com.retro99.translations

/** What a string that sounds like Parrot Cloud holds books or audio does while book storage is off. */
internal sealed interface StorageCopyDecision {
    /** True for sync only (progress, settings, sign-in, names). */
    data class SyncOk(val reason: String) : StorageCopyDecision

    /** Not shown while off; [gate] names the place that hides it. */
    data class Hide(val gate: String) : StorageCopyDecision

    /** A sync-only wording [target] shows instead. */
    data class Variant(val target: String) : StorageCopyDecision

    /** Cannot show while off; [reason] says why. */
    data class UnreachableOff(val reason: String) : StorageCopyDecision
}

private fun group(decision: StorageCopyDecision, vararg keys: String): List<Pair<String, StorageCopyDecision>> =
    keys.map { it to decision }


/**
 * Every string whose key or text mentions Parrot Cloud, cloud, upload, backup, storage, quota or
 * "in your account", with what it does while book storage is off. The reasons are the inventory in
 * docs/manual-qa-evidence/2026-11-12/cloud-sync-only/NOTES.md. A new such string fails
 * [StorageCopyClassificationTest] until it is added here.
 */
internal val storageCopyDecisions: Map<String, StorageCopyDecision> = buildList {
    addAll(group(
        StorageCopyDecision.SyncOk("Restores the default reader menu choices in the open settings draft."),
        "selection_menu_restore",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Setup's start screen: the Parrot Cloud sign-in button, and signing in brings back reading places, bookmarks and settings; no book or audio storage is promised"),
        "onboarding_start_line", "onboarding_start_signin",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Onboarding tips: the Parrot Cloud name, sign-in and the sync of progress, bookmarks and settings; no book or audio storage is promised"),
        "onboarding_tip_tour_you", "onboarding_tip_cloud_title", "onboarding_tip_cloud_line", "onboarding_tip_cloud_sign_in",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("The first-book result identifies the imported copy on the device or in the browser"),
        "library_first_storage_device", "library_first_storage_browser",
    ))
    addAll(group(
        StorageCopyDecision.Hide("Library first-book confirmation only shows the upload note when supportsCloudBackup is true"),
        "library_first_cloud",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Saved marks and vocabulary sync as small user data; this action opens Sync & sources, not book storage"),
        "saved_a9_restore",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Sync card line for a change (book, history or link decision) that Parrot Cloud refused for good: sync, not file storage"),
        "parrot_cloud_changes_refused",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("The own-voice recording (about 220 KB) syncs through Parrot Cloud like a setting; no book or prepared audio is stored"),
        "reader_own_voice_delete_body", "reader_own_voice_sync_failed", "reader_own_voice_licence_text",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Your own speech server: says the address and key stay on this phone and only the model and voice follow the account (as a fingerprint of the address); no book or audio is stored in Parrot Cloud"),
        "endpoint_key_help", "endpoint_sync_note",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Ask this book talks about the reader's own AI service (a cloud model is an option); nothing here is Parrot Cloud storage"),
        "ask_not_set_body", "ask_key_help",
    ))
    addAll(group(
        StorageCopyDecision.Hide("EditDetailsScreen SourceNote (showCloudEditNote)"),
        "edit_details_cloud_note_title",
        "edit_details_cloud_note_body",
    ))
    addAll(group(
        StorageCopyDecision.Hide("Parrot Cloud row and heading on the detail page and the manage sheet (showCloudLocations)"),
        "book_detail_cloud",
        "narrated_not_in_cloud",
        "book_detail_cloud_available",
    ))
    addAll(group(
        StorageCopyDecision.Hide("Upload and backup flow: its entry points (shelf note card, selection sheet, bulk, detail Add/Replace, auto-add prompt, Parrot Cloud screen row) are gated by cloudBackupOffered, libraryMediaActions, the coordinator and cloudScreenCopy"),
        "cloud_backup_button",
        "cloud_backup_title",
        "cloud_backup_attestation_checkbox",
        "cloud_backup_autobackup_prompt_title",
        "cloud_backup_autobackup_prompt_body",
        "cloud_backup_autobackup_prompt_body_named",
        "cloud_backup_import_upload",
        "cloud_backup_autobackup_enable",
        "cloud_backup_autobackup_not_now",
        "cloud_backup_confirm",
        "cloud_backup_queued",
        "cloud_backup_progress",
        "cloud_backup_finishing",
        "cloud_backup_failed",
        "parrot_cloud_uploads_failed",
        "parrot_cloud_pen_ink_local_only",
        "cloud_backup_reason_file_exists",
        "cloud_backup_reason_quota_exceeded",
        "cloud_backup_reason_content_blocked",
        "cloud_backup_reason_protected_file",
        "cloud_backup_reason_narrated_edition",
        "cloud_backup_reason_attestation_required",
        "cloud_backup_reason_verify_failed",
        "cloud_backup_reason_sync_off",
        "cloud_backup_reason_profile_not_linked",
        "cloud_backup_reason_generic",
        "cloud_backup_reason_uploads_not_enabled",
        "cloud_backup_reason_file_too_large",
        "cloud_backup_reason_backups_suspended",
        "cloud_backup_retry",
        "cloud_backup_replace_button",
        "cloud_backup_replace_title",
        "cloud_backup_replace_message",
        "cloud_backup_replacing",
        "cloud_backup_unknown_state",
        "cloud_backup_note_add_count",
        "cloud_backup_note_add_count_web",
        "cloud_backup_note_add_count_one",
        "cloud_backup_note_add_count_one_web",
        "cloud_backup_note_dismiss",
        "cloud_backup_selection_title",
        "cloud_backup_selection_subtitle",
        "cloud_backup_selection_subtitle_web",
        "cloud_backup_selection_book_count",
        "cloud_backup_selection_book_count_web",
        "cloud_backup_selection_book_count_one",
        "cloud_backup_selection_book_count_one_web",
        "cloud_backup_selection_select_none",
        "cloud_backup_selection_select_all",
        "cloud_backup_selection_summary",
        "cloud_backup_selection_summary_one",
        "cloud_backup_selection_not_enough_space",
        "cloud_backup_selection_mobile_data",
        "cloud_backup_selection_storage_unavailable",
        "cloud_backup_selection_add_one",
        "cloud_backup_selection_add_count",
        "cloud_backup_selection_snackbar_one",
        "cloud_backup_selection_snackbar_count",
        "cloud_backup_selection_view",
        "cloud_backup_all_message",
    ))
    addAll(group(
        StorageCopyDecision.Hide("auto-add row and consent follow cloudScreenCopy.showAutoBackup"),
        "parrot_cloud_automatic_books",
        "parrot_cloud_automatic_books_helper",
        "parrot_cloud_upload_consent",
    ))
    addAll(group(
        StorageCopyDecision.Hide("chapter audio queue sub line (chapterAudioQueueUi bookStorageEnabled)"),
        "reader_tts_queue_from_cloud",
    ))
    addAll(group(
        StorageCopyDecision.Hide("cloudScreenCopy.booksBenefit null while off"),
        "parrot_cloud_benefit_books",
    ))
    addAll(group(
        StorageCopyDecision.Hide("cloudScreenCopy.storageBenefit null while off"),
        "parrot_cloud_benefit_storage",
    ))
    addAll(group(
        StorageCopyDecision.Hide("detail primary button (showUploadWait)"),
        "book_detail_upload_wait",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Connect Dropbox row hint: names the permission page; says nothing about stored books or audio (QA-BUG-2358)"),
        "dropbox_ask_more_hint",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("line beside Sign out: books stay on this phone is true with book storage off too (QA-BUG-2361)"),
        "parrot_cloud_books_stay",
        "parrot_cloud_books_stay_web",
    ))
    addAll(group(
        StorageCopyDecision.Hide("prepared chapter row: no cloud line, progress row or cloud wording in the delete dialog while off (preparedChapterCloudUi, preparedChapterCloudProgressRow, preparedChapterDeleteDialog)"),
        "reader_tts_prepared_chapter_delete_message_cloud",
        "reader_tts_prepared_chapter_delete_message_in_cloud",
        "reader_tts_prepared_cloud_backed_up",
        "reader_tts_prepared_cloud_queued",
        "reader_tts_prepared_cloud_uploading",
        "reader_tts_prepared_cloud_waiting_wifi",
        "reader_tts_prepared_cloud_uploads_off",
        "reader_tts_prepared_cloud_auto_books_off",
        "reader_tts_prepared_cloud_turn_on",
        "reader_tts_prepared_cloud_settings",
        "reader_tts_prepared_cloud_waiting_book",
        "reader_tts_prepared_cloud_waiting_books",
        "reader_tts_prepared_cloud_storage_full",
        "reader_tts_prepared_cloud_retrying",
        "reader_tts_prepared_cloud_failed",
        "reader_tts_prepared_cloud_not_allowed",
        "reader_tts_prepared_cloud_manage_storage",
        "reader_tts_prepared_cloud_available",
        "reader_tts_prepared_cloud_available_other",
        "reader_tts_prepared_cloud_available_other_voice",
        "reader_tts_prepared_cloud_getting",
        "reader_tts_prepared_cloud_getting_body",
        "reader_tts_prepared_cloud_progress",
        "reader_tts_prepared_cloud_download",
        "reader_tts_prepared_cloud_downloading",
        "reader_tts_prepared_cloud_installing",
        "reader_tts_prepared_cloud_download_failed_network",
        "reader_tts_prepared_cloud_download_failed_space",
        "reader_tts_prepared_cloud_download_failed_rejected",
        "reader_tts_prepared_cloud_download_failed_gone",
    ))
    addAll(group(
        StorageCopyDecision.Hide("rows inside CloudLocations (showCloudLocations): restore progress and report notices"),
        "cloud_download_queued",
        "cloud_download_progress",
        "cloud_download_finishing",
        "cloud_download_failed",
        "cloud_download_reason_unavailable",
        "cloud_download_reason_content_blocked",
        "cloud_content_removed_notice",
        "cloud_content_removed_notice_no_copy",
        "cloud_content_notice_dismiss",
        "cloud_content_notice_dismiss_failed",
        "cloud_download_reason_verify_failed",
        "cloud_download_reason_generic",
        "cloud_download_retry",
    ))
    addAll(group(
        StorageCopyDecision.Hide("sign-out copy options and the kept-books line follow cloudScreenCopy.showStorage and showKeptCopies"),
        "parrot_cloud_sign_out_remove",
        "parrot_cloud_sign_out_remove_hint",
        "parrot_cloud_sign_out_kept",
    ))
    addAll(group(
        StorageCopyDecision.Hide("sign-out unsynced list: Books and Prepared audio lines hidden while off (showBookPendingKind, showAudioPendingKind)"),
        "parrot_cloud_kind_books",
        "parrot_cloud_kind_prepared_audio",
    ))
    addAll(group(
        StorageCopyDecision.Hide("smart shelf Source choices leave out Parrot Cloud while off (smartOptions)"),
        "shelves_smart_source_cloud",
    ))
    addAll(group(
        StorageCopyDecision.Hide("storage card and quota are inside cloudScreenCopy.showStorage"),
        "cloud_storage_usage_title",
        "parrot_cloud_account_storage",
        "parrot_cloud_storage_used",
        "parrot_cloud_storage_books",
        "parrot_cloud_storage_prepared_audio",
        "parrot_cloud_storage_accessibility",
        "parrot_cloud_storage_over_limit",
        "parrot_cloud_storage_unavailable",
    ))
    addAll(group(
        StorageCopyDecision.Hide("sync progress for file phases uses the changes wording while off (cloudScreenCopy.fileProgressCountsChanges and syncProgressPlural)"),
        "parrot_cloud_books_progress",
    ))
    addAll(group(
        StorageCopyDecision.Hide("web upload button follows supportsCloudBackup (cloudBackupOffered)"),
        "web_library_upload_selected",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Recap feature: its own consent and legal disclosure; stores recap text, not books or audio; independent of the flag"),
        "recap_privacy_results_body",
        "recap_privacy_results",
        "recap_legal_excerpts",
        "recap_legal_summaries",
        "recap_legal_withdrawal",
        "recap_legal_existing",
        "recap_off_disclosure",
        "recap_consent_body",
        "recap_signed_out",
        "settings_cloud_recaps_title",
        "settings_cloud_recaps_sign_in_hint",
        "statistics_recap_turn_on_hint",
        "statistics_recap_waiting_opt_in",
        "statistics_recap_queued",
        "statistics_recap_sign_in",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("account and sync status names"),
        "servers_open_sync_backup",
        "web_site_account_signed_out",
        "web_site_cloud",
        "web_site_cloud_row_synced",
        "web_site_cloud_row_offline",
        "web_site_cloud_row_problem",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Home's cloud note: asks to sign in to the account; says nothing about stored books or audio"),
        "home_cloud_note_sign_in",
        "home_cloud_note_sign_in_again",
        "home_cloud_note_sign_in_description",
        "home_cloud_note_sign_in_again_description",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("Pair with audiobook: speech runs on the phone and says nothing is uploaded; no book or audio goes to Parrot Cloud; independent of the flag"),
        "pair_privacy",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("device storage or iCloud backup exclusion, not Parrot Cloud"),
        "reader_tts_storage",
        "reader_tts_stall_offer_low_storage",
        "reader_tts_prepared_audio_total_ios",
        "reader_voices_pack_wifi_note",
        "reader_voices_pack_icloud_note",
        "catalogue_failure_storage",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("WebDAV copy names Nextcloud and ownCloud, the user's own servers; nothing here is Parrot Cloud storage"),
        "webdav_type_description",
        "webdav_address_helper",
        "webdav_error_web_page",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("local logs"),
        "app_settings_clear_logs_description",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("names Parrot Cloud as a sign-in, no storage claim"),
        "welcome_parrot_cloud",
        "welcome_use_cloud_accessibility",
        "welcome_cloud_sign_in_accessibility",
        "catalogue_sign_out_everything_body",
    ))
    add("settings_sign_out_cloud_only" to StorageCopyDecision.Hide("CatalogueSignOutEverythingDialog: hasCloud && LocalCloudBookStorageEnabled"))
    addAll(group(
        StorageCopyDecision.SyncOk("new sync-only wording; names no upload, backup or storage of books or audio"),
        "parrot_cloud_syncs_sync_only",
        "parrot_cloud_sign_out_body_sync_only",
        "parrot_cloud_sign_out_body_sync_only_web",
        "parrot_cloud_delete_message_sync_only",
        "parrot_cloud_delete_message_sync_only_web",
        "cloud_account_tos_checkbox_sync_only",
        "servers_empty_body_sync_only",
        "cloud_account_link_profile_description_sync_only",
        "cloud_account_sync_not_enabled_sync_only",
        "parrot_cloud_account_suspended_sync_only",
        "parrot_cloud_sync_storage_limit_sync_only",
        "parrot_cloud_sync_storage_limit_sync_only_web",
        "web_landing_body_sync_only",
        "web_landing_point_android_sync_only",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("place in each book syncs, never files"),
        "dropbox_ask_point_4",
        "dropbox_ask_point_5",
        "dropbox_note_body",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("progress, shelves, notes and settings sync"),
        "app_settings_sync_backup",
        "app_settings_sync_backup_description",
        "settings_sync_backup_subtitle",
        "settings_scope_sync",
        "settings_scope_sync_signed_out",
        "positions_restored",
        "saved_sync_failed",
        "saved_sync_synced",
        "saved_sync_synced_ago",
        "saved_sync_syncing",
        "shelves_new_helper",
        "shelves_new_helper_synced",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("sign-in, password, sync status and error text; names no books or audio"),
        "cloud_account_title",
        "cloud_account_email_label",
        "cloud_account_email_invalid",
        "cloud_account_password_label",
        "cloud_account_sign_in",
        "cloud_account_create_account",
        "cloud_account_verification_message",
        "cloud_account_link_pending",
        "cloud_account_sign_out",
        "cloud_account_delete_confirm",
        "cloud_account_delete_reauthentication_required",
        "cloud_account_reauthentication_required",
        "cloud_account_refresh_unavailable",
        "cloud_account_profile_already_linked",
        "cloud_account_not_configured",
        "cloud_account_generic_error",
        "cloud_account_link_profile_title",
        "cloud_account_link_profile",
        "cloud_account_sync_now",
        "cloud_account_terms_link",
        "cloud_account_privacy_link",
        "parrot_cloud_restoring",
        "parrot_cloud_benefit_progress",
        "parrot_cloud_email_placeholder",
        "parrot_cloud_credentials_error",
        "parrot_cloud_weak_password",
        "parrot_cloud_email_registered",
        "parrot_cloud_password_helper",
        "parrot_cloud_signing_in",
        "parrot_cloud_creating",
        "parrot_cloud_or",
        "parrot_cloud_google",
        "parrot_cloud_new_account",
        "parrot_cloud_existing_account",
        "parrot_cloud_create_link",
        "parrot_cloud_free",
        "parrot_cloud_signup_closed",
        "parrot_cloud_forgot_password",
        "parrot_cloud_reset_title",
        "parrot_cloud_reset_body",
        "parrot_cloud_reset_request_again",
        "parrot_cloud_reset_send",
        "parrot_cloud_reset_sending",
        "parrot_cloud_reset_sent",
        "parrot_cloud_new_password_title",
        "parrot_cloud_new_password_label",
        "parrot_cloud_new_password_repeat",
        "parrot_cloud_new_password_short",
        "parrot_cloud_new_password_mismatch",
        "parrot_cloud_new_password_same",
        "parrot_cloud_new_password_save",
        "parrot_cloud_new_password_saving",
        "parrot_cloud_new_password_saved",
        "parrot_cloud_new_password_expired",
        "parrot_cloud_connected_account",
        "parrot_cloud_all_synced",
        "parrot_cloud_cant_sync",
        "parrot_cloud_ready_to_sync",
        "parrot_cloud_changes_progress",
        "parrot_cloud_changes_syncing",
        "parrot_cloud_changes_received",
        "parrot_cloud_try_again",
        "parrot_cloud_offline_sync",
        "parrot_cloud_offline_sync_web",
        "parrot_cloud_offline_sign_in",
        "parrot_cloud_sync_timeout",
        "parrot_cloud_sync_timeout_web",
        "parrot_cloud_sync_authentication",
        "parrot_cloud_sync_authentication_web",
        "parrot_cloud_sync_error",
        "parrot_cloud_sync_error_web",
        "parrot_cloud_sync_daily_limit",
        "parrot_cloud_sync_daily_limit_web",
        "parrot_cloud_changes_waiting",
        "parrot_cloud_progress_conflicts",
        "parrot_cloud_progress_conflict_titles_more",
        "parrot_cloud_syncing",
        "parrot_cloud_everything_synced",
        "parrot_cloud_sync_remaining",
        "parrot_cloud_sync_lost_on_sign_out",
        "parrot_cloud_sync_lost_on_sign_out_unsent",
        "parrot_cloud_sync_remaining_offline",
        "parrot_cloud_sync_remaining_failed",
        "parrot_cloud_kind_reading_history",
        "parrot_cloud_kind_reading_positions",
        "parrot_cloud_kind_saved_items",
        "parrot_cloud_kind_settings",
        "parrot_cloud_sign_out_title",
        "parrot_cloud_sign_out_anyway",
        "parrot_cloud_sync_first",
        "parrot_cloud_sign_out_pending",
        "parrot_cloud_sign_out_pending_tail",
        "parrot_cloud_sign_out_pending_tail_web",
        "parrot_cloud_delete_link",
        "parrot_cloud_delete_title",
        "parrot_cloud_delete_field",
        "parrot_cloud_not_synced",
        "parrot_cloud_synced_now",
        "parrot_cloud_synced_minute",
        "parrot_cloud_synced_minutes",
        "parrot_cloud_synced_hour",
        "parrot_cloud_synced_hours",
        "parrot_cloud_synced_date",
        "parrot_cloud_synced_yesterday",
        "parrot_cloud_bytes",
        "parrot_cloud_kilobytes",
        "parrot_cloud_megabytes",
        "parrot_cloud_gigabytes",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("token is kept on the device only"),
        "readwise_token_helper",
        "readwise_token_helper_web",
        "hardcover_token_helper",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("make-an-audiobook upload goes to the person's Audiobookshelf server, not Parrot Cloud"),
        "m4b_upload",
        "m4b_no_upload_permission",
        "m4b_step_uploading",
        "m4b_done_uploaded",
    ))
    addAll(group(
        StorageCopyDecision.SyncOk("web browser-local storage"),
        "settings_storage_note",
        "settings_storage_may_clear",
    ))
    addAll(group(
        StorageCopyDecision.UnreachableOff("Copy to Parrot Cloud target is absent while off (parrotCloudTarget gets parrotActive && flag); a copy already made earlier is QA-BUG-0119"),
        "copy_to_ebook_only",
        "copy_to_audiobook_not_yet",
        "copy_to_sign_in",
        "copy_formats_no_audiobook",
        "copy_rights_line",
    ))
    addAll(group(
        StorageCopyDecision.UnreachableOff("only a book with a Parrot Cloud copy uploaded earlier; nothing creates one while off (QA-BUG-0119: such a copy still shows this)"),
        "library_remove_from_parrot_button",
        "library_remove_from_parrot_title",
        "library_remove_from_parrot_message_keep_local",
        "library_remove_from_parrot_message",
        "book_detail_cloud_delete_caption",
    ))
    addAll(group(
        StorageCopyDecision.UnreachableOff("only books with a Parrot Cloud copy uploaded earlier (QA-BUG-0119)"),
        "books_bulk_delete_cloud",
        "books_bulk_delete_cloud_web",
    ))
    addAll(group(
        StorageCopyDecision.UnreachableOff("prepared-audio list screen: its only entry is the storage card, hidden while off"),
        "parrot_cloud_audio_summary",
        "parrot_cloud_audio_being_removed",
        "parrot_cloud_audio_cloud_only",
        "parrot_cloud_audio_cloud_only_web",
        "parrot_cloud_audio_group_in_cloud",
        "parrot_cloud_audio_group_deleted",
        "parrot_cloud_audio_row_meta",
        "parrot_cloud_audio_delete_action",
        "parrot_cloud_audio_removing",
        "parrot_cloud_audio_unknown_book",
        "parrot_cloud_audio_delete_title",
        "parrot_cloud_audio_delete_removes",
        "parrot_cloud_audio_delete_stays",
        "parrot_cloud_audio_delete_stays_web",
        "parrot_cloud_audio_delete_deleted_stays",
        "parrot_cloud_audio_delete_deleted_stays_web",
        "parrot_cloud_audio_delete_backup_stops",
        "parrot_cloud_audio_delete_confirm",
        "parrot_cloud_audio_delete_failed",
        "parrot_cloud_audio_empty_title",
        "parrot_cloud_audio_empty_body",
        "parrot_cloud_audio_load_failed",
        "parrot_cloud_audio_signed_out_title",
        "parrot_cloud_audio_signed_out_body",
    ))
    addAll(group(
        StorageCopyDecision.UnreachableOff("unused in code"),
        "cloud_account_delete",
    ))
    add("reader_tts_prepared_audio_note" to StorageCopyDecision.Variant("reader_tts_prepared_audio_note_sync_only"))
    add("reader_tts_prepared_audio_delete_all_message" to StorageCopyDecision.Variant("reader_tts_prepared_audio_delete_all_message_sync_only"))
    add("cloud_account_sync_not_enabled" to StorageCopyDecision.Variant("cloud_account_sync_not_enabled_sync_only"))
    add("cloud_account_link_profile_description" to StorageCopyDecision.Variant("cloud_account_link_profile_description_sync_only"))
    add("cloud_account_tos_checkbox" to StorageCopyDecision.Variant("cloud_account_tos_checkbox_sync_only"))
    add("web_landing_body" to StorageCopyDecision.Variant("web_landing_body_sync_only"))
    add("web_landing_point_android" to StorageCopyDecision.Variant("web_landing_point_android_sync_only"))
    add("reader_tts_voice_missing_prepared_sub" to StorageCopyDecision.Variant("reader_tts_voice_missing_prepared_sub_sync_only"))
    add("servers_intro" to StorageCopyDecision.Variant("servers_intro_sync_only"))
    add("servers_empty_body" to StorageCopyDecision.Variant("servers_empty_body_sync_only"))
    add("parrot_cloud_syncs" to StorageCopyDecision.Variant("parrot_cloud_syncs_sync_only"))
    add("parrot_cloud_account_suspended" to StorageCopyDecision.Variant("parrot_cloud_account_suspended_sync_only"))
    add("parrot_cloud_sync_storage_limit" to StorageCopyDecision.Variant("parrot_cloud_sync_storage_limit_sync_only"))
    add("parrot_cloud_sync_storage_limit_web" to StorageCopyDecision.Variant("parrot_cloud_sync_storage_limit_sync_only_web"))
    add("parrot_cloud_storage_almost_full" to StorageCopyDecision.Variant("parrot_cloud_sync_storage_limit_sync_only"))
    add("parrot_cloud_sign_out_body" to StorageCopyDecision.Variant("parrot_cloud_sign_out_body_sync_only"))
    add("parrot_cloud_sign_out_body_web" to StorageCopyDecision.Variant("parrot_cloud_sign_out_body_sync_only_web"))
    add("parrot_cloud_delete_message" to StorageCopyDecision.Variant("parrot_cloud_delete_message_sync_only"))
    add("parrot_cloud_delete_message_web" to StorageCopyDecision.Variant("parrot_cloud_delete_message_sync_only_web"))
    add("web_offline_text" to StorageCopyDecision.Variant("web_offline_text_sync_only"))
}.toMap()
