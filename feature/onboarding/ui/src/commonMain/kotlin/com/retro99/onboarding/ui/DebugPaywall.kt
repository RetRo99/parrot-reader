package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.DebugPaywall
import com.retro99.onboarding.domain.PaywallConfig
import com.retro99.onboarding.domain.PaywallPlan
import com.retro99.onboarding.domain.PurchaseResult
import kotlinx.coroutines.delay

/** Release has no paywall (Off): the config is empty and disabled. A debug switch turns it on with two placeholder plans. */
fun debugPaywallConfig(mode: DebugPaywall): PaywallConfig =
    if (mode == DebugPaywall.Off) PaywallConfig()
    else PaywallConfig(enabled = true, plans = listOf(PaywallPlan("free", "Parrot"), PaywallPlan("plus", "Parrot Plus")))

/** The store is out of scope: a debug-only fake that answers after a moment. Off never buys anything. */
fun debugPurchase(mode: DebugPaywall): suspend (String) -> PurchaseResult = {
    delay(800)
    when (mode) {
        DebugPaywall.Success -> PurchaseResult.Success
        DebugPaywall.Cancel -> PurchaseResult.Cancelled
        DebugPaywall.Reject, DebugPaywall.Off -> PurchaseResult.Failed
    }
}
