package com.retro99.analytics.api

/**
 * The billing funnel (QA-BUG-3301): offer shown, purchase started and its outcome, and quota refusals.
 * `plan` is a known plan id (free, plus, other); no prices, no store ids, no account ids.
 */
sealed interface BillingAnalyticsEvent : AnalyticsEvent {
    /** Parrot Cloud (or the recap service) refused an action because a quota is used up. */
    data class LimitReached(val limitType: String) : BillingAnalyticsEvent {
        override val name = "limit_reached"
        override val parameters: Map<String, Any> = mapOf("limit_type" to limitType)

        companion object {
            const val CLOUD_STORAGE = "cloud_storage"
            const val CLOUD_SYNC_DAILY = "cloud_sync_daily"
            const val RECAP_DAILY = "recap_daily"
            const val SAVED_ITEMS = "saved_items"
        }
    }

    /** The paid-tier offer was shown; [trigger] is limit_reached, feature_locked, settings or onboarding. */
    data class PaywallViewed(val trigger: String) : BillingAnalyticsEvent {
        override val name = "paywall_viewed"
        override val parameters: Map<String, Any> = mapOf("trigger" to trigger)
    }

    data class PurchaseStarted(val plan: String) : BillingAnalyticsEvent {
        override val name = "purchase_started"
        override val parameters: Map<String, Any> = mapOf("plan" to plan)
    }

    data class PurchaseCompleted(val plan: String) : BillingAnalyticsEvent {
        override val name = "purchase_completed"
        override val parameters: Map<String, Any> = mapOf("plan" to plan)
    }

    data class PurchaseFailed(val plan: String) : BillingAnalyticsEvent {
        override val name = "purchase_failed"
        override val parameters: Map<String, Any> = mapOf("plan" to plan)
    }

    data class PurchaseCancelled(val plan: String) : BillingAnalyticsEvent {
        override val name = "purchase_cancelled"
        override val parameters: Map<String, Any> = mapOf("plan" to plan)
    }
}
