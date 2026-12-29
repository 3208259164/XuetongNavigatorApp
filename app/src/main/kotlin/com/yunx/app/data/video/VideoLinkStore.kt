/*
 * 学通导航 - 视频清单存取与导入（0.1.108）
 *
 * 清单条目存 Room 的 video_links 表（和源表 video_sources 分开）；
 * 导入时用 VideoLinkStream 流式分批读文件，每批 500 条写库（url 唯一索引去重），进度写进 LinkImportProgress 供界面显示。
 */
package com.yunx.app.data.video

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.yunx.app.data.db.AppDatabase
import com.yunx.app.data.db.VideoLinkEntity
import com.yunx.app.data.db.VideoSourceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 界面用的一条清单视频 */
data class VideoLink(
    val id: Long,
    val title: String,
    val url: String,
    val thumb: String,
    val duration: String,
    val group: String
)

class LinkImportProgress {
    @Volatile
    var bytesRead: Long = 0
    @Volatile
    var readRows: Int = 0
    @Volatile
    var addedRows: Int = 0
    @Volatile
    var skipped: Int = 0
}

data class LinkImportResult(
    val read: Int,
    val added: Int,
    val skipped: Int,
    val error: String? = null
)

object VideoLinkStore {

    private const val BATCH = 500

    fun linkOf(e: VideoLinkEntity): VideoLink =
        VideoLink(e.id, e.title, e.url, e.thumb, e.duration, e.grp)

    suspend fun page(ctx: Context, grp: String, kw: String, limit: Int, offset: Int): List<VideoLink> =
        withContext(Dispatchers.IO) {
            runCatching {
                AppDatabase.get(ctx).videoLinkDao().page(grp, kw, limit, offset).map { linkOf(it) }
            }.getOrDefault(emptyList())
        }

    suspend fun count(ctx: Context, grp: String, kw: String): Int = withContext(Dispatchers.IO) {
        runCatching { AppDatabase.get(ctx).videoLinkDao().count(grp, kw) }.getOrDefault(0)
    }

    suspend fun groups(ctx: Context): List<String> = withContext(Dispatchers.IO) {
        runCatching { AppDatabase.get(ctx).videoLinkDao().groups() }.getOrDefault(emptyList())
    }

    suspend fun delete(ctx: Context, id: Long) {
        withContext(Dispatchers.IO) { runCatching { AppDatabase.get(ctx).videoLinkDao().deleteById(id) } }
    }

    suspend fun clear(ctx: Context) {
        withContext(Dispatchers.IO) { runCatching { AppDatabase.get(ctx).videoLinkDao().clear() } }
    }

    /** 从本地文件（SAF Uri）流式导入：不带 5MB 限制，也不先攒在内存里，边读边分批写库 */
    suspend fun importFromUri(
        ctx: Context,
        uri: Uri,
        srcName: String,
        progress: LinkImportProgress,
        onCounter: (SubFileReader.CountingInputStream) -> Unit = {}
    ): LinkImportResult = withContext(Dispatchers.IO) {
        var read = 0
        var added = 0
        var skipped = 0
        var err: String? = null
        try {
            val dao = AppDatabase.get(ctx).videoLinkDao()
            val inp = ctx.contentResolver.openInputStream(uri)
            if (inp == null) {
                return@withContext LinkImportResult(0, 0, 0, "打不开这个文件（系统没给出数据流）")
            }
            // 计数流回调给界面（另起一个 ticker 读已读字节数）
            val reader = SubFileReader.openReader(inp) { c -> onCounter(c) }
            reader.use { r ->
                val stream = VideoLinkStream(r)
                val now = System.currentTimeMillis()
                while (true) {
                    val b = stream.nextBatch(BATCH)
                    read += b.rows.size
                    progress.readRows = b.total
                    b.error?.let { err = it }
                    if (b.rows.isNotEmpty()) {
                        val rows = b.rows.mapIndexed { i, row ->
                            VideoLinkEntity(
                                title = row.title,
                                url = row.url.trim(),
                                thumb = row.thumb,
                                duration = row.duration,
                                grp = row.group,
                                src = srcName,
                                addedAt = now - i
                            )
                        }
                        val ids = dao.insertAll(rows)
                        val ok = ids.count { it != -1L }
                        added += ok
                        skipped += rows.size - ok
                        progress.addedRows = added
                        progress.skipped = skipped
                    }
                    if (b.done) break
                }
            }
        } catch (e: Exception) {
            err = "导入失败：" + (e.message ?: e.javaClass.simpleName)
        }
        progress.readRows = read
        progress.addedRows = added
        progress.skipped = skipped
        LinkImportResult(read, added, skipped, err)
    }

    /**
     * 把误导入成「源」的视频行挪回清单（0.1.108）：
     * 地址是播放页 / 嵌入页 / 直链（不是 MacCMS 接口）的源条目，写进 video_links 并从源表删除。
     */
    suspend fun moveFromSources(ctx: Context, play: List<VideoSourceEntity>, keep: List<VideoSourceEntity>): Int {
        if (play.isEmpty()) return 0
        val db = AppDatabase.get(ctx)
        val now = System.currentTimeMillis()
        val links = play.mapIndexed { i, s ->
            VideoLinkEntity(
                title = s.name.ifBlank { VideoLinkParser.hostOf(s.api) },
                url = s.api,
                src = "从源列表迁移",
                addedAt = now - i
            )
        }
        var moved = 0
        runCatching {
            moved = db.videoLinkDao().insertAll(links).count { it != -1L }
        }
        runCatching {
            db.withTransaction {
                db.videoSourceDao().clear()
                keep.mapIndexed { i, s -> VideoSourceEntity(s.id, s.name, s.api, s.on, i) }
                    .chunked(BATCH).forEach { db.videoSourceDao().insertAll(it) }
            }
        }
        return moved
    }
}
