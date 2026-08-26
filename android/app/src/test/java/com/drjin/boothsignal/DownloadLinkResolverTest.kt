package com.drjin.boothsignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class DownloadLinkResolverTest {
    @Test fun ignoresOrdinaryBoothLinksAndPwaManifest() {
        val html = """
            <link rel="manifest" href="/manifest.json">
            <a href="https://booth.pm/ko/items/123">item</a>
            <a class="download" href="/downloadables/456">file</a>
        """.trimIndent()

        assertEquals(
            listOf("https://booth.pm/downloadables/456"),
            BoothDownloadLinkResolver.candidates("https://booth.pm/ko/items/123", html)
        )
    }

    @Test fun acceptsOnlyExactBoothDownloadHosts() {
        val html = """
            <button data-download-url="/downloadables/one"></button>
            <button data-download-url="https://downloads.booth.pm/file/two"></button>
            <button data-download-url="https://booth.pm.evil.example/downloadables/three"></button>
        """.trimIndent()
        val result = BoothDownloadLinkResolver.candidates("https://booth.pm/ko/items/123", html)

        assertEquals(2, result.size)
        assertTrue("https://booth.pm/downloadables/one" in result)
        assertTrue("https://downloads.booth.pm/file/two" in result)
    }

    @Test fun collectsAllDownloadCandidatesIncludingSingleQuotedMarkup() {
        val html = """
            <button data-download-url='/downloadables/one'></button>
            <a href='/downloadables/two'>two</a>
        """.trimIndent()
        assertEquals(
            listOf("https://booth.pm/downloadables/one", "https://booth.pm/downloadables/two"),
            BoothDownloadLinkResolver.candidates("https://booth.pm/ko/items/123", html)
        )
    }

    @Test fun classifiesOnlyTemporaryHttpFailuresForAutomaticRetry() {
        assertThrows(BoothTransientException::class.java) {
            BoothDownloadLinkResolver.classifyHttp(429, "test")
        }
        assertThrows(BoothTransientException::class.java) {
            BoothDownloadLinkResolver.classifyHttp(503, "test")
        }
        assertThrows(BoothLinkGoneException::class.java) {
            BoothDownloadLinkResolver.classifyHttp(410, "test")
        }
        assertThrows(BoothAuthenticationException::class.java) {
            BoothDownloadLinkResolver.classifyHttp(401, "test")
        }
    }

    @Test fun updateLinksRequireHttpsWithoutUserInfoOrFragments() {
        assertTrue(isAllowedUpdateUrl("https://example.com/booth.apk"))
        assertTrue(!isAllowedUpdateUrl("http://example.com/booth.apk"))
        assertTrue(!isAllowedUpdateUrl("https://user:pass@example.com/booth.apk"))
        assertTrue(!isAllowedUpdateUrl("https://example.com/booth.apk#latest"))
    }
}
