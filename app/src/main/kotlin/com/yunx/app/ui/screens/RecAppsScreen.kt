/*
 * 学通导航 - 推荐软件页
 *
 * 精选几款开源/独立应用（Olib 电子书、Neo Store、F-Droid、Conversations、小企鹅输入法）。
 * 版本信息实时解析：GitHub 系取最新 Release 里的 APK 资产（小企鹅输入法按 ABI 选 arm64-v8a），
 * F-Droid 系用官方 /api/v1/packages 查最新 versionCode 再拼仓库地址。
 * 点「下载安装」复用 App 的下载器（镜像优先、失败回退直连），完成后自动拉起系统安装器。
 */

package com.yunx.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yunx.app.data.network.GitHubApi
import com.yunx.app.data.network.GitHubTokenStore
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** 推荐项：repo 系走 GitHub Releases；fdroidPkg 系走 F-Droid 仓库 */
private data class RecApp(
    val id: String,
    val name: String,
    val desc: String,
    val owner: String = "",
    val repo: String = "",
    val fdroidPkg: String = "",
    /** 已装检测用的包名（0.1.73） */
    val pkg: String = "",
    val pick: (String) -> Boolean = { it.endsWith(".apk", true) && !it.contains("source", true) }
)

private data class Resolved(val url: String, val fileName: String, val version: String, val size: Long)

private val recApps: List<RecApp> = listOf(
    RecApp(
        id = "olib",
        name = "Olib 电子书",
        desc = "第三方电子书客户端，界面简洁、支持文字与翻页（约 110MB，装后自行使用）。",
        owner = "shiyi-0x7f",
        repo = "olib-mobile",
        pkg = "com.open_library.app"
    ),
    RecApp(
        id = "neo",
        name = "Neo Store",
        desc = "F-Droid 开源仓库的现代客户端，界面漂亮、可看应用更新。",
        owner = "NeoApplications",
        repo = "Neo-Store",
        pkg = "com.machiav3lli.fdroid",
        pick = { n -> n.endsWith(".apk", true) && !n.contains("source", true) && !n.contains("debug", true) }
    ),
    RecApp(
        id = "fdroid",
        name = "F-Droid",
        desc = "开源安卓应用仓库的官方客户端，只收开源应用、可校验签名。",
        fdroidPkg = "org.fdroid.fdroid",
        pkg = "org.fdroid.fdroid"
    ),
    RecApp(
        id = "conversations",
        name = "Conversations",
        desc = "开源 XMPP 即时通讯客户端，支持端到端加密，可自建服务器。",
        fdroidPkg = "eu.siacs.conversations",
        pkg = "eu.siacs.conversations"
    ),
    RecApp(
        id = "fcitx5",
        name = "小企鹅输入法（Fcitx5）",
        desc = "开源安卓输入法，支持拼音、五笔、双拼等方案；默认选 arm64-v8a 版本（约 45MB）。",
        owner = "fcitx5-android",
        repo = "fcitx5-android",
        pkg = "org.fcitx.fcitx5.android",
        pick = { n -> n.endsWith(".apk", true) && n.contains("android-") && n.contains("arm64-v8a") && !n.contains("plugin") }
    )
)

private const val REC_UA =
    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

private val recClient: OkHttpClient by lazy {
    HttpClients.apiClient().newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
}

private fun recHttpGet(url: String): String? = runCatching {
    val req = Request.Builder().url(url).header("User-Agent", REC_UA).header("Accept", "application/json").build()
    recClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        resp.body?.string()
    }
}.getOrNull()?.takeIf { it.isNotBlank() }

private suspend fun resolveApp(api: GitHubApi, app: RecApp): Resolved? = withContext(Dispatchers.IO) {
    runCatching {
        if (app.fdroidPkg.isNotBlank()) {
            val raw = recHttpGet("https://f-droid.org/api/v1/packages/${app.fdroidPkg}")
                ?: return@runCatching null
            val vc = JSONObject(raw).optString("suggestedVersionCode").trim().toIntOrNull()
                ?: return@runCatching null
            val file = "${app.fdroidPkg}_$vc.apk"
            Resolved("https://f-droid.org/repo/$file", file, "v$vc", -1L)
        } else {
            val rels = api.getReleases(app.owner, app.repo) ?: return@runCatching null
            val rel = rels.firstOrNull { r -> !r.draft && !r.prerelease && r.assets.any { app.pick(it.name) } }
                ?: rels.firstOrNull { r -> !r.draft && r.assets.any { it.name.endsWith(".apk", true) && !it.name.contains("plugin", true) } }
                ?: return@runCatching null
            val asset = rel.assets.firstOrNull { app.pick(it.name) && it.name.endsWith(".apk", true) && !it.name.contains("plugin", true) }
                ?: rel.assets.firstOrNull { it.name.endsWith(".apk", true) && !it.name.contains("plugin", true) }
                ?: return@runCatching null
            Resolved(asset.downloadUrl, asset.name, rel.tagName, asset.size)
        }
    }.getOrNull()
}

