/*
 * 学通导航 - 平台源解析的 JVM 单测（0.1.88）
 */

package com.yunx.app.data.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformSourcesTest {

    @Test
    fun `greasyfork 列表 json 解析字段`() {
        val json = """
            [{"id":123,"name":"测试阅读","version":"1.2","description":"一个描述",
              "url":"https://greasyfork.org/zh-CN/scripts/123","code_url":"https://update.greasyfork.org/scripts/123/code.user.js",
              "total_installs":123456,"fan_score":"88.8","updated_at":"2026-01-02T10:00:00.000Z"}]
        """.trimIndent()
        val list = Platforms.parseGreasyFork(json)
        assertEquals(1, list.size)
        val it = list[0]
        assertEquals("gf123", it.id)
        assertEquals("测试阅读", it.name)
        assertEquals("1.2", it.version)
        assertEquals("一个描述", it.description)
        assertEquals("https://update.greasyfork.org/scripts/123/code.user.js", it.codeUrl)
        assertEquals(123456L, it.installs)
        assertEquals("88.8", it.rating)
        assertEquals("2026-01-02", it.updatedAt)
        assertEquals("https://greasyfork.org/zh-CN/scripts/123", it.pageUrl)
        assertEquals(Platforms.GF, it.sourceId)
    }

    @Test
    fun `greasyfork 坏 json 或空数组返回空`() {
        assertTrue(Platforms.parseGreasyFork("不是 json").isEmpty())
        assertTrue(Platforms.parseGreasyFork("[]").isEmpty())
        assertTrue(Platforms.parseGreasyFork("""[{"name":"没有码"}]""").isEmpty())
    }

    @Test
    fun `scriptcat 搜索页新结构卡片解析标题 简介 安装量 评分`() {
        val html = """
            <div class="grid"><a target="_blank" class="block" href="/zh-CN/script-show-page/4277"><div class="h-full">
            <div class="flex-1"><div class="text-sm font-semibold" title="木金网课助手">木金网课助手</div>
            <div class="text-xs truncate" title="@xiamo123">@xiamo123</div></div>
            <div class="text-xs line-clamp-2" title="超星学习通、智慧树、知到 网课助手：免费题库+自动答题">超星学习通、智慧树、知到 网课助手：免费题库+自动答题</div>
            <div class="flex items-center"><span><span>↓</span>1,060</span><span><span>★</span>5.0</span>
            <span class="text-app-tertiary ml-auto truncate">5 天前</span></div></div></a>
            <a target="_blank" href="/zh-CN/script-show-page/9050"><div class="flex-1"><div title="去广告">去广告</div></div></a></div>
        """.trimIndent()
        val list = Platforms.parseScriptCat(html)
        assertEquals(2, list.size)
        val a = list[0]
        assertEquals("sc4277", a.id)
        assertEquals("木金网课助手", a.name)
        assertEquals("超星学习通、智慧树、知到 网课助手：免费题库+自动答题", a.description)
        assertEquals(1060L, a.installs)
        assertEquals("5.0", a.rating)
        assertEquals("5 天前", a.updatedAt)
        assertEquals("https://scriptcat.org/zh-CN/script-show-page/4277", a.pageUrl)
        assertEquals(Platforms.SC, a.sourceId)
        assertEquals("去广告", list[1].name)
    }

    @Test
    fun `scriptcat 老结构 a 标签 title 也能解析`() {
        val html = """
            <div><a class="x" target="_blank" title="小说阅读脚本" href="/zh-CN/script-show-page/201">小说阅读脚本</a>
            <span class="ant-tag">v6.4.2</span></div>
            <div data-testid="script-card-description" title="小说阅读脚本，统一阅读样式">小说阅读脚本，统一阅读样式</div>
        """.trimIndent()
        val list = Platforms.parseScriptCat(html)
        assertEquals(1, list.size)
        assertEquals("小说阅读脚本", list[0].name)
        assertEquals("6.4.2", list[0].version)
    }

    @Test
    fun `parseCount 解析安装量文本`() {
        assertEquals(1060L, Platforms.parseCount("1,060"))
        assertEquals(343000L, Platforms.parseCount("34.3万"))
        assertEquals(120000000L, Platforms.parseCount("1.2亿"))
        assertEquals(0L, Platforms.parseCount(""))
    }

    @Test
    fun `scriptcat 详情页解析安装地址`() {
        val html = """<a href="/scripts/code/201/My%20Novel%20Reader.user.js">安装脚本</a>"""
        assertEquals(
            "https://scriptcat.org/scripts/code/201/My%20Novel%20Reader.user.js",
            Platforms.parseScriptCatCodeUrl(html)
        )
        assertEquals("", Platforms.parseScriptCatCodeUrl("<html>no link</html>"))
    }

    @Test
    fun `userscriptzone 搜索页解析`() {
        val html = """
            <div class="row script">
              <div class="col-12">
                <h3><a href="/go/ABC123" rel="external  nofollow" title="BSReader Book Downloader">BSReader Book Downloader</a></h3> <span class="version">v1.3.4</span>
                <div class="col-12 description">
                  Download pages as ZIP or PDF
                </div>
              </div>
            </div>
        """.trimIndent()
        val list = Platforms.parseUserScriptZone(html)
        assertEquals(1, list.size)
        assertEquals("BSReader Book Downloader", list[0].name)
        assertEquals("1.3.4", list[0].version)
        assertTrue(list[0].description.contains("Download pages as ZIP"))
        assertTrue(list[0].pageUrl.startsWith("https://userscript.zone/go/"))
        assertEquals(Platforms.UZ, list[0].sourceId)
    }

    @Test
    fun `fmtInstalls 格式`() {
        assertEquals("12.3万", Platforms.fmtInstalls(123456))
        assertEquals("900", Platforms.fmtInstalls(900))
        assertEquals("", Platforms.fmtInstalls(0))
        assertEquals("1.5亿", Platforms.fmtInstalls(150_000_000))
    }
}
