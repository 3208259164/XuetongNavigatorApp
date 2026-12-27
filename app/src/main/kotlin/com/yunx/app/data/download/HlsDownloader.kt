/*
 * YunX (云析) - A network drive share-link parser and high-speed downloader for Android.
 * Copyright (C) 2026 CYQawa
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.yunx.app.data.download

import android.util.Log
import com.yunx.app.R
import com.yunx.app.data.network.HttpClients
import com.yunx.app.util.AppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.coroutineContext

/** 一个清晰度变体（master playlist 里的一条 #EXT-X-STREAM-INF） */
data class HlsVariant(val bandwidth: Long, val resolution: String, val url: String)

/** 一段的加密信息（只支持 AES-128；SAMPLE-AES 直接拒绝） */
data class HlsKey(val method: String, val uri: String, val iv: ByteArray?)

/** 分片：绝对 URL、媒体序号、所属 key、可选的字节区间（EXT-X-BYTERANGE） */
data class HlsSegment(val url: String, val seq: Long, val key: HlsKey?, val range: LongRange?)

/** Bounded HLS downloader that never forwards credentials across origins. */
object HlsDownloader {
    private const val TAG = "YunX-HLS"
    private const val MAX_REDIRECTS = 5
    private const val MAX_PLAYLIST_BYTES = 1024 * 1024L
    private const val MAX_SEGMENTS = 20_000
    private const val MAX_SEGMENT_BYTES = 512L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 100L * 1024 * 1024 * 1024
    private const val PARALLEL = 6
    private const val RETRIES = 3

    private val ATTR_RE = Regex("([A-Za-z0-9-]+)=(\"[^\"]*\"|[^,]*)")

    // Redirects are handled here so a cross-origin hop cannot inherit Cookie/Authorization.
    private val client get() = HttpClients.apiClient().newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * 列出 m3u8 的清晰度变体（master playlist 才有；不是 master 或取不到时返回空列表）。
     * 嗅探弹窗里点 m3u8 的下载前调用，多个变体时让用户选。
     */
    suspend fun listVariants(url: String, headers: Map<String, String>): List<HlsVariant> =
        withContext(Dispatchers.IO) {
            val credentialOrigin = HlsRequestPolicy.initialUrl(url) ?: return@withContext emptyList()
            runCatching {
                val master = fetchText(credentialOrigin, credentialOrigin, headers)
                    ?: return@runCatching emptyList()
                parseVariants(master.finalUrl, master.text)
            }.getOrDefault(emptyList())
        }

    suspend fun download(
        url: String,
        headers: Map<String, String>,
        destFile: File,
        onBytes: suspend (Long) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val credentialOrigin = HlsRequestPolicy.initialUrl(url) ?: run {
            Log.w(TAG, "拒绝非 HTTPS 或无效的 HLS 地址")
            return@withContext false
        }

        runCatching {
            val master = fetchText(credentialOrigin, credentialOrigin, headers) ?: return@runCatching false
            var media = master
            val variants = parseVariants(master.finalUrl, master.text)
            if (variants.isNotEmpty()) {
                // 默认取最高码率；用户要选清晰度时在嗅探弹窗先选，再把这个具体地址交给下载器
                val pick = variants.maxByOrNull { it.bandwidth } ?: return@runCatching false
                val vUrl = HlsRequestPolicy.resolve(master.finalUrl, pick.url) ?: return@runCatching false
                media = fetchText(vUrl, credentialOrigin, headers) ?: return@runCatching false
            }
            val segments = parseSegments(media.finalUrl, media.text)
            if (segments.isEmpty()) return@runCatching false
            val initUri = parseMapUri(media.text)?.let { HlsRequestPolicy.resolve(media.finalUrl, it) }
            val initRange = parseMapRange(media.text)

            destFile.parentFile?.mkdirs()
            val keyCache = HashMap<String, ByteArray>()
            FileOutputStream(destFile, false).use { out ->
                var total = 0L
                if (initUri != null) {
                    val init = fetchBytes(initUri, credentialOrigin, headers, initRange, MAX_SEGMENT_BYTES)
                        ?: return@runCatching false
                    if (init.isEmpty()) return@runCatching false
                    out.write(init)
                    total = checkedTotal(total, init.size.toLong())
                    onBytes(init.size.toLong())
                }
                var index = 0
                while (index < segments.size) {
                    val end = minOf(index + PARALLEL, segments.size)
                    val parts = coroutineScope {
                        (index until end).map { i ->
                            async { fetchSegment(segments[i], credentialOrigin, headers, keyCache) }
                        }.awaitAll()
                    }
                    for (k in parts.indices) {
                        val bytes = parts[k]
                        if (bytes == null) {
                            Log.w(TAG, "HLS 分片失败 index=" + (index + k))
                            return@runCatching false
                        }
                        out.write(bytes)
                        total = checkedTotal(total, bytes.size.toLong())
                        onBytes(bytes.size.toLong())
                    }
                    if (index % 60 == 0) Log.d(TAG, "HLS 分片 " + end + "/" + segments.size)
                    index = end
                }
                Log.d(TAG, "HLS 下载完成 segments=" + segments.size + " size=" + total)
            }
            true
        }.onFailure {
            Log.e(TAG, "HLS 下载失败: " + it.message)
        }.getOrDefault(false).also { success ->
            if (!success) destFile.delete()
        }
    }

