package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PaywallPurchaseTest {
    private val idle = PurchaseState.Idle

    @Test
    fun `choosing a paid plan goes pending`() = assertEquals(PurchaseState.Pending("plus"), PaywallPurchase.start(idle, "plus"))

    @Test
    fun `a second tap while pending changes nothing`() {
        val pending = PurchaseState.Pending("plus")
        assertEquals(pending, PaywallPurchase.start(pending, "other"))
    }

    @Test
    fun `success and cancel return to idle without an error`() {
        val pending = PurchaseState.Pending("plus")
        assertEquals(idle, PaywallPurchase.finish(pending, PurchaseResult.Success))
        assertEquals(idle, PaywallPurchase.finish(pending, PurchaseResult.Cancelled))
    }

    @Test
    fun `a rejected purchase shows the error and can be retried`() {
        val failed = PaywallPurchase.finish(PurchaseState.Pending("plus"), PurchaseResult.Failed)
        assertEquals(PurchaseState.Failed("plus"), failed)
        assertEquals(PurchaseState.Pending("plus"), PaywallPurchase.start(failed, "plus"))
    }

    @Test
    fun `a result with nothing pending is ignored`() {
        assertEquals(idle, PaywallPurchase.finish(idle, PurchaseResult.Failed))
    }

    @Test
    fun `the main button is off only while pending`() {
        assertTrue(PaywallPurchase.mainEnabled(idle))
        assertTrue(PaywallPurchase.mainEnabled(PurchaseState.Failed("plus")))
        assertFalse(PaywallPurchase.mainEnabled(PurchaseState.Pending("plus")))
    }

    @Test
    fun `a free plan is always first and added when config has none`() {
        assertEquals(listOf("free"), PaywallPlans.withFree(emptyList()).map { it.id })
        val plus = PaywallPlan("plus", "Parrot Plus")
        assertEquals(listOf("free", "plus"), PaywallPlans.withFree(listOf(plus)).map { it.id })
        val free = PaywallPlan("free", "Parrot")
        assertEquals(listOf(free, plus), PaywallPlans.withFree(listOf(plus, free)))
    }

    @Test
    fun `no price is made up`() {
        assertEquals(null, PaywallPlans.withFree(listOf(PaywallPlan("plus", "Parrot Plus"))).last().price)
        assertTrue(PaywallPlans.isFree("free"))
        assertFalse(PaywallPlans.isFree("plus"))
    }
}
