package com.retro99.onboarding.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class TextRulesTest {
    @Test
    fun `bold marks split the text into plain and bold runs`() {
        assertEquals(
            listOf("Parrot will start with " to false, "Moby-Dick" to true, " as your first book." to false),
            boldRuns("Parrot will start with **Moby-Dick** as your first book."),
        )
    }

    @Test
    fun `text without marks is one plain run and an odd mark stays plain`() {
        assertEquals(listOf("plain" to false), boldRuns("plain"))
        assertEquals(listOf("a ** b" to false), boldRuns("a ** b"))
        assertEquals(emptyList(), boldRuns(""))
    }

    @Test
    fun `the add button follows the device class`() {
        assertEquals(DeviceClass.Computer, deviceClassFor(LayoutKind.Wide, isWeb = false))
        assertEquals(DeviceClass.Computer, deviceClassFor(LayoutKind.Phone, isWeb = true))
        assertEquals(DeviceClass.Tablet, deviceClassFor(LayoutKind.Tablet, isWeb = false))
        assertEquals(DeviceClass.Phone, deviceClassFor(LayoutKind.Compact, isWeb = false))
        assertEquals(DeviceClass.Phone, deviceClassFor(LayoutKind.Phone, isWeb = false))
    }
}
