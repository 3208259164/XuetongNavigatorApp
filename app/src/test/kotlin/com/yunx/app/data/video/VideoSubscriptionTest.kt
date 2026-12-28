/*
 * 学通导航 - 订阅解析单测（0.1.98）
 * 覆盖 parseSubscription：CSV（带/不带表头、引号）、JSON 数组、{urls}、TVBox {sites}（跳过爬虫）、每行一个地址、去重。
 */
package com.yunx.app.data.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSubscriptionTest {

    @Test
    fun csvWithHeader() {
        val raw = """
            名称,接口地址
            量子资源,https://cj.lziapi.com/api.php/provide/vod/
            非凡资源,https://cj.ffzyapi.com/api.php/provide/vod/
        """.trimIndent()
        val r = VideoParsers.parseSubscription(raw)
        assertEquals(2, r.entries.size)
        assertEquals(2, r.total)
        assertEquals(0, r.skipped)
        assertEquals("量子资源", r.entries[0].name)
        assertEquals("https://cj.lziapi.com/api.php/provide/vod/", r.entries[0].api)
    }

    @Test
    fun csvWithHeaderAndTypeColumn() {
        val raw = "name,url,type\nA源,https://a.com/api,json\nB源,https://b.com/api,xml\n"
        val r = VideoParsers.parseSubscription(raw)
        assertEquals(2, r.entries.size)
        assertEquals("A源", r.entries[0].name)
        assertEquals("https://b.com/api", r.entries[1].api)
    }

    @Test
    fun csvWithoutHeaderAndQuotedComma() {
        val raw = "\"某资源,旗舰版\",https://x.com/api.php/provide/vod/\n纯地址,http://y.com/api\n"
        val r = VideoParsers.parseSubscription(raw)
        assertEquals(2, r.entries.size)
        assertEquals("某资源,旗舰版", r.entries[0].name)
        assertEquals("https://x.com/api.php/provide/vod/", r.entries[0].api)
        assertEquals("https://y.com/api", r.entries[1].api)
    }

    @Test
    fun jsonArrayAndUrlsObject() {
        val arr = """[{"name":"甲","api":"https://a.com/api"},{"name":"乙","url":"https://b.com/api"}]"""
        val r1 = VideoParsers.parseSubscription(arr)
        assertEquals(2, r1.entries.size)
        assertEquals("https://b.com/api", r1.entries[1].api)

        val urls = """{"urls":[{"name":"丙","url":"https://c.com/api"}]}"""
        val r2 = VideoParsers.parseSubscription(urls)
        assertEquals(1, r2.entries.size)
        assertEquals("丙", r2.entries[0].name)
    }

    @Test
    fun tvboxSitesSkipsSpider() {
        val raw = """{"sites":[
            {"key":"a","name":"A站","api":"https://a.com/api","type":1},
            {"key":"b","name":"B站","api":"https://b.com/api","type":0},
            {"key":"c","name":"C站","api":"https://c.com/api","type":3},
            {"key":"d","name":"D站","api":"csp_Demo","type":3},
            {"key":"e","name":"E站","api":"https://e.com/api","type":4}
        ]}"""
        val r = VideoParsers.parseSubscription(raw)
        assertEquals(2, r.entries.size)
        assertEquals(5, r.total)
        assertEquals(3, r.skipped)
        assertEquals("A站", r.entries[0].name)
        assertEquals("B站", r.entries[1].name)
    }

    @Test
    fun plainLinesDedupeAndComments() {
        val raw = """
            # 注释行
            https://a.com/api
            乙源 https://b.com/api
            https://a.com/api/
        """.trimIndent()
        val r = VideoParsers.parseSubscription(raw)
        assertEquals(2, r.entries.size)
        assertEquals("https://a.com/api", r.entries[0].api)
        assertEquals("https://b.com/api", r.entries[1].api)
        assertEquals("乙源", r.entries[1].name)
    }

    @Test
    fun emptyAndGarbage() {
        assertTrue(VideoParsers.parseSubscription("").entries.isEmpty())
        assertTrue(VideoParsers.parseSubscription("这不是地址也不是 JSON").entries.isEmpty())
    }

    @Test
    fun splitCsvLineHandlesQuotes() {
        val cells = VideoParsers.splitCsvLine("\"a,b\",c", ',')
        assertEquals(listOf("a,b", "c"), cells)
        val cells2 = VideoParsers.splitCsvLine("a;b;c", ';')
        assertEquals(listOf("a", "b", "c"), cells2)
    }
}
