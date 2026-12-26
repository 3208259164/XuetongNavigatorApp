/*
 * 学通导航 - 自定义书源解析根数组（0.1.83）
 *
 * 探测接口时若响应根就是 JSON 数组，会给出 listPath = __root[]；
 * 这里锁住 parseCustomList 与 BookParsers 能把包好的数组解开并取出条目。
 */

package com.yunx.app.data.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CustomListRootArrayTest {

    @Test
    fun parseRootArrayWithDetectedPath() {
        val d = DetectedSearch(
            method = "GET",
            searchUrl = "https://demo.example/search?q={q}",
            listPath = "__root[]",
            titleField = "name",
            authorField = "author",
            linkField = "id"
        )
        val src = ApiDetector.toSource(d, "demo", "site1")
        val hits = BookParsers.parseCustomList(
            """[{"id":9,"name":"红楼梦","author":"曹雪芹"}]""", src
        )
        assertNotNull(hits)
        hits!!
        assertEquals(1, hits.size)
        assertEquals("红楼梦", hits[0].title)
        assertEquals("曹雪芹", hits[0].meta)
        assertEquals("https://demo.example/9", hits[0].openUrl)
    }

    @Test
    fun parseObjectRootStillWorks() {
        val src = CustomBookSource(
            id = "s1", name = "demo", searchUrl = "https://demo.example/search?q={q}",
            listPath = "data.list[]", titleField = "title", authorField = "author"
        )
        val hits = BookParsers.parseCustomList(
            """{"data":{"list":[{"title":"水浒传","author":"施耐庵"}]}}""", src
        )
        assertNotNull(hits)
        assertEquals(1, hits!!.size)
        assertEquals("水浒传", hits[0].title)
    }
}
