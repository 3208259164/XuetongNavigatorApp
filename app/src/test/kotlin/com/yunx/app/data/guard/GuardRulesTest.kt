/*
 * 学通导航 - 浏览器防护规则单测（0.1.101）
 */
package com.yunx.app.data.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardRulesTest {

    @Test
    fun parseHostsFormats() {
        val text = """
            # comment
            ! adblock comment
            0.0.0.0 ads.example.com
            127.0.0.1 tracker.example.net
            ||banner.example.org^
            ||beacon.example.org^${'$'}third-party
            DOMAIN-SUFFIX,metrics.example.io
            .cdn.example.cn
            evil.example.cn
            0.0.0.0 localhost
        """.trimIndent()
        val set = GuardRules.parseDomainLines(text)
        assertTrue(set.contains("ads.example.com"))
        assertTrue(set.contains("tracker.example.net"))
        assertTrue(set.contains("banner.example.org"))
        assertTrue(set.contains("beacon.example.org"))
        assertTrue(set.contains("metrics.example.io"))
        assertTrue(set.contains("cdn.example.cn"))
        assertTrue(set.contains("evil.example.cn"))
        assertFalse(set.contains("localhost"))
    }

    @Test
    fun suffixMatchWalksParentDomains() {
        val rules = setOf("example.com", "doubleclick.net")
        assertEquals("example.com", GuardRules.matchSuffix("a.b.example.com", rules))
        assertEquals("doubleclick.net", GuardRules.matchSuffix("stats.g.doubleclick.net", rules))
        assertNull(GuardRules.matchSuffix("example.org", rules))
        assertNull(GuardRules.matchSuffix("notexample.com", rules))
        assertNull(GuardRules.matchSuffix("example.com.evil.cn", rules))
        assertNull(GuardRules.matchSuffix("com", rules))
    }

    @Test
    fun sameSiteCoversSubdomainsBothWays() {
        assertTrue(GuardRules.sameSite("github.io", "3208259164.github.io"))
        assertTrue(GuardRules.sameSite("3208259164.github.io", "github.io"))
        assertTrue(GuardRules.sameSite("a.example.com", "a.example.com"))
        assertFalse(GuardRules.sameSite("example.com", "example.org"))
        assertFalse(GuardRules.sameSite("", "example.com"))
    }

    @Test
    fun appJumpSchemes() {
        assertFalse(GuardRules.isAppJumpScheme("http"))
        assertFalse(GuardRules.isAppJumpScheme("https"))
        assertFalse(GuardRules.isAppJumpScheme("about"))
        assertFalse(GuardRules.isAppJumpScheme("blob"))
        assertTrue(GuardRules.isAppJumpScheme("taobao"))
        assertTrue(GuardRules.isAppJumpScheme("weixin"))
        assertTrue(GuardRules.isAppJumpScheme("intent"))
        assertTrue(GuardRules.isAppJumpScheme("mqqapi"))
        assertTrue(GuardRules.isAppJumpScheme("snssdk1128"))
        assertFalse(GuardRules.isAppJumpScheme(null))
        assertEquals("taobao", GuardRules.schemeOf("taobao://item.taobao.com/x"))
    }

    @Test
    fun stripTrackingParams() {
        assertEquals(
            "https://a.com/p?b=1",
            GuardRules.stripTrackingParams("https://a.com/p?utm_source=x&b=1&fbclid=abc")
        )
        assertEquals("https://a.com/p", GuardRules.stripTrackingParams("https://a.com/p?utm_medium=cpc"))
        assertEquals(
            "https://a.com/p?id=2#sec",
            GuardRules.stripTrackingParams("https://a.com/p?utm_campaign=z&id=2&gclid=q#sec")
        )
        assertEquals("https://a.com/p", GuardRules.stripTrackingParams("https://a.com/p"))
        assertEquals(
            "https://a.com/p;jsessionid=1?q=%E6%B5%8B&x=1",
            GuardRules.stripTrackingParams("https://a.com/p;jsessionid=1?q=%E6%B5%8B&x=1&utm_source=x")
        )
    }

    @Test
    fun hostOfParses() {
        assertEquals("a.com", GuardRules.hostOf("https://a.com/x/y?z=1"))
        assertEquals("sub.a.com", GuardRules.hostOf("http://SUB.a.com:8080/"))
        assertNull(GuardRules.hostOf("javascript:void(0)"))
        assertNull(GuardRules.hostOf(""))
        assertNull(GuardRules.hostOf(null))
    }
}
