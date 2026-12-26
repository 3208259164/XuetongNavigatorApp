package com.yunx.app.data.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学通导航 0.1.79：公版电子书接口解析的 JVM 单测（古腾堡 Gutendex / 维基文库）。
 */
class BookParsersTest {

    @Test
    fun `parseGutendex 取纯文本 utf-8 直链、作者、语言与文件名`() {
        val raw = """
        {"count":1,"results":[
          {"id":1342,"title":"Pride and Prejudice","authors":[{"name":"Austen, Jane"}],
           "languages":["en"],
           "formats":{"text/html":"https://www.gutenberg.org/cache/epub/1342/pg1342-images.html",
                      "text/plain; charset=utf-8":"https://www.gutenberg.org/ebooks/1342.txt.utf-8"}}
        ]}
        """.trimIndent()
        val list = BookParsers.parseGutendex(raw)
        assertNotNull(list)
        assertEquals(1, list!!.size)
        val b = list[0]
        assertEquals(BookApi.SRC_GUTENBERG, b.source)
        assertEquals("古腾堡", b.sourceName)
        assertEquals("Pride and Prejudice", b.title)
        assertEquals("Austen, Jane · 英", b.meta)
        assertEquals("https://www.gutenberg.org/ebooks/1342.txt.utf-8", b.readUrl)
        assertEquals("https://www.gutenberg.org/cache/epub/1342/pg1342-images.html", b.openUrl)
        assertEquals("Pride and Prejudice.txt", b.fileName)
    }

    @Test
    fun `parseGutendex 没有 utf-8 纯文本时退到任意 text-plain，再没有就只给网页`() {
        val raw = """
        {"results":[
          {"id":1,"title":"Book One","authors":[],"languages":["zh"],
           "formats":{"text/plain; charset=us-ascii":"https://www.gutenberg.org/files/1/1.txt"}},
          {"id":2,"title":"Book Two","authors":[{"name":"A"},{"name":"B"}],"languages":["fr","en"],
           "formats":{"application/epub+zip":"https://www.gutenberg.org/ebooks/2.epub"}}
        ]}
        """.trimIndent()
        val list = BookParsers.parseGutendex(raw)!!
        assertEquals(2, list.size)
        assertEquals("https://www.gutenberg.org/files/1/1.txt", list[0].readUrl)
        assertEquals("佚名 · 中", list[0].meta)
        assertEquals("", list[1].readUrl)
        assertEquals("https://www.gutenberg.org/ebooks/2", list[1].openUrl)
        assertEquals("A、B · 法/英", list[1].meta)
    }

    @Test
    fun `parseGutendex 空列表返回空、非 JSON 返回 null`() {
        assertEquals(0, BookParsers.parseGutendex("""{"count":0,"results":[]}""")!!.size)
        assertNull(BookParsers.parseGutendex("不是 JSON"))
        assertNull(BookParsers.parseGutendex("""{"detail":"not found"}"""))
    }

    @Test
    fun `parseWikisource 取标题与去标签摘要并拼网页地址`() {
        val raw = """
        {"batchcomplete":"","query":{"searchinfo":{"totalhits":2},"search":[
          {"ns":0,"title":"红楼梦","snippet":"清代长篇小说，<span class=\"searchmatch\">红楼梦</span> 又名石头记 &amp; 情僧录"},
          {"ns":0,"title":"红楼梦 卷一","snippet":"<span class=\"searchmatch\">红楼梦</span>"}
        ]}}
        """.trimIndent()
        val list = BookParsers.parseWikisource(raw)!!
        assertEquals(2, list.size)
        assertEquals(BookApi.SRC_WIKISOURCE, list[0].source)
        assertEquals("维基文库", list[0].sourceName)
        assertEquals("红楼梦", list[0].title)
        // stripHtml 把标签换成空格：」，" 后跟一个空格，随后多空格压成一个
        assertEquals("清代长篇小说， 红楼梦 又名石头记 & 情僧录", list[0].snippet)
        assertEquals("", list[0].readUrl)
        assertEquals("https://zh.wikisource.org/wiki/%E7%BA%A2%E6%A5%BC%E6%A2%A6_%E5%8D%B7%E4%B8%80", list[1].openUrl)
    }