    private data class FetchedText(val finalUrl: HttpUrl, val text: String)

    /** 取一个分片：带重试（3 次退避），AES-128 的在这里解密 */
    private suspend fun fetchSegment(
        seg: HlsSegment,
        credentialOrigin: HttpUrl,
        headers: Map<String, String>,
        keyCache: MutableMap<String, ByteArray>
    ): ByteArray? {
        val target = seg.url.toHttpUrlOrNull() ?: return null
        var last: ByteArray? = null
        for (attempt in 1..RETRIES) {
            try {
                val raw = fetchBytes(target, credentialOrigin, headers, seg.range, MAX_SEGMENT_BYTES)
                if (raw != null) {
                    last = raw
                    break
                }
            } catch (e: Throwable) {
                Log.w(TAG, "分片重试 " + attempt + "/" + RETRIES + ": " + e.message)
            }
            if (attempt < RETRIES) delay(300L * attempt)
        }
        if (last == null) return null
        val key = seg.key ?: return last
        if (key.method != "AES-128") return null
        val keyBytes = keyCache[key.uri] ?: run {
            val fetched = runCatching {
                val ku = key.uri.toHttpUrlOrNull() ?: return@runCatching null
                fetchBytes(ku, credentialOrigin, headers, null, 1024)
            }.getOrNull() ?: return null
            keyCache[key.uri] = fetched
            fetched
        }
        return runCatching {
            decryptAes128(last, keyBytes, key.iv ?: ivForSequence(seg.seq))
        }.onFailure { Log.w(TAG, "AES-128 解密失败: " + it.message) }.getOrNull()
    }

