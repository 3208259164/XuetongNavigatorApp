/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 导航数据存取：包内快照兜底 + 远程静默更新。
 *
 * 优先级：当前版本号的缓存 > 包内快照。
 * 缓存目录按 versionCode 分区，升级后自动回到包内数据，再重新拉取，
 * 避免旧缓存压过新包（曾表现为升级后链接改了却不生效）。
 *
 * 可更新的文件覆盖链接、分类、书库、正文片段、长介绍、巡检、隐私专题与指南：
 * 这些改完 push 到站点，App 下次进入导航就会拿到，不必重新发版。
 */
object NavStore {

    // 依次尝试：GitHub Pages 国内常连不上，用 jsDelivr 兜底。
    private val REMOTE_BASES = listOf(
        "https://3208259164.github.io/XuetongNavigator/data/",
        "https://cdn.jsdelivr.net/gh/3208259164/XuetongNavigator@main/data/"
    )

    /** 可以后台更新的数据文件，均来自站点 data/ 目录 */
    private val SYNC_FILES = listOf(
        "links.json", "cats.json", "books.json", "bodies.json", "longdesc.json",
        "health-lite.json", "security.json", "guides.json", "security-cats.json"
    )

    /** 每次进入都比对的文件：链接是主数据，改动最频繁 */
    private const val ALWAYS_FILE = "links.json"

    /** 其余文件的检查间隔，避免每次打开都耗流量 */
    private const val OTHER_INTERVAL_MS = 6 * 60 * 60 * 1000L

    private const val MIN_BYTES = 256
    private const val MAX_BYTES = 8 * 1024 * 1024

    private fun versionCode(ctx: Context): Long = runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toLong()
    }.getOrDefault(0L)

    private fun dataDir(ctx: Context): File =
        File(File(ctx.filesDir, "nav_data"), "v" + versionCode(ctx)).apply { mkdirs() }

    private fun cacheFile(ctx: Context, name: String): File = File(dataDir(ctx), name)

    /** 包内数据（完整快照，离线可用） */
    private fun bundledText(ctx: Context, name: String): String = runCatching {
        ctx.assets.open("data/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrDefault("")

    /** 读取数据文件：当前版本的缓存优先，没有就用包内快照 */
    fun assetText(ctx: Context, name: String): String {
        val f = cacheFile(ctx, name)
        if (f.isFile && f.length() > MIN_BYTES) {
            runCatching { return f.readText() }
        }
        return bundledText(ctx, name)
    }

    /** 链接数据的当前文本 */
    fun readText(ctx: Context): String = assetText(ctx, "links.json")

    /** 当前数据的时间标记 */
    fun localUpdated(ctx: Context): String = runCatching {
        JSONObject(readText(ctx)).optString("updated", "")
    }.getOrDefault("")

    /** 当前数据条数 */
    fun localCount(ctx: Context): Int = runCatching {
        JSONObject(readText(ctx)).optInt("count", 0)
    }.getOrDefault(0)

    /**
     * 拉取远程数据。返回 true 表示有文件更新，调用方应重新读取列表。
     * 网络不通、超时、404、内容不是 JSON 都静默跳过，不影响使用。
     *
     * links.json 每次进入都比对；其余文件六小时内只比对一次，
     * 否则每次打开导航都要多下载约 700KB。
     */
    suspend fun refresh(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val sp = ctx.getSharedPreferences("nav_store", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val fullDue = now - sp.getLong("last_full_sync", 0L) > OTHER_INTERVAL_MS
        var changed = false
        var anyOk = false
        for (name in SYNC_FILES) {
            if (name != ALWAYS_FILE && !fullDue) continue
            val r = fetchFile(ctx, name)
            if (r >= 0) anyOk = true
            if (r > 0) changed = true
        }
        // 一个都没成功（离线或全部超时）就不记时间，下次进来继续试，
        // 否则弱网下拉取失败会让人六小时内看不到更新
        if (fullDue && anyOk) sp.edit().putLong("last_full_sync", now).apply()
        changed
    }

    /** 返回 -1 失败、0 成功但内容未变、1 内容已更新 */
    private fun fetchFile(ctx: Context, name: String): Int {
        for (base in REMOTE_BASES) {
            val r = runCatching { fetchOne(ctx, base + name, name) }.getOrDefault(-1)
            if (r >= 0) return r
        }
        return -1
    }

    /** 拉一个文件：-1 失败，0 未变，1 已更新并落盘 */
    private fun fetchOne(ctx: Context, remote: String, name: String): Int {
        val conn = (URL(remote).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 20000
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "XuetongNavigator")
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return -1
            val f = cacheFile(ctx, name)
            // 先看大小：一致就不下载。GitHub Pages 与 jsDelivr 都给 Content-Length。
            val size = conn.contentLengthLong
            if (size in MIN_BYTES.toLong()..MAX_BYTES.toLong() && f.isFile && f.length() == size) return 0
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size < MIN_BYTES || bytes.size > MAX_BYTES) return -1
            // 长度对不上说明只读到半截（慢网断开），不能落盘
            if (size > 0 && bytes.size.toLong() != size) return -1
            val text = String(bytes, Charsets.UTF_8)
            // 必须能解析成 JSON，避免坏文件写进缓存导致书库或列表空白
            val parsed = runCatching { JSONTokener(text).nextValue() }.getOrNull() ?: return -1
            if (parsed !is JSONObject && parsed !is org.json.JSONArray) return -1
            if (f.isFile && f.length() == bytes.size.toLong()) {
                val old = runCatching { f.readBytes() }.getOrNull()
                if (old != null && old.contentEquals(bytes)) return 0
            }
            // 先写临时文件再改名，避免写一半断网留下坏 JSON
            val tmp = File(dataDir(ctx), "$name.tmp")
            tmp.writeBytes(bytes)
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeBytes(bytes)
                tmp.delete()
            }
            return 1
        } finally {
            conn.disconnect()
        }
    }

    /**
     * App 版本号变化时清掉旧缓存，回到包内数据。
     * 只比对 updated 不够：同一天多次改数据时分不出来，
     * 表现为升级后仍然读旧数据（链接改了却不生效）。
     */
    fun ensureFreshBundle(ctx: Context) {
        runCatching {
            val sp = ctx.getSharedPreferences("nav_store", Context.MODE_PRIVATE)
            val cur = versionCode(ctx)
            val last = sp.getLong("version_code", 0L)
            if (cur != last) {
                resetCache(ctx)
                sp.edit().putLong("version_code", cur).putLong("last_full_sync", 0L).apply()
            }
        }
    }

    /** 清掉缓存，回到包内数据 */
    fun resetCache(ctx: Context) {
        runCatching { File(ctx.filesDir, "nav_data").deleteRecursively() }
        runCatching { File(ctx.filesDir, "nav_links.json").delete() }
    }
}
