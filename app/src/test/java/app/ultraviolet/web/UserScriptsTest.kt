package app.ultraviolet.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserScriptsTest {
    @Test fun `rules as uBlock Origin writes them`() {
        val rules = UserScripts.parse(
            """
            ! a comment
            twitch.tv##+js(vaft-ublock-origin)
            twitch.tv,m.twitch.tv##+js(no-fetch-if, edge.ads.twitch.tv)
            ##+js(set-constant, a.b, "true")
            twitch.tv##.ad-banner
            example.com##+js(x, a\, b, 'c')
            """.trimIndent(),
        )
        assertEquals(4, rules.size)
        assertEquals(ScriptRule(listOf("twitch.tv"), "vaft-ublock-origin", emptyList()), rules[0])
        assertEquals(ScriptRule(listOf("twitch.tv", "m.twitch.tv"), "no-fetch-if", listOf("edge.ads.twitch.tv")), rules[1])
        assertEquals(ScriptRule(emptyList(), "set-constant", listOf("a.b", "true")), rules[2])
        assertEquals(listOf("a, b", "c"), rules[3].args)
    }

    @Test fun `exclusions only are skipped, not run everywhere`() {
        val rules = UserScripts.parse("~twitch.tv##+js(set-constant, foo, true)\nexample.com,~a.example.com##+js(aopr, x)")
        assertEquals(listOf(ScriptRule(listOf("example.com"), "aopr", listOf("x"))), rules)
    }

    @Test fun `resource files by their headers, and by their own file name`() {
        val file = "twitch-videoad.js text/javascript\n(function(){ /*vaft*/ })();\nother.js application/javascript\nconsole.log('{{1}}')\n"
        val res = UserScripts.resourcesOf("vaft-ublock-origin.js", file)
        assertTrue(res.getValue("twitch-videoad").contains("vaft"))
        assertTrue(res.getValue("other").contains("{{1}}"))
        assertEquals(res["twitch-videoad"], res["vaft-ublock-origin"])
        assertEquals(mapOf("plain" to "alert(1)"), UserScripts.resourcesOf("plain.js", "alert(1)"))
    }

    @Test fun `scripts built in, from a list with arguments, or unknown`() {
        val res = mapOf("other" to "console.log('{{1}}')")
        assertTrue(UserScripts.build(ScriptRule(emptyList(), "other", listOf("it's")), res)!!.contains("console.log('it\\'s')"))
        assertTrue(UserScripts.build(ScriptRule(emptyList(), "no-fetch-if", listOf("edge.ads")), emptyMap())!!.contains("\"edge.ads\""))
        assertNull(UserScripts.build(ScriptRule(emptyList(), "nope", emptyList()), res))
        for (name in Scriptlets.NAMES) assertNotNull(name, Scriptlets.code(name, listOf("a.b", "true")))
    }

    @Test fun `origins are the domain and its subdomains over https`() {
        assertEquals(setOf("https://twitch.tv", "https://*.twitch.tv"), UserScripts.originRules(listOf("twitch.tv")))
        assertEquals(setOf("https://twitch.tv", "https://*.twitch.tv"), UserScripts.originRules(emptyList()))
    }

    @Test fun `arguments can't break out of their string`() {
        assertEquals("\"a\\\"b\\u003c/script>\"", Scriptlets.js("a\"b</script>"))
    }
}
