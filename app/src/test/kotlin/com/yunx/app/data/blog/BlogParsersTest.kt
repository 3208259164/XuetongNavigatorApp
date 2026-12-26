package com.yunx.app.data.blog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学通导航 0.1.76：玩机博客纯解析函数的 JVM 单测。
 */
class BlogParsersTest {

    @Test
    fun `normalizeDate 认 RSS 的 RFC822 日期`() {
        assertEquals("2026-12-25", BlogParsers.normalizeDate("Fri, 25 Dec 2026 03:51:52 +0000"))
        assertEquals("2026-01-05", BlogParsers.normalizeDate("Mon, 5 Jan 2026 00:00:00 +0800"))
        assertEquals("", BlogParsers.normalizeDate("没有日期"))
    }

    @Test
    fun `normalizeDate 认 ISO 日期并优先于英文日期`() {
        assertEquals("2026-12-26", BlogParsers.normalizeDate("2026-12-26T10:00:00+08:00"))
        assertEquals("2026-12-26", BlogParsers.normalizeDate("发布于 2026-12-26 10:00"))
    }

    @Test
    fun `stripHtml 去标签、实体与多余空白`() {
        assertEquals("标题 内容 …", BlogParsers.stripHtml("<p>标题</p>\n  <b>内容</b>&nbsp;&#8230;"))
        assertEquals("A & B", BlogParsers.stripHtml("A &amp; B"))
    }

    @Test
    fun `decodeEntities 还原常见实体`() {
        assertEquals("a & b – c — d … \"e\" 'f'", BlogParsers.decodeEntities("a &#038; b &#8211; c &#8212; d &#8230; &quot;e&quot; &#039;f&#039;"))
    }

    @Test
    fun `parseGndown 提取文章链接、标题与末尾日期，去重并过滤短标题`() {
        val html = """
            <a href="https://www.gndown.com/12345.html">短</a>
            <a href="https://www.gndown.com/12346.html"><span>某某软件 V1.2 正式版发布</span> 2026-12-25</a>
            <a href="https://www.gndown.com/12346.html">某某软件 V1.2 正式版发布 2026-12-25</a>
            <a href="https://www.gndown.com/12347.html">另一款工具更新日志</a>
        """.trimIndent()
        val list = BlogParsers.parseGndown(html)
        assertEquals(2, list.size)
        assertEquals("某某软件 V1.2 正式版发布", list[0].title)
        assertEquals("https://www.gndown.com/12346.html", list[0].link)
        assertEquals("2026-12-25", list[0].date)
        assertEquals("另一款工具更新日志", list[1].title)
        assertEquals("", list[1].date)
    }

    @Test
    fun `parseGndown 最多 40 条`() {
        val html = (1..50).joinToString("\n") {
            """<a href="https://www.gndown.com/$it.html">测试文章标题第 $it 篇</a>"""
        }
        assertEquals(40, BlogParsers.parseGndown(html).size)
        assertTrue(BlogParsers.parseGndown("").isEmpty())
    }
}
