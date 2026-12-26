/*
 * 学通导航 - 探测搜索接口单测（0.1.83）
 *
 * 锁的是「从网页请求记录里自动认出搜索接口」这套纯函数的行为：
 * GET 地址里的关键词、POST 表单里的关键词、嵌套列表路径、根即数组、字段挑选、探不到返回 null。
 */

package com.yunx.app.data.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiDetectorTest {

    @Test
    fun detectGetUrlKeyword() {
        val logs = listOf(
            NetEntry(method = "GET", url = "https://demo.example/js/app.js", resp = "console.log(1)"),
            NetEntry(
                method = "GET",
                url = "https://demo.example/api/search?q=%E7%BA%A2%E6%A5%BC%E6%A2%A6&page=1",
                resp = """{"code":0,"data":{"list":[{"id":7,"title":"红楼梦","author":"曹雪芹"}]}}"""
            )
        )
        val d = ApiDetector.detect(logs, "红楼梦")
        assertNotNull(d)
        d!!
        assertEquals("GET", d.method)
        assertEquals("https://demo.example/api/search?q={q}&page=1", d.searchUrl)
        assertEquals("data.list[]", d.listPath)
        assertEquals("title", d.titleField)
        assertEquals("author", d.authorField)
        assertEquals("id", d.linkField)
        assertEquals("q", d.keywordParam)
    }

    @Test
    fun detectPostFormKeyword() {
        val logs = listOf(
            NetEntry(
                method = "POST",
                url = "https://demo.example/api/v1/search?token=abc",
                body = "keyword=红楼梦&page=1",
                resp = """{"items":[{"bookName":"红楼梦 全本","writer":"曹雪芹","bookUrl":"/b/1"}]}"""
            )
        )
        val d = ApiDetector.detect(logs, "红楼梦")
        assertNotNull(d)
        d!!
        assertEquals("POST", d.method)
        assertEquals("https://demo.example/api/v1/search", d.searchUrl)
        assertEquals("keyword={q}&page=1", d.postBody)
        assertEquals("items[]", d.listPath)
        assertEquals("bookName", d.titleField)
        assertEquals("writer", d.authorField)
        assertEquals("bookUrl", d.linkField)
        assertEquals("keyword", d.keywordParam)
    }

    @Test
    fun detectRootArray() {
        val logs = listOf(
            NetEntry(
                method = "GET",
                url = "https://demo.example/search?wd=红楼梦",
                resp = """[{"name":"红楼梦","author":"曹雪芹"}]"""
            )
        )
        val d = ApiDetector.detect(logs, "红楼梦")
        assertNotNull(d)
        assertEquals("__root[]", d!!.listPath)
        assertEquals("name", d.titleField)
    }

    @Test
    fun titleFieldPrefersFieldHoldingKeyword() {
        val logs = listOf(
            NetEntry(
                method = "GET",
                url = "https://demo.example/search?q=红楼梦",
                resp = """{"data":{"results":[{"label":"曹雪芹","caption":"红楼梦","id":3}]}}"""
            )
        )
        val d = ApiDetector.detect(logs, "红楼梦")
        assertNotNull(d)
        assertEquals("caption", d!!.titleField)
        assertEquals("data.results[]", d.listPath)
    }

    @Test
    fun noMatchReturnsNull() {
        // 响应是 HTML：不是接口
        val html = listOf(NetEntry(method = "GET", url = "https://demo.example/search?q=红楼梦", resp = "<html>...</html>"))
        assertNull(ApiDetector.detect(html, "红楼梦"))
        // 请求里不带关键词（关键词被加密/单独处理）
        val noKw = listOf(
            NetEntry(method = "POST", url = "https://demo.example/api/search", body = "sign=xyz", resp = """{"data":[{"title":"红楼梦"}]}""")
        )
        // 关键词不出现时退一步允许无关键词的那条，但不能瞎认 URL 里的带 {q}
        val d = ApiDetector.detect(noKw, "红楼梦")
        assertTrue(d == null || !d.searchUrl.contains("{q}"))
        // 空记录
        assertNull(ApiDetector.detect(emptyList(), "红楼梦"))
    }

    @Test
    fun replaceKwKeepsOthers() {
        assertEquals(
            "https://demo.example/s?q={q}&r=1",
            ApiDetector.replaceKw("https://demo.example/s?q=%E7%BA%A2%E6%A5%BC%E6%A2%A6&r=1", "红楼梦")
        )
        assertEquals("a={q}&b=2", ApiDetector.replaceKw("a=红楼梦&b=2", "红楼梦"))
        assertEquals("q={q}", ApiDetector.replaceKw("q={q}", "红楼梦"))
    }

    @Test
    fun toSourceKeepsSiteLink() {
        val d = DetectedSearch(
            method = "POST", searchUrl = "https://demo.example/api/search", postBody = "kw={q}",
            listPath = "data[]", titleField = "title", keywordParam = "kw"
        )
        val src = ApiDetector.toSource(d, "demo · 搜索", "site1")
        assertEquals("site1", src.siteId)
        assertEquals("POST", src.method)
        assertEquals("kw={q}", src.postBody)
        assertEquals("data[]", src.listPath)
        assertEquals("demo · 搜索", src.name)
    }
}
