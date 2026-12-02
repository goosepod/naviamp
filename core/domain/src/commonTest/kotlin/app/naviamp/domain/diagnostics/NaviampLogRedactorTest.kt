package app.naviamp.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampLogRedactorTest {
    @Test
    fun filterRemovesUrlsHostsIpsMacsEmailsAndTokens() {
        val input = "see https://nd.home.lan:4533/rest/x?u=a&t=b 10.0.0.5 fe80::1 aa:bb:cc:dd:ee:ff " +
            "me@mail.com Bearer abc.def Token=\"xyz\" C:\\Users\\jb\\x /home/jb/x /Users/jb/x"
        val output = NaviampLogRedactor().filter(input)
        listOf("nd.home.lan", "10.0.0.5", "fe80::1", "aa:bb:cc:dd:ee:ff", "me@mail.com", "abc.def", "xyz", "jb")
            .forEach { assertFalse(output.contains(it), "leaked '$it' in: $output") }
        listOf("<url>", "<ip>", "<mac>", "<email>", "<token>", "<home>")
            .forEach { assertTrue(output.contains(it), "missing '$it' in: $output") }
    }

    @Test
    fun filterRemovesBareHostnamesOfKnownValuesAndIpv6() {
        val output = NaviampLogRedactor().filter("[2001:db8::7] and ::1 and 192.168.10.14:4533")
        assertFalse(output.contains("2001:db8::7"), output)
        assertFalse(output.contains("192.168.10.14"), output)
    }

    @Test
    fun filterRemovesRegisteredKnownValuesCaseInsensitively() {
        val redactor = NaviampLogRedactor()
        redactor.registerKnownValues(listOf("navidrome.goosepod.lan", "ursasmar"))
        assertEquals("<known> <known>", redactor.filter("NAVIDROME.goosepod.lan Ursasmar"))
    }

    @Test
    fun replacingKnownValuesDropsEarlierOnes() {
        val redactor = NaviampLogRedactor()
        redactor.replaceKnownValues(listOf("navi"))
        redactor.replaceKnownValues(listOf("navidrome.goosepod.lan"))
        assertEquals("Naviamp <known>", redactor.filter("Naviamp navidrome.goosepod.lan"))
    }

    @Test
    fun clearKnownValuesStopsRedactingThem() {
        val redactor = NaviampLogRedactor()
        redactor.registerKnownValues(listOf("ursasmar"))
        redactor.clearKnownValues()
        assertEquals("ursasmar", redactor.filter("ursasmar"))
    }

    @Test
    fun musicMetadataIsKeptExceptExcludedSpans() {
        val redactor = NaviampLogRedactor()
        assertEquals("Sigur Rós – ( )", redactor.filter("Sigur Rós – ( )"))
        assertEquals("Mix for <email>", redactor.filter("Mix for me@mail.com"))
        assertEquals("Ärzte: Ü <url>", redactor.filter("Ärzte: Ü https://a.b/c"))
        assertEquals("(həd) p.e.", redactor.filter("(həd) p.e."))
        assertEquals("1999 – 2:30 Remix", redactor.filter("1999 – 2:30 Remix"))
    }

    @Test
    fun shortKnownValuesUnderThreeCharactersAreIgnored() {
        val redactor = NaviampLogRedactor()
        redactor.registerKnownValues(listOf("ab"))
        assertEquals("abba", redactor.filter("abba"))
    }
}
