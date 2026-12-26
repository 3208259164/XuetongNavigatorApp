package com.yunx.app.data.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学通导航 0.1.80：自定义书源 / 自建站点登录的纯函数单测。
 */
class CustomBookSourceTest {

    @Test
    fun `parseHeaders 解析每行名值并忽略坏行`() {
        val h = CustomBookSourceStore.parseHeaders("Authorization: Bearer abc\nX-Test: 1\n坏行\n: 空名")
        assertEquals(mapOf("Authorization" to "Bearer abc", "X-Test" to "1"), h)
        assertTrue(CustomBookSourceStore.parseHeaders("  ").isEmpty())
    }

    @Test
    fun `fillUrl 替换 q 并编码、替换 page`() {
        val u = CustomBookSourceStore.fillUrl("https://a.com/s?q={q}&page={page}", "红楼 梦", 2)
        assertEquals("https://a.com/s?q=%E7%BA%A2%E6%A5%BC+%E6%A2%A6&page=2", u)
        assertEquals("https://a.com/s?q=x&page=1", CustomBookSourceStore.fillUrl("https://a.com/s?q={q}&page={page}", "x", 0))
    }

    @Test
    fun `fromJson 跳过缺名或缺地址的条目并补默认值`() {
        val raw = """[{"name":"甲","searchUrl":"https://a.com/s?q={q}","method":"post"},
            {"name":"缺地址"},{"searchUrl":"https://b.com"},{"name":"乙","searchUrl":"https://b.com/s?q={q}","listPath":"","titleField":""}]"""
        val list = CustomBookSourceStore.fromJson(raw)
        assertEquals(2, list.size)
        assertEquals("POST", list[0].method)
        assertEquals("data[]", list[0].listPath)
        assertEquals("data[]", list[1].listPath)
        assertEquals("title", list[1].titleField)
        assertEquals("q={q}", list[0].postBody)
        assertTrue(list[0].id.isNotBlank())
    }

    @Test
    fun `SiteAuthStore 补协议与取域名`() {
        assertEquals("https://read.nlc.cn/", SiteAuthStore.normUrl("read.nlc.cn/"))
        assertEquals("http://a.com/x", SiteAuthStore.normUrl(" http://a.com/x "))
        assertEquals("read.nlc.cn", SiteAuthStore.hostOf("https://read.nlc.cn/reader"))
        assertEquals("zh.wikisource.org", SiteAuthStore.hostOf("zh.wikisource.org"))
        assertEquals("", SiteAuthStore.hostOf(""))
        assertFalse(SiteAuthStore.hostOf("not a url").contains(" "))
    }

    @Test
    fun `mergeCookies 同名覆盖、不同名保留`() {
        assertEquals("a=1; b=3; c=4", SiteAuthStore.mergeCookies(listOf("a=1; b=2", "b=3; c=4")))
        assertEquals("x=y", SiteAuthStore.mergeCookies(listOf("x=y", "")))
        assertEquals("", SiteAuthStore.mergeCookies(listOf("坏行", "")))
    }

    @Test
    fun `matchSite 按首页域与已知域匹配站点`() {
        val s = CustomSite(id = "s1", name = "站一", homeUrl = "https://zh.101sun.ru/", hosts = listOf("zh.101sun.ru", "zh.fuckanthropic.ru"))
        assertEquals(2, s.allHosts().size)
        assertEquals("s1", SiteAuthStore.matchSite(listOf(s), "https://zh.fuckanthropic.ru/book/1")?.id)
        assertEquals("s1", SiteAuthStore.matchSite(listOf(s), "https://zh.101sun.ru/")?.id)
        assertEquals(null, SiteAuthStore.matchSite(listOf(s), "https://other.example.com/"))
        assertEquals(null, SiteAuthStore.matchSite(listOf(s), ""))
    }
}