    /** 解析 master playlist 的变体行（纯函数） */
    internal fun parseVariants(playlistUrl: HttpUrl, text: String): List<HlsVariant> {
        val lines = text.lineSequence().map { it.trim() }.toList()
        val out = ArrayList<HlsVariant>()
        for (i in lines.indices) {
            val line = lines[i]
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue
            val attrs = parseAttrs(line.substringAfter(':', ""))
            val bw = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L
            val res = attrs["RESOLUTION"] ?: ""
            val uri = lines.getOrNull(i + 1)?.takeIf { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val abs = HlsRequestPolicy.resolve(playlistUrl, uri) ?: continue
            out.add(HlsVariant(bw, res, abs.toString()))
        }
        return out
    }

    /** 解析媒体播放列表（纯函数）：分片、序号、AES-128 key（含 IV）与 BYTERANGE */
    internal fun parseSegments(playlistUrl: HttpUrl, text: String): List<HlsSegment> {
        val out = ArrayList<HlsSegment>()
        var seq = 0L
        var pendingKey: HlsKey? = null
        var pendingRange: LongRange? = null
        var nextOffset = 0L
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE")) {
                seq = line.substringAfter(':').trim().toLongOrNull() ?: seq
                continue
            }
            if (line.startsWith("#EXT-X-KEY")) {
                val attrs = parseAttrs(line.substringAfter(':', ""))
                val method = (attrs["METHOD"] ?: "NONE").uppercase()
                if (method == "NONE") {
                    pendingKey = null
                    continue
                }
                if (method != "AES-128") {
                    // SAMPLE-AES 这类需要设备/DRM 能力，直接不支持
                    throw IllegalStateException("unsupported hls key method: " + method)
                }
                val uri = attrs["URI"] ?: throw IllegalStateException("hls key without uri")
                val abs = HlsRequestPolicy.resolve(playlistUrl, uri)?.toString()
                    ?: throw IllegalStateException("hls key uri invalid")
                val iv = attrs["IV"]?.let { parseIv(it) }
                pendingKey = HlsKey("AES-128", abs, iv)
                continue
            }
            if (line.startsWith("#EXT-X-BYTERANGE")) {
                val parts = line.substringAfter(':').trim().split('@')
                val len = parts[0].toLongOrNull() ?: return emptyList()
                val off = if (parts.size > 1) parts[1].toLongOrNull() ?: return emptyList() else nextOffset
                pendingRange = off until (off + len)
                continue
            }
            if (line.startsWith("#")) continue
            if (out.size >= MAX_SEGMENTS) throw IllegalStateException("hls too many segments")
            val abs = HlsRequestPolicy.resolve(playlistUrl, line)?.toString()
                ?: throw IllegalArgumentException(AppStrings.get(R.string.ed_hls_segment_url_invalid))
            out.add(HlsSegment(abs, seq, pendingKey, pendingRange))
            if (pendingRange != null) nextOffset = pendingRange.last + 1
            pendingRange = null
            seq += 1
        }
        return out
    }

    private fun parseAttrs(s: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (x in ATTR_RE.findAll(s)) {
            val v = x.groupValues[2].trim().removeSurrounding("\"")
            m[x.groupValues[1].uppercase()] = v
        }
        return m
    }

    /** IV=0x... → 16 字节；不足 32 位十六进制时左补 0 */
    private fun parseIv(v: String): ByteArray? {
        val hex = v.trim().removePrefix("0x").removePrefix("0X")
        if (hex.isEmpty() || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        val padded = hex.padStart(32, '0').takeLast(32)
        return ByteArray(16) { i -> padded.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** 默认 IV：媒体序号（128 位大端） */
    internal fun ivForSequence(seq: Long): ByteArray {
        val iv = ByteArray(16)
        var s = seq
        for (i in 15 downTo 8) {
            iv[i] = (s and 0xff).toByte()
            s = s ushr 8
        }
        return iv
    }

    /** AES-128-CBC 解密（PKCS7/PKCS5 填充），分片段标准做法 */
    internal fun decryptAes128(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(key.size == 16) { "bad aes key size" }
        require(iv.size == 16) { "bad aes iv size" }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private suspend fun fetchText(
        startUrl: HttpUrl,
        credentialOrigin: HttpUrl,
        headers: Map<String, String>
    ): FetchedText? {
        var current = startUrl
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val result = executeCancellable(requestFor(current, credentialOrigin, headers, null)) { response ->
                redirectTarget(response, current)?.let { return@executeCancellable it to null }
                if (!response.isSuccessful) return@executeCancellable null
                val body = response.body ?: return@executeCancellable null
                null to readBoundedText(body.byteStream(), body.contentLength())
            } ?: return null
            val redirect = result.first
            if (redirect == null) return FetchedText(current, result.second ?: return null)
            if (redirectCount >= MAX_REDIRECTS) return null
            current = redirect
        }
        return null
    }

    private suspend fun fetchBytes(
        startUrl: HttpUrl,
        credentialOrigin: HttpUrl,
        headers: Map<String, String>,
        range: LongRange?,
        maxBytes: Long
    ): ByteArray? {
        var current = startUrl
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val result = executeCancellable(requestFor(current, credentialOrigin, headers, range)) { response ->
                redirectTarget(response, current)?.let { return@executeCancellable it to null }
                if (!response.isSuccessful) return@executeCancellable null
                val body = response.body ?: return@executeCancellable null
                if (body.contentLength() > maxBytes) throw IllegalStateException(AppStrings.get(R.string.ed_hls_segment_too_large))
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        if (output.size().toLong() + count > maxBytes) {
                            throw IllegalStateException(AppStrings.get(R.string.ed_hls_segment_too_large))
                        }
                        output.write(buffer, 0, count)
                    }
                }
                null to output.toByteArray()
            } ?: return null
            val redirect = result.first
            if (redirect == null) return result.second
            if (redirectCount >= MAX_REDIRECTS) return null
            current = redirect
        }
        return null
    }

    private fun requestFor(
        target: HttpUrl,
        credentialOrigin: HttpUrl,
        headers: Map<String, String>,
        range: LongRange?
    ): Request = Request.Builder()
        .url(target)
        .apply {
            HlsRequestPolicy.headersFor(target, credentialOrigin, headers)
                .forEach { (name, value) -> header(name, value) }
            if (range != null) header("Range", "bytes=" + range.first + "-" + range.last)
        }
        .get()
        .build()

    private fun redirectTarget(response: Response, current: HttpUrl): HttpUrl? {
        if (response.code !in 300..399) return null
        val location = response.header("Location") ?: return null
        return HlsRequestPolicy.resolve(current, location)
            ?: throw IllegalArgumentException(AppStrings.get(R.string.ed_hls_redirect_insecure))
    }

    private suspend fun <T> executeCancellable(request: Request, block: suspend (Response) -> T): T {
        val call = client.newCall(request)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
        val response = call.execute()
        return try {
            block(response)
        } finally {
            response.close()
            cancelHandle?.dispose()
        }
    }

    private fun readBoundedText(input: java.io.InputStream, declaredLength: Long): String {
        if (declaredLength > MAX_PLAYLIST_BYTES) throw IllegalStateException(AppStrings.get(R.string.ed_hls_playlist_too_large))
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        input.use {
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                if (output.size().toLong() + count > MAX_PLAYLIST_BYTES) {
                    throw IllegalStateException(AppStrings.get(R.string.ed_hls_playlist_too_large))
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun checkedTotal(current: Long, added: Long): Long {
        val total = Math.addExact(current, added)
        if (total > MAX_TOTAL_BYTES) throw IllegalStateException(AppStrings.get(R.string.ed_hls_total_too_large))
        return total
    }

    private fun parseMapUri(text: String): String? {
        val line = text.lineSequence().firstOrNull { it.startsWith("#EXT-X-MAP") } ?: return null
        return Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
    }

    private fun parseMapRange(text: String): LongRange? {
        val line = text.lineSequence().firstOrNull { it.startsWith("#EXT-X-MAP") } ?: return null
        val m = Regex("BYTERANGE=\"([0-9]+)@([0-9]+)\"").find(line) ?: return null
        val len = m.groupValues[1].toLongOrNull() ?: return null
        val off = m.groupValues[2].toLongOrNull() ?: return null
        return off until (off + len)
    }
}
