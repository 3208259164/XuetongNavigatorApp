/*
 * 学通导航 - JS 插件（用户脚本）元数据与匹配的 JVM 单测（0.1.84）
 */

package com.yunx.app.data.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserscriptMetaTest {

    @Test
    fun `解析 UserScript 元数据块`() {
        val code = """
            // ==UserScript==
            // @name        示例：页面整理
            // @namespace   xuetong
            // @version     1.2
            // @description 把网页上的浮层清掉
            // @match       *://*.example.com/book/*
            // @match       https://a.cn/*
            // @include     /https:\\/\\/[a-z]+\\.test\\/.*/
            // @exclude     *://*.example.com/book/admin/*
            // @grant       GM_getValue
            // @grant       GM_download
            // @run-at      document-start
            // ==/UserScript==
            (function(){ console.log('hi'); })();
        """.trimIndent()
        val m = UserscriptMetaParser.parse(code) ?: throw AssertionError("元数据块应该解析成功")
        assertEquals("示例：页面整理", m.name)
        assertEquals("xuetong", m.namespace)
        assertEquals("1.2", m.version)
        assertEquals("把网页上的浮层清掉", m.description)
        assertEquals(listOf("*://*.example.com/book/*", "https://a.cn/*"), m.matches)
        assertEquals(1, m.includes.size)
        assertEquals(listOf("*://*.example.com/book/admin/*"), m.excludes)
        assertEquals(listOf("GM_getValue", "GM_download"), m.grants)
        assertEquals("document-start", m.runAt)
    }

    @Test
    fun `没有元数据块或没有 name 返回 null`() {
        assertNull(UserscriptMetaParser.parse("console.log(1)"))
        assertNull(UserscriptMetaParser.parse("// ==UserScript==\n// @version 1\n// ==/UserScript=="))
    }

    @Test
    fun `match 通配主机与路径`() {
        val meta = UserscriptMeta(name = "t", matches = listOf("https://*.example.com/book/*"))
        assertTrue(UserscriptMetaParser.matches(meta, "https://www.example.com/book/123"))
        assertTrue(UserscriptMetaParser.matches(meta, "https://example.com/book/123"))
        assertFalse(UserscriptMetaParser.matches(meta, "http://www.example.com/book/123"))
        assertFalse(UserscriptMetaParser.matches(meta, "https://www.example.com/other/123"))
        assertFalse(UserscriptMetaParser.matches(meta, "https://evil.com/book/123"))
    }

    @Test
    fun `全通配 match 与 exclude`() {
        val meta = UserscriptMeta(
            name = "t",
            matches = listOf("*://*/*"),
            excludes = listOf("*://*.example.com/*")
        )
        assertTrue(UserscriptMetaParser.matches(meta, "https://anything.cn/a?b=1"))
        assertFalse(UserscriptMetaParser.matches(meta, "https://www.example.com/x"))
    }

    @Test
    fun `路径匹配带查询串 与正则 include`() {
        val meta = UserscriptMeta(name = "t", includes = listOf("/^https:\\/\\/lib\\.test\\/search\\?q=/"))
        assertTrue(UserscriptMetaParser.matches(meta, "https://lib.test/search?q=abc"))
        assertFalse(UserscriptMetaParser.matches(meta, "https://lib.test/book/1"))
        assertTrue(UserscriptMetaParser.matchUrl("https://a.cn/s?q=*", "https://a.cn/s?q=abc"))
        assertFalse(UserscriptMetaParser.matchUrl("https://a.cn/s?q=*", "https://a.cn/s?p=abc"))
    }

    @Test
    fun `idOf 同源同名相同 不同名字不同`() {
        val a = UserscriptMeta(name = "示例插件", namespace = "xuetong")
        val b = UserscriptMeta(name = "示例插件", namespace = "xuetong")
        val c = UserscriptMeta(name = "别的插件", namespace = "xuetong")
        assertEquals(UserscriptMetaParser.idOf(a), UserscriptMetaParser.idOf(b))
        assertNotEquals(UserscriptMetaParser.idOf(a), UserscriptMetaParser.idOf(c))
    }

    @Test
    fun `originRules 从 match 推 origin`() {
        assertEquals(setOf("https://www.example.com"), UserscriptMetaParser.originRules("https://www.example.com/*"))
        assertEquals(setOf("http://*.example.com", "https://*.example.com"), UserscriptMetaParser.originRules("*://*.example.com/book/*"))
        assertEquals(setOf("*"), UserscriptMetaParser.originRules("*://*/*"))
        assertEquals(setOf("*"), UserscriptMetaParser.originRules("https://*/*"))
        assertEquals(emptySet<String>(), UserscriptMetaParser.originRules("/regex/"))
    }
}