    @Test
    fun `parseWikisource 空结果与非法输入`() {
        assertEquals(0, BookParsers.parseWikisource("""{"query":{"search":[]}}""")!!.size)
        assertNull(BookParsers.parseWikisource("""{"error":{"code":"x"}}"""))
        assertNull(BookParsers.parseWikisource("不是 JSON"))
    }

    @Test
    fun `safeFileName 去掉路径不允许的字符`() {
        assertEquals("a b c d", BookParsers.safeFileName("a/b\\c:d"))
        assertEquals("book", BookParsers.safeFileName("   "))
        assertTrue(BookParsers.safeFileName("长".repeat(100)).length <= 60)
        assertEquals("英", BookParsers.langName("EN"))
        assertEquals("xx", BookParsers.langName("xx"))
    }

    @Test
    fun `parseShuge 按 article 切块取标题链接与摘要`() {
        val html = """
            <div><article><h2 class='portfolio-grid-title entry-title '><a href='https://www.shuge.org/view/lun_yu/'>论语集说</a></h2>
            <div class='grid-entry-excerpt entry-content'>《论语集说》是宋代蔡节编撰的集注本。</div></article>
            <article><h2 class='portfolio-grid-title entry-title '><a href='https://www.shuge.org/view/other/'>其他</a></h2>
            <div class='grid-entry-excerpt entry-content'>另一本。</div></article></div>
        """.trimIndent()
        val list = BookParsers.parseShuge(html)
        assertEquals(2, list.size)
        assertEquals(BookApi.SRC_SHUGE, list[0].source)
        assertEquals("书格", list[0].sourceName)
        assertEquals("论语集说", list[0].title)
        assertEquals("https://www.shuge.org/view/lun_yu/", list[0].openUrl)
        assertTrue(list[0].snippet.startsWith("《论语集说》"))
    }

    @Test
    fun `parseMarxists 按别名展开匹配首页链接并补全地址`() {
        assertEquals(listOf("马克思", "列宁", "斯大林", "毛泽东"), BookParsers.expandMarxQuery("马列"))
        assertEquals(listOf("我的"), BookParsers.expandMarxQuery("我的"))
        val html = """<a href="marx/index.htm">马克思</a><a href="lenin/index.htm">列宁</a><a href="other.htm">别的内容</a><a href="https://x.example.com/c">马克思全集</a>"""
        val list = BookParsers.parseMarxists(html, "马列")
        assertEquals(3, list.size)
        assertEquals("马克思", list[0].title)
        assertEquals("https://marxists.org.cn.incn.me/chinese/marx/index.htm", list[0].openUrl)
        assertEquals("列宁", list[1].title)
        assertEquals("https://marxists.org.cn.incn.me/chinese/lenin/index.htm", list[1].openUrl)
        assertEquals("https://x.example.com/c", list[2].openUrl)
    }

    @Test
    fun `parseCustomList 按配置路径取列表并拼链接`() {
        val src = CustomBookSource(
            id = "s1", name = "测试书源", searchUrl = "https://api.example.com/search?q={q}",
            listPath = "data.list[]", titleField = "name", authorField = "author.name",
            linkField = "bid", linkTpl = "https://example.com/book/{id}"
        )
        val raw = """{"data":{"list":[{"name":"书一","author":{"name":"张三"},"bid":"b1"},{"name":"书二","bid":"b2"},{"name":""}]}}"""
        val list = BookParsers.parseCustomList(raw, src)!!
        assertEquals(2, list.size)
        assertEquals("测试书源", list[0].sourceName)
        assertEquals("书一", list[0].title)
        assertEquals("张三", list[0].meta)
        assertEquals("https://example.com/book/b1", list[0].openUrl)
        assertNull(BookParsers.parseCustomList("<html>不是 JSON</html>", src))
        // 相对链接补全成 searchUrl 的域名
        assertEquals("https://api.example.com/x/y", BookParsers.absUrl("https://api.example.com/search?q=1", "/x/y"))
    }
}
