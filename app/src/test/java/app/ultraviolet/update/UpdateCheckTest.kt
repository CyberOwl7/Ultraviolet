package app.ultraviolet.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckTest {
    private fun release(tag: String, pre: Boolean = false, draft: Boolean = false, apk: Boolean = true, digest: String? = null) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre,"body":"### Added\n- things","html_url":"https://example.com/$tag",
         "assets":[${if (apk) """{"id":${tag.hashCode().toLong() and 0xffff},"name":"Ultraviolet-${tag.removePrefix("v")}.apk","size":5000000${digest?.let { ",\"digest\":\"$it\"" } ?: ""}}""" else """{"id":9,"name":"notes.txt","size":1}"""}]}
    """.trimIndent()

    private fun list(vararg r: String) = "[" + r.joinToString(",") + "]"

    @Test fun `version codes follow the gradle formula`() {
        assertEquals(1_082_699, UpdateCheck.versionCode("1.8.26"))
        assertEquals(1_080_200 + 99, UpdateCheck.versionCode("v1.8.2"))
        assertEquals(1_080_200 + 4, UpdateCheck.versionCode("1.8.2-beta.4"))
        assertEquals(1_080_200 + 51, UpdateCheck.versionCode("1.8.2-rc.1"))
        assertNull(UpdateCheck.versionCode("1.8"))
        assertNull(UpdateCheck.versionCode("1.8.2-beta.50"))
        assertNull(UpdateCheck.versionCode("1.8.2-debug"))
    }

    @Test fun `picks the newest stable release above the current one`() {
        val all = UpdateCheck.parse(list(release("v1.9.0-beta.1", pre = true), release("v1.8.27"), release("v1.8.26"), release("v1.8.28")))
        val current = UpdateCheck.versionCode("1.8.26")!!
        assertEquals("1.8.28", UpdateCheck.newest(all, current, includeBetas = false)?.version)
        assertEquals("1.9.0-beta.1", UpdateCheck.newest(all, current, includeBetas = true)?.version)
        assertNull(UpdateCheck.newest(all, UpdateCheck.versionCode("1.9.0")!!, includeBetas = true))
    }

    @Test fun `drafts, releases without an APK and odd tags are left out`() {
        val all = UpdateCheck.parse(list(release("v2.0.0", draft = true), release("v1.9.0", apk = false), release("nightly"), release("v1.8.27")))
        assertEquals(listOf("1.8.27"), all.map { it.version })
    }

    @Test fun `a skipped version is passed over but a newer one is offered`() {
        val all = UpdateCheck.parse(list(release("v1.8.27"), release("v1.8.28")))
        val current = UpdateCheck.versionCode("1.8.26")!!
        assertEquals("1.8.27", UpdateCheck.newest(all.take(1), current, false, skipped = null)?.version)
        assertNull(UpdateCheck.newest(all.take(1), current, false, skipped = "1.8.27"))
        assertEquals("1.8.28", UpdateCheck.newest(all, current, false, skipped = "1.8.27")?.version)
    }

    @Test fun `the asset digest is kept when it is a sha256`() {
        val hex = "E4A5E846C8696960CC81762E45B7FA6DAE0D43858F3204F0E5B8ADD2E329D8EE"
        val good = UpdateCheck.parse(list(release("v1.8.27", digest = "sha256:$hex"))).single()
        assertEquals(hex.lowercase(), good.sha256)
        assertEquals("Ultraviolet-1.8.27.apk", good.assetName)
        assertEquals("### Added\n- things", good.notes)
        assertNull(UpdateCheck.parse(list(release("v1.8.27", digest = "md5:abc"))).single().sha256)
        assertNull(UpdateCheck.parse(list(release("v1.8.27"))).single().sha256)
    }

    @Test fun `prerelease names`() {
        assertEquals(true, UpdateCheck.isPrerelease("1.9.0-beta.2"))
        assertEquals(true, UpdateCheck.isPrerelease("1.9.0-rc.1"))
        assertEquals(false, UpdateCheck.isPrerelease("1.9.0"))
    }
}

class ReleaseNotesTest {
    @Test fun `markdown becomes plain text`() {
        val md = "### Added\n- **Creator support**: lurk\n  more\n- two"
        assertEquals("Added\n• Creator support: lurk\n  more\n• two", app.ultraviolet.ui.settings.ReleaseNotes.plain(md))
        assertEquals("abc…", app.ultraviolet.ui.settings.ReleaseNotes.plain("abcdef", max = 3))
    }
}
