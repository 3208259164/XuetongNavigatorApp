package com.yunx.app.data.hot

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学通导航 0.1.76：热榜配置解析的 JVM 单测。
 * 覆盖 parseCfg、多级 [] 路径、链接模板/兜底、热度格式化、广告跳过、max 截断。
 */
class HotConfigTest {

    private val all: List<HotCfg> = HotConfig.parseCfg(HotConfig.DEFAULT_JSON)!!

    private fun cfg(id: String) = all.first { it.id == id }

    @Test
    fun `内置默认配置能解析出 7 个平台且 id 不重复`() {
        assertEquals(7, all.size)
        assertEquals(7, all.map { it.id }.toSet().size)
        assertEquals(listOf("weibo", "zhihu", "bili", "baidu", "toutiao", "douyin", "tieba"), all.map { it.id })
    }

    @Test
    fun `parseCfg 跳过缺 id 或 url 或 list 的条目，全空返回 null`() {
        val list = HotConfig.parseCfg(
            """{"platforms":[{"id":"a","url":"https://a","list":"data[]"},{"id":"b","url":"https://b"},{"name":"无id","url":"https://c","list":"data[]"}]}"""
        )
        assertNotNull(list)
        assertEquals(listOf("a"), list!!.map { it.id })
        assertNull(HotConfig.parseCfg("""{"platforms":[]}"""))
        assertNull(HotConfig.parseCfg("不是 JSON"))
    }

    @Test
    fun `pickList 支持多级展开 data cards content content`() {
        val raw = """{"data":{"cards":[{"content":[{"content":[{"word":"词一"},{"word":"词二"}]}]},{"content":[{"content":[{"word":"词三"}]}]}]}}"""
        val arr = HotConfig.pickList(JSONObject(raw), "data.cards[].content[].content[]")
        assertEquals(3, arr.size)
        assertEquals("词一", arr[0].optString("word"))
        assertEquals("词三", arr[2].optString("word"))
    }

    @Test
    fun `parseList 按微博配置跳过广告并编码标题拼链接`() {
        val raw = """{"data":{"realtime":[{"word":"测试 词","num":52345},{"word":"广告位","num":1,"is_ad":true}]}}"""
        val list = HotConfig.parseList(cfg("weibo"), raw)
        assertEquals(1, list.size)
        assertEquals("测试 词", list[0].title)
        assertEquals("5.2万", list[0].hot)
        assertTrue(list[0].url.startsWith("https://s.weibo.com/weibo?q=%23"))
        assertTrue(list[0].url.endsWith("%23"))
    }

    @Test
    fun `parseList 知乎走 target 点号路径与文本热度`() {
        val raw = """{"data":[{"target":{"title":"问题甲","id":"123"},"detail_text":"100 万热度"}]}"""
        val list = HotConfig.parseList(cfg("zhihu"), raw)
        assertEquals(1, list.size)
        assertEquals("问题甲", list[0].title)
        assertEquals("https://www.zhihu.com/question/123", list[0].url)
        assertEquals("100 万热度", list[0].hot)
    }

    @Test
    fun `parseList 无 id 时退回 url_fallback，知乎无 id 走搜索链接`() {
        val raw = """{"data":[{"target":{"title":"问题乙"},"detail_text":""}]}"""
        val list = HotConfig.parseList(cfg("zhihu"), raw)
        assertEquals(1, list.size)
        assertTrue(list[0].url.startsWith("https://www.zhihu.com/search?type=content&q="))
    }

    @Test
    fun `parseList 百度热度数字取不到时用 hotTag 文本`() {
        val raw = """{"data":{"cards":[{"content":[{"content":[
            {"word":"有分数","hotScore":"123456","url":"https://www.baidu.com/s?wd=1"},
            {"word":"只有标签","hotScore":"","hotTag":"热搜","url":""}
        ]}]}]}}"""
        val list = HotConfig.parseList(cfg("baidu"), raw)
        assertEquals(2, list.size)
        assertEquals("12.3万", list[0].hot)
        assertEquals("https://www.baidu.com/s?wd=1", list[0].url)
        assertEquals("热搜", list[1].hot)
        assertTrue(list[1].url.startsWith("https://m.baidu.com/s?word="))
    }

    @Test
    fun `parseList 哔哩哔哩热度带播放后缀且 bvid 拼视频链接`() {
        val raw = """{"data":{"list":[{"title":"视频甲","bvid":"BV1xx","stat":{"view":52000}}]}}"""
        val list = HotConfig.parseList(cfg("bili"), raw)
        assertEquals("5.2万播放", list[0].hot)
        assertEquals("https://www.bilibili.com/video/BV1xx", list[0].url)
    }

    @Test
    fun `parseList 贴吧链接里的 html 实体被还原，热度带讨论后缀`() {
        val raw = """{"data":{"bang_topic":{"topic_list":[{"topic_name":"贴吧词","discuss_num":1234,"topic_url":"https://t.example.com/1?a=1&amp;b=2"}]}}}"""
        val list = HotConfig.parseList(cfg("tieba"), raw)
        assertEquals("https://t.example.com/1?a=1&b=2", list[0].url)
        assertEquals("1234讨论", list[0].hot)
    }

    @Test
    fun `parseList 空标题跳过且 max 生效`() {
        val c = HotCfg(id = "x", name = "X", url = "https://x", list = "data[]", title = "t", max = 2)
        val raw = """{"data":[{"t":""},{"t":"一"},{"t":"二"},{"t":"三"}]}"""
        val list = HotConfig.parseList(c, raw)
        assertEquals(listOf("一", "二"), list.map { it.title })
    }

    @Test
    fun `fmtHot 三档展示`() {
        assertEquals("1.2万", HotConfig.fmtHot(12345))
        // 用不会踩到浮点舍入的数值（3.45 在 double 里略大于 3.45，%.1f 会进位成 3.5）
        assertEquals("3.4亿", HotConfig.fmtHot(340_000_000))
        assertEquals("1234", HotConfig.fmtHot(1234))
        assertEquals("", HotConfig.fmtHot(0))
    }
}
