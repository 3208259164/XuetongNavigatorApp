/*
 * 学通导航 - 嗅探资源的体积 / MIME 探测（0.1.96）
 *
 * WebView 的 shouldInterceptRequest 只能拿到请求、拿不到响应头；
 * 资源列表打开时对「还没有大小和类型」的条目补一次 HEAD（拿 Content-Length / Content-Type），
 * HEAD 不给大小的网站退回 Range: bytes=0-0 读 Content-Range。4 路并发、单次打开最多 40 条。
 */
package com.yunx.app.data.sniff

import com.yunx.app.data.network.HttpClients
import okhttp3.Request
import java.util.concurrent.Executors

object SniffProbe {

    private val pool = Executors.newFixedThreadPool(4)

    fun probe(
        items: List<SniffItem>,
        headersOf: (SniffItem) -> Map<String, String>,
        limit: Int = 40,
        onUpdate: (url: String, mime: String, size: Long) -> Unit
    ) {
        val targets = items.filter { it.size < 0 || it.mime.isBlank() }.take(limit)
        if (targets.isEmpty()) return
        val client = HttpClients.apiClient()
        for (it in targets) {
            pool.execute {
                runCatching {
                    var mime = ""
                    var size = -1L
                    val hs = runCatching { headersOf(it) }.getOrDefault(emptyMap())
                    val hb = Request.Builder().url(it.url)
                    for ((k, v) in hs) runCatching { hb.header(k, v) }
                    val head = runCatching { client.newCall(hb.method("HEAD", null).build()).execute() }.getOrNull()
                    if (head != null) {
                        head.use { r ->
                            if (r.isSuccessful) {
                                mime = r.header("Content-Type") ?: ""
                                val cl = r.header("Content-Length")?.toLongOrNull() ?: -1L
                                if (cl > 0) size = cl
                            }
                        }
                    }
                    if (size < 0) {
                        val gb = Request.Builder().url(it.url)
                        for ((k, v) in hs) runCatching { gb.header(k, v) }
                        gb.header("Range", "bytes=0-0")
                        val g = runCatching { client.newCall(gb.build()).execute() }.getOrNull()
                        if (g != null) {
                            g.use { r ->
                                if (mime.isBlank()) mime = r.header("Content-Type") ?: ""
                                val cr = r.header("Content-Range") ?: ""
                                val slash = cr.lastIndexOf('/')
                                if (slash > 0) {
                                    val total = cr.substring(slash + 1).trim().toLongOrNull()
                                    if (total != null && total > 0) size = total
                                } else if (r.isSuccessful) {
                                    val cl = r.header("Content-Length")?.toLongOrNull() ?: -1L
                                    if (cl > 0) size = cl
                                }
                            }
                        }
                    }
                    if (mime.isNotBlank() || size >= 0) {
                        runCatching { onUpdate(it.url, mime, size) }
                    }
                }
            }
        }
    }
}
