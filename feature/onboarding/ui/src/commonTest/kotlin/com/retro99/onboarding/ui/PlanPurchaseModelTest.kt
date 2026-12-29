package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.PurchaseResult
import com.retro99.onboarding.domain.PurchaseState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class PlanPurchaseModelTest {
    private val bought = mutableListOf<String>()

    private val logged = mutableListOf<String>()

    private fun TestScope.model(result: suspend (String) -> PurchaseResult) =
        PlanPurchaseModel(this, { logged += "${it.name}:${it.parameters["plan"]}" }, result)

    @Test
    fun `paywall viewed fires once each time the plan step is shown`() = runTest {
        val m = model { PurchaseResult.Success }
        listOf(false, true, true, true, false, false, true).forEach(m::planStepShown)
        assertEquals(listOf("paywall_viewed:null", "paywall_viewed:null"), logged)
    }

    @Test
    fun `each purchase logs its start and exactly one outcome by known plan id`() = runTest {
        for ((result, outcome) in listOf(
            PurchaseResult.Success to "purchase_completed",
            PurchaseResult.Failed to "purchase_failed",
            PurchaseResult.Cancelled to "purchase_cancelled",
        )) {
            logged.clear()
            model { result }.also { it.buy("plus") {} }
            advanceUntilIdle()
            assertEquals(listOf("purchase_started:plus", "$outcome:plus"), logged)
        }
        logged.clear()
        model { PurchaseResult.Success }.also { it.buy("price_9_99_secret") {} }
        advanceUntilIdle()
        assertEquals("purchase_started:other", logged.first())
    }

    @Test
    fun `pending while the store answers then success continues`() = runTest {
        val gate = CompletableDeferred<PurchaseResult>()
        val m = model { gate.await() }
        m.buy("plus") { bought += it }
        runCurrent()
        assertEquals(PurchaseState.Pending("plus"), m.state.value)
        gate.complete(PurchaseResult.Success)
        advanceUntilIdle()
        assertEquals(PurchaseState.Idle, m.state.value)
        assertEquals(listOf("plus"), bought)
    }

    @Test
    fun `a rejection stays on the step with an error and does not continue`() = runTest {
        val m = model { PurchaseResult.Failed }
        m.buy("plus") { bought += it }
        advanceUntilIdle()
        assertEquals(PurchaseState.Failed("plus"), m.state.value)
        assertEquals(emptyList(), bought)
    }

    @Test
    fun `cancelling is not an error and does not continue`() = runTest {
        val m = model { PurchaseResult.Cancelled }
        m.buy("plus") { bought += it }
        advanceUntilIdle()
        assertEquals(PurchaseState.Idle, m.state.value)
        assertEquals(emptyList(), bought)
    }

    @Test
    fun `an exception from the store counts as a rejection`() = runTest {
        val m = model { error("store down") }
        m.buy("plus") { bought += it }
        advanceUntilIdle()
        assertEquals(PurchaseState.Failed("plus"), m.state.value)
    }

    @Test
    fun `a second buy while pending asks the store once`() = runTest {
        var asked = 0
        val gate = CompletableDeferred<PurchaseResult>()
        val m = model { asked++; gate.await() }
        m.buy("plus") { bought += it }
        m.buy("plus") { bought += it }
        runCurrent()
        gate.complete(PurchaseResult.Success)
        advanceUntilIdle()
        assertEquals(1, asked)
        assertEquals(listOf("plus"), bought)
    }

    @Test
    fun `retry after a rejection works`() = runTest {
        var answer = PurchaseResult.Failed
        val m = model { answer }
        m.buy("plus") { bought += it }
        advanceUntilIdle()
        answer = PurchaseResult.Success
        m.buy("plus") { bought += it }
        advanceUntilIdle()
        assertEquals(listOf("plus"), bought)
        assertEquals(PurchaseState.Idle, m.state.value)
    }

    @Test
    fun `a cancelled scope is not shown as a rejection`() = runTest {
        val m = model { throw CancellationException("gone") }
        m.buy("plus") { bought += it }
        advanceUntilIdle()
        assertEquals(PurchaseState.Pending("plus"), m.state.value)
    }

    @Test
    fun `cancel returns to idle and a late result is ignored`() = runTest {
        val gate = CompletableDeferred<PurchaseResult>()
        val m = model { gate.await() }
        m.buy("plus") { bought += it }
        runCurrent()
        m.cancel()
        assertEquals(PurchaseState.Idle, m.state.value)
        gate.complete(PurchaseResult.Failed)
        advanceUntilIdle()
        assertEquals(PurchaseState.Idle, m.state.value)
        assertEquals(emptyList(), bought)
    }

    @Test
    fun `buy works again after a cancel`() = runTest {
        val gate = CompletableDeferred<PurchaseResult>()
        val m = model { gate.await() }
        m.buy("plus") { bought += it }
        runCurrent()
        m.cancel()
        m.buy("plus") { bought += it }
        runCurrent()
        gate.complete(PurchaseResult.Success)
        advanceUntilIdle()
        assertEquals(listOf("plus"), bought)
    }

    @Test
    fun `the main button is only held on the plan step`() {
        val pending = PurchaseState.Pending("plus")
        assertEquals(false, planMainEnabled(com.retro99.onboarding.domain.StepId.Plan, pending))
        assertEquals(true, planMainEnabled(com.retro99.onboarding.domain.StepId.Look, pending))
        assertEquals(true, planMainEnabled(com.retro99.onboarding.domain.StepId.Done, pending))
        assertEquals(true, planMainEnabled(com.retro99.onboarding.domain.StepId.Plan, PurchaseState.Idle))
    }

    @Test
    fun `the header skip is held while a purchase is pending on the plan step`() {
        val pending = PurchaseState.Pending("plus")
        assertEquals(false, headerSkipEnabled(com.retro99.onboarding.domain.StepId.Plan, pending))
        assertEquals(true, headerSkipEnabled(com.retro99.onboarding.domain.StepId.Plan, PurchaseState.Idle))
        assertEquals(true, headerSkipEnabled(com.retro99.onboarding.domain.StepId.Plan, PurchaseState.Failed("plus")))
        assertEquals(true, headerSkipEnabled(com.retro99.onboarding.domain.StepId.Look, pending))
    }
}
