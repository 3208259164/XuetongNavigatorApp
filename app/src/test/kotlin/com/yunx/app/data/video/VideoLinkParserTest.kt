/*
 * 学通导航 - 视频清单解析单测（0.1.108）
 */
package com.yunx.app.data.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class VideoLinkParserTest {

    private val header = "id,title,embed,embed_url,thumb,duration,tags,categories,studio,content_type,published_at,views,description"

    private fun csvRow(id: Int, title: String, url: String, dur: Int = 120): String =
        "$id,$title,\"<iframe src=\"\"$url\"\" width=\"640\" height=\"360\"></iframe>\",$url," +
            "https://img.example.com/$id.webp,$dur,,catA|catB,studioX,amateur,2026-01-01T00:00:00Z,0,desc"

    @Test
    fun csvWithHeaderMapsColumns() {
        val raw = header + "\n" + csvRow(101, "第一部 片子", "https://play.example.com/player/embed/101/", 1664) + "\n" +
            csvRow(102, "第二部", "https://play.example.com/player/embed/102/", 90) + "\n"
        val s = VideoLinkStream(StringReader(raw))
        val b = s.nextBatch(50)
        assertTrue(b.done)
        assertEquals(2, b.rows.size)
        val r0 = b.rows[0]
        assertEquals("第一部 片子", r0.title)
        assertEquals("https://play.example.com/player/embed/101/", r0.url)
        assertEquals("https://img.example.com/101.webp", r0.thumb)
        assertEquals("1664", r0.duration)
        assertEquals("catA / catB", r0.group)
        assertEquals(0, b.skipped)
    }

    @Test
    fun csvWithoutHeaderFallsBackToTitleAndUrl() {
        val raw = "片子A,https://a.com/v/1.mp4\n片子B,https://a.com/v/2.mp4\n"
        val s = VideoLinkStream(StringReader(raw))
        val b = s.nextBatch(10)
        assertEquals(2, b.rows.size)
        assertEquals("片子A", b.rows[0].title)
        assertEquals("https://a.com/v/1.mp4", b.rows[0].url)
    }

    @Test
    fun iframeCellExtractsSrc() {
        val raw = "title,embed\n片A,\"<iframe src=\"\"https://x.com/embed/1/\"\"></iframe>\"\n"
        val s = VideoLinkStream(StringReader(raw))
        val b = s.nextBatch(10)
        assertEquals(1, b.rows.size)
        assertEquals("https://x.com/embed/1/", b.rows[0].url)
    }

    @Test
    fun m3uPlaylistParsed() {
        val raw = "#EXTM3U\n#EXTINF:-1 tvg-logo=\"https://l/1.png\" group-title=\"G1\",频道一\nhttps://cdn.example.com/a.m3u8\n" +
            "#EXTINF:-1 group-title=\"G2\",频道二\nhttps://cdn.example.com/b.m3u8\n"
        val s = VideoLinkStream(StringReader(raw))
        val b = s.nextBatch(10)
        assertEquals(2, b.rows.size)
        assertEquals("频道一", b.rows[0].title)
        assertEquals("https://l/1.png", b.rows[0].thumb)
        assertEquals("G1", b.rows[0].group)
        assertEquals("https://cdn.example.com/a.m3u8", b.rows[0].url)
        assertEquals("频道二", b.rows[1].title)
        assertEquals("G2", b.rows[1].group)
    }

    @Test
    fun streamPagesAcrossBatches() {
        val sb = StringBuilder(header).append('\n')
        for (i in 0 until 1200) sb.append(csvRow(i, "片$i", "https://play.example.com/player/embed/$i/")).append('\n')
        val s = VideoLinkStream(StringReader(sb.toString()))
        val all = ArrayList<VideoLinkRow>()
        var batches = 0
        var done = false
        while (!done && batches < 30) {
            val b = s.nextBatch(200)
            batches++
            all.addAll(b.rows)
            done = b.done
        }
        assertTrue(done)
        assertEquals(1200, all.size)
        assertEquals(6, batches)
        assertEquals("https://play.example.com/player/embed/1199/", all[1199].url)
    }

    @Test
    fun playPageDetection() {
        assertTrue(VideoLinkParser.isPlayPageUrl("https://adultembed.com/player/embed/7259099/"))
        assertTrue(VideoLinkParser.isPlayPageUrl("https://a.com/v/x.mp4"))
        assertTrue(VideoLinkParser.isPlayPageUrl("https://cdn.example.com/a.m3u8?k=1"))
        assertFalse(VideoLinkParser.isPlayPageUrl("https://cj.lziapi.com/api.php/provide/vod/"))
        assertFalse(VideoLinkParser.isPlayPageUrl("http://example.com/api.php/provide/vod/at/json"))
    }

    @Test
    fun cleanTextAndHelpers() {
        assertEquals("标题 内容", VideoLinkParser.cleanText("<b>标题</b>&nbsp;内容"))
        assertEquals("https://x.com/embed/1/", VideoLinkParser.iframeSrc("<iframe src=\"https://x.com/embed/1/\"></iframe>"))
        assertNull(VideoLinkParser.iframeSrc("no iframe here"))
    }

    @Test
    fun embedPageMultipleSources() {
        val html = "VIDEO_ID = 123; SOURCES = [{\"id\": 111, \"label\": \"Server 1\", \"source_type\": \"embed\"}, " +
            "{\"id\": 222, \"label\": \"Server 2 (Direct CDN)\", \"source_type\": \"direct\"}]; NONCE = \"abcdef123456\";"
        val infos = VideoLinkParser.embedResolveInfos(html, "https://x.com/player/embed/123/")
        assertEquals(2, infos.size)
        assertEquals("111", infos[0].sourceId)
        assertEquals("222", infos[1].sourceId)
        assertEquals("abcdef123456", infos[1].nonce)
        assertEquals("123", infos[1].videoId)
    }

    @Test
    fun embedPageDetection() {
        // 0.1.110：Doodstream 等外链播放页不能当 mp4 交给播放器
        assertTrue(VideoLinkParser.looksLikeEmbedPage("https://my3cloud.com/e/mxbptrom7fr6?autoplay=1&s=ae.direct"))
        assertTrue(VideoLinkParser.looksLikeEmbedPage("https://doodstream.com/e/abc123"))
        assertFalse(VideoLinkParser.looksLikeEmbedPage("https://cdn.arabx.sbs/wp-content/uploads/2026/12/f4829a238fa63fb4587579b26b3eed2b.mp4"))
        assertFalse(VideoLinkParser.looksLikeEmbedPage("https://adultembed.com/player/embed/38905/"))
    }

    @Test
    fun embedPageHelpers() {
        val html = "<script>var NONCE = \"abc123\", VIDEO_ID = 7259099; var SOURCES = [{\"id\": 11760385, \"label\": \"Server 1\"}];</script>"
        val info = VideoLinkParser.embedResolveInfo(html, "https://x.com/player/embed/7259099/")
        assertNotNull(info)
        assertEquals("abc123", info!!.nonce)
        assertEquals("7259099", info.videoId)
        assertEquals("11760385", info.sourceId)
        assertNull(VideoLinkParser.embedResolveInfo("<html>no player</html>", "https://x.com/player/embed/1/"))
        assertEquals("https://cdn.a.com/v.mp4", VideoLinkParser.extractMediaUrl("{\"src\":\"https:\\/\\/cdn.a.com\\/v.mp4\"}", "https://x.com/p"))
        assertEquals("https://x.com/media/a.m3u8", VideoLinkParser.extractMediaUrl("<video src=\"/media/a.m3u8\"></video>", "https://x.com/p"))
    }

    @Test
    fun csvWithoutHeaderPicksThumb() {
        // 0.1.113：adultembed 导出没有表头，封面在 iframe 后面两列，以前无表头时不读封面导致列表没图
        val line = "<iframe src=\"https://adultembed.com/player/embed/38905/\" width=\"640\" height=\"360\"></iframe>|" +
            "https://adultembed.com/media/thumbnails/webp/pz-38905-f.webp|https://adultembed.com/media/thumbnails/webp/pz-38905-f.webp|" +
            "YesGirlz - Title|Fishnet|||2351|5|0|0"
        val s = VideoLinkStream(StringReader(line + "\n" +
            "<iframe src=\"https://adultembed.com/player/embed/39013/\"></iframe>|https://thumbcdn.com/snaps/81z5pfnm9wfxo75o.jpg|" +
            "https://thumbcdn.com/snaps/81z5pfnm9wfxo75o.jpg|Second Clip|squirt|||1705|0|0|0\n"))
        val r = s.nextBatch(10).rows
        assertEquals(2, r.size)
        assertEquals("https://adultembed.com/player/embed/38905/", r[0].url)
        assertEquals("YesGirlz - Title", r[0].title)
        assertEquals("https://adultembed.com/media/thumbnails/webp/pz-38905-f.webp", r[0].thumb)
        assertEquals("Second Clip", r[1].title)
        assertEquals("https://thumbcdn.com/snaps/81z5pfnm9wfxo75o.jpg", r[1].thumb)
        // 无表头的 片子A,video 这类老格式不能把地址当封面
        val s2 = VideoLinkStream(StringReader("片子A,https://a.com/v/1.mp4\n"))
        assertEquals("", s2.nextBatch(10).rows[0].thumb)
        assertTrue(VideoLinkParser.looksLikeImageUrl("https://thumbcdn.com/snaps/ixywkpwsz57m0y84.jpg"))
        assertFalse(VideoLinkParser.looksLikeImageUrl("https://adultembed.com/player/embed/38905/"))
    }
}
