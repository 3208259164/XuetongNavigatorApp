package com.yunx.app.data.video

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学通导航 0.1.76：影视聚合纯解析函数的 JVM 单测。
 * 覆盖 parseEpisodes / parseItem / parseSourceLines / parseSubscriptionJson / plainText / keyOf / buildUrl。
 */
class VideoParsersTest {

    @Test
    fun `parseEpisodes 拆出选集名与地址并重新编号`() {
        val list = VideoParsers.parseEpisodes("第1集\$https://a.com/1.m3u8#第2集\$https://a.com/2.m3u8")
        assertEquals(2, list.size)
        assertEquals(Episode(0, "第1集", "https://a.com/1.m3u8"), list[0])
        assertEquals(Episode(1, "第2集", "https://a.com/2.m3u8"), list[1])
    }

    @Test
    fun `parseEpisodes 没名字的给默认集名，非 http 地址被丢掉`() {
        val list = VideoParsers.parseEpisodes("https://a.com/x.m3u8#坏地址#https://a.com/y.m3u8")
        assertEquals(2, list.size)
        assertEquals("第 1 集", list[0].name)
        assertEquals("第 2 集", list[1].name)
        assertEquals(1, list[1].index)
        assertTrue(VideoParsers.parseEpisodes("").isEmpty())
    }

    @Test
    fun `parseItem 按 vod_play_from 对齐各组线路，空线路被过滤`() {
        val o = JSONObject(
            """{"vod_id":"42","vod_name":"测试片","vod_pic":"https://p/1.jpg","vod_remarks":"HD",
               "vod_year":"2026","type_name":"剧情","vod_score":"0.0",
               "vod_content":"<p>简介 &amp; 说明</p>","vod_actor":"演员甲,演员乙",
               "vod_play_from":"线路A${'$'}${'$'}${'$'}线路B",
               "vod_play_url":"第1集${'$'}https://a/1.m3u8${'$'}${'$'}${'$'}空线路"}"""
        )
        val src = VideoSource("s1", "源一", "https://api.example.com")
        val item = VideoParsers.parseItem(src, o)
        assertEquals("s1", item.sourceId)
        assertEquals("42", item.id)
        assertEquals("测试片", item.name)
        assertEquals("", item.score) // 0.0 视为没评分
        assertEquals("简介 & 说明", item.content)
        // 线路B 那组是「空线路」（没有 http 地址），parseEpisodes 为空 → 整条线路被过滤掉
        assertEquals(1, item.lines.size)
        assertEquals("线路A", item.lines[0].name)
        assertEquals(1, item.lines[0].episodes.size)
    }

    @Test
    fun `parseItem 没有玩法线路时 lines 为空`() {
        val item = VideoParsers.parseItem(VideoSource("s", "n", "https://x"), JSONObject("""{"id":"7","vod_name":"无线路"}"""))
        assertEquals("7", item.id)
        assertTrue(item.lines.isEmpty())
    }

    @Test
    fun `parseSourceLines 支持多行名称加地址与注释行`() {
        val text = """
            # 注释行
            暴风资源,https://bf.example.com/api.php/provide/vod/
            金鹰 https://jy.example.com/api.php/provide/vod/
            https://only.example.com/api.php/provide/vod/
        """.trimIndent()
        val list = VideoParsers.parseSourceLines(text)
        assertEquals(3, list.size)
        assertEquals("暴风资源", list[0].name)
        assertEquals("https://bf.example.com/api.php/provide/vod/", list[0].api)
        assertTrue(list[0].on)
        assertEquals("金鹰", list[1].name)
        assertEquals("", list[2].name)
    }

    @Test
    fun `parseSourceLines 整段 JSON 走订阅解析`() {
        val text = """{"sources":[{"name":"甲","api":"https://a.com/api.php/provide/vod/","on":false}]}"""
        val list = VideoParsers.parseSourceLines(text)
        assertEquals(1, list.size)
        assertEquals("甲", list[0].name)
        assertEquals(false, list[0].on)
    }

    @Test
    fun `parseSubscriptionJson 支持数组、字符串元素与 enabled 字段`() {
        val arr = VideoParsers.parseSubscriptionJson(
            """["https://s.example.com/api.php/provide/vod/",{"name":"乙","url":"https://b.com/api.php/provide/vod/","enabled":false}]"""
        )
        assertNotNull(arr)
        assertEquals(2, arr!!.size)
        assertEquals("https://s.example.com/api.php/provide/vod/", arr[0].api)
        assertEquals("乙", arr[1].name)
        assertEquals("https://b.com/api.php/provide/vod/", arr[1].api)
        assertEquals(false, arr[1].on)
    }

    @Test
    fun `parseSubscriptionJson 非法输入返回 null 或空表`() {
        assertNull(VideoParsers.parseSubscriptionJson("这不是 JSON"))
        val empty = VideoParsers.parseSubscriptionJson("""{"sources":[{"name":"缺地址"}]}""")
        assertNotNull(empty)
        assertTrue(empty!!.isEmpty())
    }

    @Test
    fun `plainText 去标签实体、压空白并按字数截断`() {
        assertEquals("a & b", VideoParsers.plainText("<b>a</b>&nbsp;&amp;&nbsp;b", 100))
        val long = VideoParsers.plainText("字".repeat(20), 10)
        assertEquals(11, long.length)
        assertTrue(long.endsWith("…"))
        assertEquals("", VideoParsers.plainText("   ", 10))
    }

    @Test
    fun `keyOf 归一化接口地址、buildUrl 兼容已有问号`() {
        assertEquals("https://a.com/api.php/provide/vod", VideoParsers.keyOf("  HTTPS://A.com/api.php/provide/vod/// "))
        assertEquals("https://a.com/api?ac=list&pg=1", VideoParsers.buildUrl("https://a.com/api?ac=list", "pg=1"))
        assertEquals("https://a.com/api.php?ac=list", VideoParsers.buildUrl("https://a.com/api.php", "ac=list"))
    }

    @Test
    fun `nameKey 去掉标点空白并小写、sortByHealth 稳定排序`() {
        assertEquals("流浪地球2", VideoParsers.nameKey("《流浪地球 2》"))
        val a = VideoSource("a", "A", "https://a", true)
        val b = VideoSource("b", "B", "https://b", true)
        val c = VideoSource("c", "C", "https://c", true)
        val sorted = VideoParsers.sortByHealth(listOf(a, b, c), mapOf("c" to 100L, "b" to 200L))
        assertEquals(listOf("c", "b", "a"), sorted.map { it.id }) // a 没记录按 6000ms 排最后
    }
}
