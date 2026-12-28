/*
 * 学通导航 - 订阅解析单测（0.1.98）
 * 覆盖 parseSubscription：CSV（带/不带表头、引号）、JSON 数组、{urls}、TVBox {sites}（跳过爬虫）、每行一个地址、去重。
 */
package com.yunx.app.data.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals("http://y.com/api", r.entries[1].api)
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
    fun warehouseKindDetected() {
        val urls = """{"urls":[{"name":"仓A","url":"https://a.com/tv.json"},{"name":"仓B","url":"https://b.com/tv.json"}]}"""
        val r1 = VideoParsers.parseSubscription(urls)
        assertEquals(2, r1.entries.size)
        assertEquals("warehouse", r1.kind)
        assertEquals("https://a.com/tv.json", r1.entries[0].api)

        val arr = """[{"name":"仓A","url":"https://a.com/tv.json"}]"""
        assertEquals("warehouse", VideoParsers.parseSubscription(arr).kind)

        val bareLines = "https://a.com/tv.json\nhttps://b.com/tv.json\n"
        val r3 = VideoParsers.parseSubscription(bareLines)
        assertEquals("warehouse", r3.kind)
        assertEquals(2, r3.entries.size)

        val sites = """{"sites":[{"key":"a","name":"A","api":"https://a.com/api","type":1}]}"""
        assertEquals("sites", VideoParsers.parseSubscription(sites).kind)
    }

    @Test
    fun xmlApiParsedToJson() {
        val xml = """<rss version="5.1"><list page="1" pagecount="3"><video><id>42</id><name>测试片</name><pic>https://p/1.jpg</pic><type>动作片</type><year>2024</year><note>HD</note><des>简介</des><actor>某人</actor><dl><dd flag="m3u8"><![CDATA[第1集${'$'}https://v/a.m3u8#第2集${'$'}https://v/b.m3u8]]></dd><dd flag="mp4"><![CDATA[正片${'$'}https://v/c.mp4]]></dd></dl></video></list></rss>"""
        val json = VideoParsers.xmlToJson(xml)
        assertNotNull(json)
        val list = json!!.getJSONArray("list")
        assertEquals(1, list.length())
        val o = list.getJSONObject(0)
        assertEquals("42", o.getString("vod_id"))
        assertEquals("测试片", o.getString("vod_name"))
        assertEquals("HD", o.getString("vod_remarks"))
        assertEquals("m3u8\$\$\$mp4", o.getString("vod_play_from"))
        val item = VideoParsers.parseItem(VideoSource("s", "n", "https://x"), o)
        assertEquals(2, item.lines.size)
        assertEquals(2, item.lines[0].episodes.size)
        assertEquals("https://v/b.m3u8", item.lines[0].episodes[1].url)
        assertNull(VideoParsers.xmlToJson("not xml"))
    }

    @Test
    fun splitCsvLineHandlesQuotes() {
        val cells = VideoParsers.splitCsvLine("\"a,b\",c", ',')
        assertEquals(listOf("a,b", "c"), cells)
        val cells2 = VideoParsers.splitCsvLine("a;b;c", ';')
        assertEquals(listOf("a", "b", "c"), cells2)
    }
}
