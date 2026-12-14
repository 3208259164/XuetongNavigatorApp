/*
 * 学通导航 - PDF 阅读页
 *
 * WebView 不带 PDF 插件，直接打开 pdf 链接只会白屏，所以书籍里的 PDF
 * 先下载到应用缓存，再用系统自带的 PdfRenderer 逐页渲染成图片显示，
 * 不依赖任何第三方库，也不用跳出浏览器。
 */

package com.yunx.app.ui.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class PdfReaderActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL) ?: ""
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "PDF"
        if (url.isBlank()) {
            finish()
            return
        }
        setContent {
            MaterialTheme {
                PdfReaderScreen(url, title) { finish() }
            }
        }
    }

    companion object {
        const val EXTRA_URL = "pdf_url"
        const val EXTRA_TITLE = "pdf_title"
    }
}

private sealed class PdfState {
    data class Loading(val percent: Int, val bytes: Long, val total: Long) : PdfState()
    data class Ready(val file: File, val pages: Int) : PdfState()
    data class Error(val msg: String) : PdfState()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfReaderScreen(url: String, title: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var state by remember { mutableStateOf<PdfState>(PdfState.Loading(0, 0L, 0L)) }

    LaunchedEffect(url) {
        state = try {
            val f = withContext(Dispatchers.IO) {
                downloadPdf(ctx, url) { p, b, t -> state = PdfState.Loading(p, b, t) }
            }
            val pages = withContext(Dispatchers.IO) {
                val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                val r = PdfRenderer(fd)
                val n = r.pageCount
                r.close()
                fd.close()
                n
            }
            if (pages <= 0) PdfState.Error("这个文件没有可显示的页面") else PdfState.Ready(f, pages)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PdfState.Error(e.message ?: "打不开这个文件")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("←") }
                }
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (val s = state) {
                is PdfState.Loading -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Text(
                        if (s.bytes > 0 && s.total > 0) {
                            val done = s.bytes.toFloat() / 1024 / 1024
                            val all = s.total.toFloat() / 1024 / 1024
                            "正在下载 ${s.percent}% · %.1f / %.1f MB".format(done, all)
                        } else if (s.bytes > 0) {
                            "已下载 ${s.bytes / 1024 / 1024} MB"
                        } else "正在连接",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 14.dp)
                    )
                    Text(
                        "返回可取消下载",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                is PdfState.Error -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(s.msg, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Text("返回") }
                }

                is PdfState.Ready -> PdfPages(s.file, s.pages)
            }
        }
    }
}

@Composable
private fun PdfPages(file: File, pages: Int) {
    val density = LocalDensity.current.density
    val screenW = LocalConfiguration.current.screenWidthDp
    val widthPx = (screenW * density).toInt().coerceIn(320, 2000)

    val fd = remember(file) { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
    val renderer = remember(file) { PdfRenderer(fd) }
    val mutex = remember { Mutex() }
    DisposableEffect(file) {
        onDispose {
            runCatching { renderer.close() }
            runCatching { fd.close() }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Color(0xFF262626)),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(count = pages) { idx ->
            PdfPage(renderer, mutex, idx, widthPx)
        }
    }
}

@Composable
private fun PdfPage(renderer: PdfRenderer, mutex: Mutex, index: Int, widthPx: Int) {
    var bmp by remember(index) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(index) {
        if (bmp == null) {
            bmp = withContext(Dispatchers.IO) {
                runCatching { renderOne(renderer, mutex, index, widthPx) }.getOrNull()
            }
        }
    }
    DisposableEffect(index) {
        onDispose {
            bmp?.recycle()
            bmp = null
        }
    }

    val b = bmp
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = "第 ${index + 1} 页",
                modifier = Modifier.fillMaxWidth(),
                contentScale = ContentScale.FillWidth
            )
        } else {
            Box(Modifier.fillMaxWidth().height(460.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}

private suspend fun renderOne(r: PdfRenderer, mutex: Mutex, index: Int, widthPx: Int): Bitmap =
    mutex.withLock {
        r.openPage(index).use { page ->
            val w = widthPx
            val h = (page.height.toFloat() * w / page.width).toInt().coerceIn(1, 8000)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(AColor.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    }

private suspend fun downloadPdf(ctx: Context, url: String, onProgress: (Int, Long, Long) -> Unit): File {
    val dir = File(ctx.cacheDir, "nav_pdfs").apply { mkdirs() }
    val name = md5(url) + ".pdf"
    val out = File(dir, name)
    // 已经下过就直接用，收藏里反复打开不重复耗流量
    if (out.isFile && out.length() > 2048) return out

    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10000
        readTimeout = 40000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0")
    }
    try {
        if (conn.responseCode !in 200..299) throw IllegalStateException("下载失败：HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong
        onProgress(0, 0L, if (total > 0) total else 0L)
        val tmp = File(dir, "$name.tmp")
        conn.inputStream.use { ins ->
            tmp.outputStream().use { outs ->
                val buf = ByteArray(64 * 1024)
                var read = 0L
                while (true) {
                    // 退出页面时协程取消，下载立即停下，不留半个文件
                    coroutineContext.ensureActive()
                    val n = ins.read(buf)
                    if (n < 0) break
                    outs.write(buf, 0, n)
                    read += n
                    onProgress(
                        if (total > 0) (read * 100 / total).toInt().coerceIn(0, 100) else 0,
                        read, if (total > 0) total else 0L
                    )
                }
            }
        }
        if (tmp.length() < 2048) {
            tmp.delete()
            throw IllegalStateException("文件为空，可能链接已失效")
        }
        if (out.exists()) out.delete()
        if (!tmp.renameTo(out)) {
            out.writeBytes(tmp.readBytes())
            tmp.delete()
        }
        return out
    } finally {
        conn.disconnect()
    }
}

private fun md5(s: String): String {
    val d = MessageDigest.getInstance("MD5").digest(s.toByteArray())
    val sb = StringBuilder()
    for (b in d) sb.append(String.format("%02x", b.toInt() and 0xFF))
    return sb.toString()
}
