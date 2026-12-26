/*
 * 学通导航 - JS 插件商店清单解析的 JVM 单测（0.1.84）
 */

package com.yunx.app.data.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginStoreTest {

    @Test
    fun `parseCatalog 解析清单并把相对地址拼成绝对`() {
        val json = """
            {"version":1,"items":[
              {"id":"demo","name":"示例插件","version":"1.0","description":"演示",
               "code_url":"demo.user.js","sha256":"AB","match":["*://example.com/*"]},
              {"name":"第二个","code":"https://x.cn/a.js"}
            ]}
        """.trimIndent()
        val list = PluginStore.parseCatalog(
            json, "src1", "测试源",
            "https://3208259164.github.io/XuetongNavigator/tools/plugins.json"
        )
        assertEquals(2, list.size)
        assertEquals("demo", list[0].id)
        assertEquals("示例插件", list[0].name)
        assertEquals("https://3208259164.github.io/XuetongNavigator/tools/demo.user.js", list[0].codeUrl)
        assertEquals("ab", list[0].sha256)
        assertEquals(listOf("*://example.com/*"), list[0].matches)
        assertEquals("src1", list[0].sourceId)
        assertEquals("测试源", list[0].sourceName)
        assertEquals("第二个", list[1].name)
        assertEquals("https://x.cn/a.js", list[1].codeUrl)
    }

    @Test
    fun `parseCatalog 坏 JSON 与空清单返回空`() {
        assertTrue(PluginStore.parseCatalog("不是 JSON").isEmpty())
        assertTrue(PluginStore.parseCatalog("{}").isEmpty())
        assertTrue(PluginStore.parseCatalog("""{"items":[]}""").isEmpty())
    }

    @Test
    fun `resolveUrl 绝对地址原样返回 空白返回空`() {
        assertEquals("https://a.cn/x.js", PluginStore.resolveUrl("https://b.cn/tools/p.json", "https://a.cn/x.js"))
        assertEquals("", PluginStore.resolveUrl("https://b.cn/tools/p.json", "   "))
        assertEquals("", PluginStore.resolveUrl("", "x.js"))
        assertEquals("https://b.cn/tools/x.js", PluginStore.resolveUrl("https://b.cn/tools/p.json", "x.js"))
    }

    @Test
    fun `sha256 与已知向量一致`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            PluginStore.sha256("")
        )
    }
}