/** 0.1.73：读已装版本号（未装 / 读不到返回 null） */
private fun installedVersion(ctx: android.content.Context, pkg: String): String? = runCatching {
    if (pkg.isBlank()) return@runCatching null
    @Suppress("DEPRECATION")
    ctx.packageManager.getPackageInfo(pkg, 0).versionName?.takeIf { it.isNotBlank() }
}.getOrNull()

private fun normVer(v: String): String = v.trim().trimStart('v', 'V')

/** 两个版本号是否视为同一版（相等或互相包含即算；tag 里常带 v 前缀/后缀） */
private fun sameVer(a: String, b: String): Boolean {
    val x = normVer(a); val y = normVer(b)
    if (x.isEmpty() || y.isEmpty()) return false
    return x == y || x.contains(y) || y.contains(x)
}

private fun fmtBytes(size: Long): String = when {
    size <= 0L -> ""
    size >= 1024L * 1024L -> String.format("%.1fMB", size / 1024.0 / 1024.0)
    size >= 1024L -> String.format("%.0fKB", size / 1024.0)
    else -> "${size}B"
}

@Composable
fun RecAppsScreen(onBack: () -> Unit, onInstallApk: (url: String, fileName: String) -> Unit) {
    val ctx = LocalContext.current
    val api = remember { GitHubApi(tokenProvider = { GitHubTokenStore.getToken(ctx) }) }
    var states by remember { mutableStateOf<Map<String, Resolved?>>(emptyMap()) }
    var installed by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var tick by remember { mutableStateOf(0) }

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(tick) {
        installed = recApps.associate { it.id to installedVersion(ctx, it.pkg) }
        states = emptyMap()
        coroutineScope {
            recApps.forEach { app ->
                launch {
                    val r = resolveApp(api, app)
                    states = states + (app.id to r)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "推荐软件",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { tick++ }) { Text("重试") }
        }
        Text(
            "精选的开源/独立应用，版本与大小实时从 GitHub Releases 或 F-Droid 获取；点「下载安装」走内置下载器，完成后自动拉起安装器。应用由各自作者维护，装后自行使用。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(recApps, key = { it.id }) { app ->
                val has = states.containsKey(app.id)
                val resolved = states[app.id]
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(app.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            app.desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                        val status: Pair<String, Boolean> = when {
                            !has -> "正在读取最新版本…" to false
                            resolved == null -> "读取最新版本失败：GitHub 限额、F-Droid 不可达或接口变动，可点右上角重试" to true
                            else -> (listOf(resolved.version, fmtBytes(resolved.size), if (app.fdroidPkg.isNotBlank()) "F-Droid" else "GitHub")
                                .filter { it.isNotBlank() }).joinToString(" · ") to false
                        }
                        Text(
                            status.first,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status.second) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        // 0.1.73：已装检测 —— 已装显示本机版本，并与线上最新版比对给「可更新 / 已是最新」
                        val inst = installed[app.id]
                        if (inst != null) {
                            val upToDate = resolved != null && sameVer(inst, resolved.version)
                            Text(
                                when {
                                    resolved == null -> "已安装 v$inst"
                                    upToDate -> "已安装 v$inst · 已是最新"
                                    else -> "已安装 v$inst · 可更新到 ${resolved.version}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (resolved != null && !upToDate) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    val btnText = when {
                        resolved == null -> "…"
                        inst == null -> "下载安装"
                        sameVer(inst, resolved.version) -> "重新下载"
                        else -> "更新"
                    }
                    TextButton(
                        enabled = resolved != null,
                        onClick = {
                            val r = resolved ?: return@TextButton
                            onInstallApk(r.url, r.fileName)
                            Toast.makeText(ctx, "已加入下载：${app.name}，完成后自动打开安装器", Toast.LENGTH_SHORT).show()
                        }
                    ) { Text(btnText) }
                }
                HorizontalDivider()
            }
        }
    }
}
