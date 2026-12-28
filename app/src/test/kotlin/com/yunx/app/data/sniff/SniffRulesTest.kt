/*
 * 学通导航 - 嗅探规则 / 收集器单测（0.1.96）
 */
package com.yunx.app.data.sniff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SniffRulesTest {

    @Test
    fun classifyByExtension() {
        assertEquals("MP4" to "video", SniffRules.classify("https://a.com/v/a.mp4?token=1"))
        assertEquals("HLS" to "video", SniffRules.classify("https://a.com/hls/index.m3u8"))
        assertEquals("JPG" to "image", SniffRules.classify("https://a.com/i/a.jpeg"))
        assertEquals("WEBP" to "image", SniffRules.classify("https://a.com/i/a.webp#frag"))
        assertEquals("DOCX" to "doc", SniffRules.classify("https://a.com/f/a.docx"))
        assertEquals("ZIP" to "archive", SniffRules.classify("https://a.com/f/a.zip"))
        assertEquals("MP3" to "audio", SniffRules.classify("https://a.com/f/a.mp3"))
    }

    @Test
    fun classifySkipsNonDownload() {
        assertNull(SniffRules.classify("https://a.com/static/app.js"))
        assertNull(SniffRules.classify("https://a.com/static/app.css"))
        assertNull(SniffRules.classify("https://a.com/page.html"))
        assertNull(SniffRules.classify("https://a.com/api/list.json"))
        assertNull(SniffRules.classify("https://a.com/static/app.js", dest = "script"))
        assertNull(SniffRules.classify("https://a.com/v.mp4", dest = "script"))
    }

    @Test
    fun classifyByMimeAndDest() {
        assertEquals("WEBP" to "image", SniffRules.classify("https://cdn.x.com/ab12", mime = "image/webp; charset=binary"))
        assertEquals("HLS" to "video", SniffRules.classify("https://cdn.x.com/play", mime = "application/vnd.apple.mpegurl"))
        assertEquals("MP4" to "video", SniffRules.classify("https://cdn.x.com/v", mime = "video/mp4"))
        assertEquals("IMG" to "image", SniffRules.classify("https://cdn.x.com/ab12", dest = "image"))
        assertEquals("VIDEO" to "video", SniffRules.classify("https://cdn.x.com/v", dest = "video"))
        assertEquals("IMG" to "image", SniffRules.classify("https://cdn.x.com/ab12", accept = "image/avif,image/webp,*/*"))
        assertNull(SniffRules.classify("https://cdn.x.com/page", mime = "text/html"))
    }

    @Test
    fun classifyPrefersExtOverWeakMime() {
        // 某些图床把 m3u8 当 octet-stream 返回：扩展名优先
        assertEquals("HLS" to "video", SniffRules.classify("https://a.com/x.m3u8", mime = "application/octet-stream"))
        assertEquals("PNG" to "image", SniffRules.classify("https://a.com/x.png", mime = "application/octet-stream"))
    }

    @Test
    fun normUrlResolvesRelative() {
        assertEquals("https://a.com/b/c.png", SniffRules.normUrl("/b/c.png", "https://a.com/page/index.html"))
        assertEquals("https://a.com/x/b/c.png", SniffRules.normUrl("../b/c.png", "https://a.com/x/y/z.html"))
        assertEquals("https://cdn.x.com/a.png", SniffRules.normUrl("//cdn.x.com/a.png", "https://a.com/"))
        assertEquals("https://cdn.x.com/a.png", SniffRules.normUrl("  https://cdn.x.com/a.png#f  "))
        assertNull(SniffRules.normUrl("blob:https://a.com/123"))
        assertNull(SniffRules.normUrl("data:image/png;base64,AAAA"))
        assertNull(SniffRules.normUrl("/b/c.png", null))
    }

    @Test
    fun formatSize() {
        assertEquals("214.00B", SniffRules.formatSize(214))
        assertEquals("3.10KB", SniffRules.formatSize(3174))
        assertEquals("1.50MB", SniffRules.formatSize(1572864))
        assertEquals("2.00GB", SniffRules.formatSize(2147483648L))
        assertEquals("", SniffRules.formatSize(-1))
    }

    @Test
    fun nameFromUrlDecodes() {
        assertEquals("x.mp4", SniffRules.nameFromUrl("https://a.com/v/x.mp4?t=1"))
        assertEquals("测试.mp4", SniffRules.nameFromUrl("https://a.com/v/%E6%B5%8B%E8%AF%95.mp4"))
        assertEquals("a.com", SniffRules.nameFromUrl("https://a.com/"))
    }

    @Test
    fun engineDedupesAndMergesHeaders() {
        val e = SniffEngine()
        assertTrue(e.record("https://a.com/v.mp4", source = "net", headers = mapOf("Referer" to "https://a.com/")))
        assertFalse(e.record("https://a.com/v.mp4", source = "dom"))
        assertEquals(1, e.count())
        val it = e.get("https://a.com/v.mp4")
        assertNotNull(it)
        assertEquals("https://a.com/", it!!.headers["Referer"])
        assertTrue(it.size < 0)
    }

    @Test
    fun engineUpgradesKindFromProbe() {
        val e = SniffEngine()
        assertTrue(e.record("https://cdn.x.com/ab12", dest = "image"))
        assertEquals("IMG", e.get("https://cdn.x.com/ab12")!!.kind)
        assertTrue(e.updateMeta("https://cdn.x.com/ab12", "image/webp", 5040))
        val it = e.get("https://cdn.x.com/ab12")!!
        assertEquals("WEBP", it.kind)
        assertEquals(5040L, it.size)
        assertEquals("image/webp", it.mime)
        assertEquals("image", it.cat)
    }

    @Test
    fun engineSkipsNonMediaAndRespectsCap() {
        val e = SniffEngine(max = 2)
        assertFalse(e.record("https://a.com/app.js"))
        assertFalse(e.record("https://a.com/list.json"))
        assertTrue(e.record("https://a.com/1.png"))
        assertTrue(e.record("https://a.com/2.png"))
        assertFalse(e.record("https://a.com/3.png"))
        assertEquals(2, e.count())
        e.clear()
        assertEquals(0, e.count())
    }

    @Test
    fun engineRecordsRelativeFromHookBase() {
        val e = SniffEngine()
        assertTrue(e.record("/img/a.png", base = "https://a.com/page/x.html", source = "hook"))
        assertNotNull(e.get("https://a.com/img/a.png"))
    }

    @Test
    fun hookScriptAvoidsTemplateDollar() {
        // Kotlin raw string 里不能有裸 $（会当模板）；JS 里也不该用模板字符串
        assertFalse(SniffHook.HOOK_JS.contains("$"))
        assertTrue(SniffHook.HOOK_JS.contains("__navSniffScan"))
    }
}
