package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Slovenian digits as words for Supertonic 3, which read "1991" as "1901" in a round-trip check. */
class SpellOutSlovenianNumbersTest {
    private fun assertSpelled(expected: String, text: String) =
        assertEquals(expected, spellOutSlovenianNumbers(text), "for '$text'")

    @Test
    fun `small numbers and tens`() {
        assertSpelled("nič", "0")
        assertSpelled("ena", "1")
        assertSpelled("dva", "2")
        assertSpelled("štiri", "4")
        assertSpelled("enajst", "11")
        assertSpelled("devetnajst", "19")
        assertSpelled("dvajset", "20")
        assertSpelled("enaindvajset", "21")
        assertSpelled("dvaindvajset", "22")
        assertSpelled("petintrideset", "35")
        assertSpelled("devetindevetdeset", "99")
    }

    @Test
    fun `hundreds`() {
        assertSpelled("sto", "100")
        assertSpelled("sto ena", "101")
        assertSpelled("dvesto", "200")
        assertSpelled("tristo", "300")
        assertSpelled("petsto petnajst", "515")
        assertSpelled("devetsto devetindevetdeset", "999")
    }

    @Test
    fun `thousands and larger`() {
        assertSpelled("tisoč", "1000")
        assertSpelled("tisoč ena", "1001")
        assertSpelled("dva tisoč", "2000")
        assertSpelled("dva tisoč pet", "2005")
        assertSpelled("enaindvajset tisoč", "21000")
        assertSpelled("dvanajst tisoč tristo petinštirideset", "12345")
        assertSpelled("en milijon", "1000000")
        assertSpelled("dva milijona tristo tisoč", "2300000")
        assertSpelled("trije milijoni", "3000000")
        assertSpelled("pet milijonov", "5000000")
        assertSpelled("ena milijarda", "1000000000")
        assertSpelled("dve milijardi", "2000000000")
        assertSpelled("štiri milijarde", "4000000000")
    }

    @Test
    fun `a year is read as a whole number`() {
        assertSpelled("Leta tisoč devetsto enaindevetdeset je Slovenija postala samostojna.", "Leta 1991 je Slovenija postala samostojna.")
        assertSpelled("tisoč osemsto", "1800")
        assertSpelled("dva tisoč štiriindvajset", "2024")
    }

    @Test
    fun `thousands may be written with a dot or a no-break space`() {
        assertSpelled("dva tisoč petsto ljudi", "2.500 ljudi")
        assertSpelled("tisoč dvesto štirideset", "1 240")
        assertSpelled("trije milijoni dvesto tisoč", "3.200.000")
    }

    @Test
    fun `decimals use vejica and read the digits one by one`() {
        assertSpelled("tri vejica pet", "3,5")
        assertSpelled("nič vejica dva pet", "0,25")
        assertSpelled("tri vejica ena štiri", "3,14")
    }

    @Test
    fun `percent agrees with the number for one to four`() {
        assertSpelled("en odstotek", "1 %")
        assertSpelled("dva odstotka", "2%")
        assertSpelled("tri odstotki", "3 %")
        assertSpelled("pet odstotkov", "5%")
        assertSpelled("enaindvajset odstotkov", "21 %")
        assertSpelled("dva vejica pet odstotka", "2,5 %")
    }

    @Test
    fun `the day of a date is a genitive ordinal`() {
        assertSpelled("petindvajsetega junija", "25. junija")
        assertSpelled("prvega maja", "1. maja")
        assertSpelled("tretjega decembra tisoč osemsto", "3. decembra 1800")
        assertSpelled("enaintridesetega januarja dva tisoč štiriindvajset", "31. januarja 2024")
        assertSpelled("dvajsetega marca", "20. marca")
        assertSpelled("Rodil se je tretjega decembra tisoč osemsto v Vrbi.", "Rodil se je 3. 12. 1800 v Vrbi.")
    }

    @Test
    fun `a range of years reads with do`() {
        assertSpelled("od tisoč devetsto štirinajst do tisoč devetsto osemnajst", "od 1914–1918")
        assertSpelled("tisoč devetsto štirinajst do tisoč devetsto osemnajst", "1914-1918")
    }

    @Test
    fun `a leading minus is minus and a hyphen in a word is not`() {
        assertSpelled("minus pet stopinj", "-5 stopinj")
        assertSpelled("COVID-19", "COVID-19")
    }

    @Test
    fun `what is not a clean number stays as written`() {
        assertSpelled("Živio brez številk.", "Živio brez številk.")
        assertSpelled("3. poglavje", "3. poglavje")
        assertSpelled("različica 1.2.3", "različica 1.2.3")
        assertSpelled("B52", "B52")
        assertSpelled("040", "040")
        assertSpelled("1234567890123", "1234567890123")
        assertSpelled("3.5", "3.5")
        assertSpelled("32. januarja", "32. januarja")
        assertSpelled("31. 13. tisoč osemsto", "31. 13. 1800")
    }

