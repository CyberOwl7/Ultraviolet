package app.ultraviolet.twitch

import app.ultraviolet.twitch.spade.DnsOverHttps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsOverHttpsTest {
    @Test
    fun aRecordsOnlyCnamesSkipped() {
        val json = """{"Status":0,"Answer":[{"name":"x.","type":5,"data":"spade.sci.twitch.tv."},{"name":"spade.sci.twitch.tv.","type":1,"data":"52.10.9.205"},{"name":"spade.sci.twitch.tv.","type":1,"data":"34.210.146.165"}]}"""
        assertEquals(listOf("52.10.9.205", "34.210.146.165"), DnsOverHttps.addressesIn(json))
    }

    @Test
    fun blockedOrEmptyAnswersGiveNothing() {
        assertTrue(DnsOverHttps.addressesIn("""{"Status":0,"Answer":[{"type":1,"data":"0.0.0.0"}]}""").isEmpty())
        assertTrue(DnsOverHttps.addressesIn("""{"Status":3}""").isEmpty())
        assertTrue(DnsOverHttps.addressesIn("not json").isEmpty())
    }
}
