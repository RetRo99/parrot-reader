package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.PaywallPurchase
import com.retro99.onboarding.domain.PurchaseResult
import com.retro99.onboarding.domain.PurchaseState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Runs the store purchase (spec 9) over the pure [PaywallPurchase] states; [onSuccess] runs only after a purchase went through. */
class PlanPurchaseModel(private val scope: CoroutineScope, private val onPurchase: suspend (String) -> PurchaseResult) {
    private val _state = MutableStateFlow<PurchaseState>(PurchaseState.Idle)
    val state: StateFlow<PurchaseState> get() = _state

    private var generation = 0

    /** The person left the plan step: forget the purchase in flight; its late result is ignored. */
    fun cancel() {
        generation++
        _state.value = PurchaseState.Idle
    }

    fun buy(planId: String, onSuccess: (String) -> Unit) {
        if (_state.value is PurchaseState.Pending) return
        _state.value = PaywallPurchase.start(_state.value, planId)
        val mine = generation
        scope.launch {
            val result = try {
                onPurchase(planId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PurchaseResult.Failed
            }
            if (mine != generation) return@launch
            _state.value = PaywallPurchase.finish(_state.value, result)
            if (result == PurchaseResult.Success) onSuccess(planId)
        }
    }
}