    @Test
    fun `urls paths emails versions and times keep their digits`() {
        assertSpelled("Glej https://example.com/2024 in naprej.", "Glej https://example.com/2024 in naprej.")
        assertSpelled("v mapi /2020/05 je", "v mapi /2020/05 je")
        assertSpelled("na page/12 piše", "na page/12 piše")
        assertSpelled("ob 12:30 se vidimo", "ob 12:30 se vidimo")
        assertSpelled("ob 8:05:30.", "ob 8:05:30.")
        assertSpelled("različica v1.2.3 je", "različica v1.2.3 je")
        assertSpelled("piši na a1@b.si danes", "piši na a1@b.si danes")
        assertSpelled("www.primer2.si/42", "www.primer2.si/42")
        assertSpelled("datum 2024-05-12 in tel. 040-123-456", "datum 2024-05-12 in tel. 040-123-456")
        assertSpelled("šolsko leto 2020/2021", "šolsko leto 2020/2021")
    }

    @Test
    fun `numbers around a protected token are still spelled`() {
        assertSpelled("pet knjig na https://x.si/7 in dva", "5 knjig na https://x.si/7 in 2")
    }

    @Test
    fun `minus is only a negative number and never a range or a prose dash`() {
        assertSpelled("minus pet stopinj", "-5 stopinj")
        assertSpelled("(minus pet)", "(-5)")
        assertSpelled("je bilo minus tri", "je bilo -3")
        assertSpelled("od deset do dvajset", "od 10 -20")
        assertSpelled("od tisoč devetsto do tisoč devetsto petdeset", "od 1900-1950")
        assertSpelled("dan – pet stopinj", "dan – 5 stopinj")
        assertSpelled("dan - pet stopinj", "dan - 5 stopinj")
    }

    @Test
    fun `an ordinal dot before a capital is the end of a sentence`() {
        assertSpelled("Bil je tri. Prišel je.", "Bil je 3. Prišel je.")
        assertSpelled("Imam štiri. Dva sta rdeča.", "Imam 4. Dva sta rdeča.")
    }

    @Test
    fun `a long token with no spaces finishes fast and keeps its meaning`() {
        spellOutSlovenianNumbers("warm up 12 a1/2 x@y 5-3 " + "a1".repeat(500))
        val noSlash = "a1".repeat(10_000)
        val start = TimeSource.Monotonic.markNow()
        assertSpelled(noSlash, noSlash)
        val slashAtEnd = noSlash + "/"
        assertSpelled(slashAtEnd, slashAtEnd)
        val digitsOnly = "7".repeat(20_000) + "x"
        assertSpelled(digitsOnly, digitsOnly)
        assertTrue(start.elapsedNow() < 1.seconds, "took ${start.elapsedNow()}")
    }

    @Test
    fun `text that already holds a private use character is left alone`() {
        assertSpelled("a\uE000 5 b", "a\uE000 5 b")
        assertSpelled("\uF8FF 7 x/2", "\uF8FF 7 x/2")
    }

    @Test
    fun `phone numbers with spaces keep their digits`() {
        assertSpelled("pokliči +386 41 123 456 zdaj", "pokliči +386 41 123 456 zdaj")
        assertSpelled("pokliči 041 123 456 zdaj", "pokliči 041 123 456 zdaj")
    }

    @Test
    fun `ordinary number sequences are not phone numbers`() {
        assertSpelled("leta tisoč devetsto devetdeset enainštirideset ljudi", "leta 1990 41 ljudi")
    }

    @Test
    fun `count words agree with the last two digits`() {
        assertSpelled("en milijon", "1000000")
        assertSpelled("dva milijona", "2000000")
        assertSpelled("trije milijoni", "3000000")
        assertSpelled("štirje milijoni", "4000000")
        assertSpelled("pet milijonov", "5000000")
        assertSpelled("enajst milijonov", "11000000")
        assertSpelled("štirinajst milijonov", "14000000")
        assertSpelled("enaindvajset milijonov", "21000000")
        assertSpelled("sto en milijon", "101000000")
        assertSpelled("sto dva milijona", "102000000")
        assertSpelled("sto trije milijoni", "103000000")
        assertSpelled("sto štirje milijoni", "104000000")
        assertSpelled("sto pet milijonov", "105000000")
        assertSpelled("ena milijarda", "1000000000")
        assertSpelled("dve milijardi", "2000000000")
        assertSpelled("tri milijarde", "3000000000")
        assertSpelled("štiri milijarde", "4000000000")
        assertSpelled("pet milijard", "5000000000")
        assertSpelled("sto ena milijarda", "101000000000")
        assertSpelled("sto dve milijardi", "102000000000")
        assertSpelled("sto tri milijarde", "103000000000")
    }

    @Test
    fun `a spaced hyphen between numbers is minus only before an equals sign`() {
        assertSpelled("pet minus tri = dva", "5 - 3 = 2")
        assertSpelled("Račun: deset minus štiri = šest.", "Račun: 10 - 4 = 6.")
        assertSpelled("od pet do tri", "od 5 - 3")
        assertSpelled("pet do tri. Potem dva = dva", "5 - 3. Potem 2 = 2")
    }

    @Test
    fun `a comma list without spaces keeps its digits`() {
        assertSpelled("številke 1,2,3 so", "številke 1,2,3 so")
        assertSpelled("tri vejica pet", "3,5")
    }
}
