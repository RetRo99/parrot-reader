package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals

class ExpandEnglishAbbreviationsTest {
    private fun assertText(expected: String, text: String) = assertEquals(expected, expandEnglishAbbreviations(text))

    @Test
    fun `titles before a name become the word Kokoro says`() {
        assertText("The lecture by Professor Grant began.", "The lecture by Prof. Grant began.")
        assertText("Captain Smith met Colonel Brandon and General Tilney.", "Capt. Smith met Col. Brandon and Gen. Tilney.")
        assertText("Lieutenant Price and Sergeant Troy climbed Mount Snowdon.", "Lt. Price and Sgt. Troy climbed Mt. Snowdon.")
        assertText("Saint James Street and Baker Street.", "St. James Street and Baker St.")
    }

    @Test
    fun `other short forms become words`() {
        assertText("See figure 2 in chapter 3 of volume 1.", "See fig. 2 in ch. 3 of vol. 1.")
        assertText("Volume II, Chapter IV.", "Vol. II, Ch. IV.")
        assertText("the vol. Let us go.", "the vol. Let us go.")
        assertText("It took approximately ten days.", "It took approx. ten days.")
        assertText("Take the number 5 bus.", "Take the No. 5 bus.")
        assertText("Take the number 5 bus.", "Take the No.5 bus.")
        assertText("Cats versus dogs.", "Cats vs. dogs.")
        assertText("Fruit, for example apples, that is pears.", "Fruit, e.g. apples, i.e. pears.")
        assertText("For example this.", "E.g. this.")
    }

    @Test
    fun `the full stop stays where the sentence ends`() {
        assertText("Nuts, et cetera. Then they left.", "Nuts, etc. Then they left.")
        assertText("Nuts, et cetera, and more.", "Nuts, etc., and more.")
        assertText("Nuts, et cetera.", "Nuts, etc.")
    }

    @Test
    fun `ordinary words and units stay as written`() {
        assertText("He was six ft. tall.", "He was six ft. tall.")
        assertText("I don't care a fig. Let us go.", "I don't care a fig. Let us go.")
        assertText("They crossed the col. Then rested.", "They crossed the col. Then rested.")
        assertText("The next gen. consoles.", "The next gen. consoles.")
        assertText("Six ft. Then he grew.", "Six ft. Then he grew.")
        assertText("They drove to Fort Worth.", "They drove to Ft. Worth.")
    }

    @Test
    fun `Jr and Sr keep the full stop before a capitalised word`() {
        assertText("Martin Luther King Junior. He spoke.", "Martin Luther King Jr. He spoke.")
        assertText("Smith Senior. Then left.", "Smith Sr. Then left.")
        assertText("King Junior was born.", "King Jr. was born.")
    }

    @Test
    fun `what Kokoro reads as written stays as written`() {
        assertText("Mr. and Mrs. Smith met Dr. Jones.", "Mr. and Mrs. Smith met Dr. Jones.")
        assertText("No. Never. Not once.", "No. Never. Not once.")
        assertText("The end.", "The end.")
    }
}
