/*
 * 学通导航 - JS 插件运行时（0.1.84）：GM_* 桥 + 注入脚本
 *
 * 注入方式：FullWebScreen 给 WebView 挂上本桥（名字 __navGM），再按插件 @match 把
 * [SHIM_JS + 插件代码] 在文档开始（WebViewCompat.addDocumentStartJavaScript）注入，
 * 加载完成时再补一次（__navGmLoaded 防重复）。
 *
 * 提供的 GM 接口（油猴子集）：
 *   GM_getValue / GM_setValue / GM_deleteValue / GM_listValues
 *   GM_xmlhttpRequest（走 OkHttp，自动带当前站点已登录的 Cookie，不受页面 CORS 限制）
 *   GM_download（走 OkHttp + 下载保存通道，带 Cookie / 调用方头）
 *   GM_addStyle / GM_log / GM_registerMenuCommand（空实现）
 * 桥里只暴露这几个受控方法，没有任意 Android 能力；请求/下载都在后台线程跑。
 */

package com.yunx.app.data.plugin

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.yunx.app.data.book.SiteAuthStore
import com.yunx.app.data.download.DownloadSaver
import com.yunx.app.data.network.HttpClients
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val PLUGIN_UA =
    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

/** 插件日志（内存环形缓冲，插件页可看最近 100 条） */
object PluginLogs {
    private val lines = ArrayList<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun add(msg: String) {
        synchronized(lines) {
            lines.add(fmt.format(Date()) + " " + msg.take(300))
            while (lines.size > 200) lines.removeAt(0)
        }
    }

    fun recent(): List<String> = synchronized(lines) { lines.takeLast(100).toList() }

    fun clear() = synchronized(lines) { lines.clear() }
}

/** 注入用的 JS：先挂 GM_* 垫片，再执行插件本体 */
object GmScript {

    val SHIM_JS: String = """
(function(){
  if (window.__navGmShim) return;
  var G = window.__navGM;
  if (!G) return;
  window.__navGmShim = 1;
  window.unsafeWindow = window;
  var pending = {};
  function settle(id, json){
    var h = pending[id];
    if (!h) return;
    delete pending[id];
    var r = {};
    try { r = JSON.parse(json || '{}'); } catch (e) { r = { ok:false, error:'返回内容无法解析' }; }
    try {
      if (r.ok) { if (h.onload) h.onload(r); } else { if (h.onerror) h.onerror(r); }
    } catch (e) { }
  }
  window.__navGM_RESOLVE__ = settle;
  window.__navGM_DLDONE__ = settle;
  window.GM_getValue = function(k, d){
    try { var v = G.getValue(String(k)); return (v === null || v === undefined || v === '') ? d : v; } catch (e) { return d; }
  };
  window.GM_setValue = function(k, v){ try { G.setValue(String(k), String(v)); } catch (e) { } };
  window.GM_deleteValue = function(k){ try { G.deleteValue(String(k)); } catch (e) { } };
  window.GM_listValues = function(){ try { return JSON.parse(G.listValues()); } catch (e) { return []; } };
  window.GM_log = function(){ try { G.log(Array.prototype.map.call(arguments, String).join(' ')); } catch (e) { } };
  window.GM_addStyle = function(css){
    var s = document.createElement('style');
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
    return s;
  };
  window.GM_registerMenuCommand = function(){ };
  window.GM_xmlhttpRequest = function(d){
    d = d || {};
    var id = 'h' + (window.__navGmSeq = (window.__navGmSeq || 0) + 1);
    pending[id] = d;
    var hs = '{}';
    try { hs = JSON.stringify(d.headers || {}); } catch (e) { }
    try {
      G.httpRequest(id, String(d.method || 'GET').toUpperCase(), String(d.url || ''), hs, d.data == null ? '' : String(d.data));
    } catch (e) { }
    return { abort: function(){ delete pending[id]; } };
  };
  window.GM_download = function(a, b){
    var o = (typeof a === 'string') ? { url: a, name: b || '' } : (a || {});
    var id = 'd' + (window.__navGmSeq = (window.__navGmSeq || 0) + 1);
    pending[id] = o;
    var hs = '{}';
    try { hs = JSON.stringify(o.headers || {}); } catch (e) { }
    try { G.download(id, String(o.url || ''), String(o.name || ''), hs); } catch (e) { }
  };
})();
"""

    /** 一个插件的完整注入脚本（垫片 + 防重复 + run-at 包装） */
    fun scriptFor(id: String, runAt: String, code: String): String {
        val q = JSONObject.quote(id)
        val body = if (runAt.equals("document-start", true)) {
            code
        } else {
            "(function(){ function __boot(){" + code + "} " +
                "if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', __boot); else __boot(); })();"
        }
        return SHIM_JS + "\n;(function(){ if (!window.__navGmLoaded) window.__navGmLoaded = {}; " +
            "if (window.__navGmLoaded[" + q + "]) return; window.__navGmLoaded[" + q + "] = 1; " +
            "try { " + body + " } catch (e) { try { window.__navGM && window.__navGM.log('插件出错: ' + e); } catch (_) { } } })();\n"
    }
}

@Suppress("JavascriptInterface")
class GmBridge(
    private val ctx: Context,
    private val webView: () -> WebView?
) {
    private val main = Handler(Looper.getMainLooper())
    private val kv by lazy { ctx.getSharedPreferences("nav_plugin_kv", Context.MODE_PRIVATE) }
    private val client: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    @JavascriptInterface
    fun getValue(key: String): String? = runCatching { kv.getString("kv_" + key, null) }.getOrNull()

    @JavascriptInterface
    fun setValue(key: String, value: String) {
        runCatching { kv.edit().putString("kv_" + key, value).apply() }
    }

    @JavascriptInterface
    fun deleteValue(key: String) {
        runCatching { kv.edit().remove("kv_" + key).apply() }
    }

    @JavascriptInterface
    fun listValues(): String = runCatching {
        val arr = JSONArray()
        kv.all.keys.filter { it.startsWith("kv_") }.sorted().forEach { arr.put(it.removePrefix("kv_")) }
        arr.toString()
    }.getOrDefault("[]")

    @JavascriptInterface
    fun log(msg: String) {
        PluginLogs.add(msg)
    }

    /** 异步请求：结果通过 window.__navGM_RESOLVE__(id, json) 回调 */
    @JavascriptInterface
    fun httpRequest(id: String, method: String, url: String, headersJson: String, body: String) {
        if (url.isBlank()) {
            callBack("__navGM_RESOLVE__", id, JSONObject().put("ok", false).put("error", "地址为空").toString())
            return
        }
        main.post {
            val ck = jarCookie(url)
            Thread {
                val res = runCatching { doHttp(method, url, headersJson, body, ck) }
                    .getOrElse { e -> JSONObject().put("ok", false).put("error", e.message ?: e.toString()).toString() }
                callBack("__navGM_RESOLVE__", id, res)
            }.start()
        }
    }

    /** 异步下载：结果通过 window.__navGM_DLDONE__(id, json) 回调 */
    @JavascriptInterface
    fun download(id: String, url: String, name: String, headersJson: String) {
        if (url.isBlank()) {
            callBack("__navGM_DLDONE__", id, JSONObject().put("ok", false).put("path", "").put("error", "地址为空").toString())
            return
        }
        main.post {
            val ck = jarCookie(url)
            Thread {
                val res = runCatching { doDownload(url, name, headersJson, ck) }
                    .getOrElse { e -> JSONObject().put("ok", false).put("path", "").put("error", e.message ?: e.toString()).toString() }
                callBack("__navGM_DLDONE__", id, res)
            }.start()
        }
    }

    /** 必须在主线程调用（CookieManager 的主线程约束）：合并站点已保存的 cookie 与 WebView 当前 cookie */
    private fun jarCookie(url: String): String = runCatching {
        val jar = CookieManager.getInstance().getCookie(url).orEmpty()
        val saved = SiteAuthStore.cookieForUrl(ctx, url)
        when {
            saved.isBlank() -> jar
            jar.isBlank() -> saved
            else -> SiteAuthStore.mergeCookies(listOf(saved, jar))
        }
    }.getOrDefault("")

    private fun doHttp(method: String, url: String, headersJson: String, body: String, cookie: String): String {
        val m = method.trim().uppercase().ifBlank { "GET" }
        val rb = Request.Builder().url(url).header("User-Agent", PLUGIN_UA)
        val hs = parseHeaders(headersJson)
        var hasCookie = false
        hs.forEach { (k, v) ->
            if (k.equals("Cookie", true)) hasCookie = true
            rb.header(k, v)
        }
        if (!hasCookie && cookie.isNotBlank()) rb.header("Cookie", cookie)
        if (m == "POST" || m == "PUT" || m == "PATCH") {
            val ct = hs.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
                ?: if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) {
                    "application/json; charset=utf-8"
                } else {
                    "application/x-www-form-urlencoded"
                }
            rb.method(m, body.toRequestBody(ct.toMediaType()))
        } else {
            rb.get()
        }
        client.newCall(rb.build()).execute().use { resp ->
            val text = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
            return JSONObject()
                .put("ok", resp.isSuccessful)
                .put("status", resp.code)
                .put("body", text)
                .put("finalUrl", resp.request.url.toString())
                .put("error", if (resp.isSuccessful) "" else "HTTP " + resp.code)
                .toString()
        }
    }

    private fun doDownload(url: String, name: String, headersJson: String, cookie: String): String {
        val fileName = fileNameOf(name, url)
        val rb = Request.Builder().url(url).header("User-Agent", PLUGIN_UA)
        val hs = parseHeaders(headersJson)
        var hasCookie = false
        hs.forEach { (k, v) ->
            if (k.equals("Cookie", true)) hasCookie = true
            rb.header(k, v)
        }
        if (!hasCookie && cookie.isNotBlank()) rb.header("Cookie", cookie)
        client.newCall(rb.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                PluginLogs.add("下载失败 " + fileName + ": HTTP " + resp.code)
                return JSONObject().put("ok", false).put("path", "").put("error", "HTTP " + resp.code).toString()
            }
            val dest = DownloadSaver.openDestination(ctx, fileName)
            if (dest == null) {
                PluginLogs.add("下载失败 " + fileName + ": 无法创建保存目标")
                return JSONObject().put("ok", false).put("path", "").put("error", "无法创建保存目标").toString()
            }
            val out = dest.open()
            if (out == null) {
                runCatching { dest.abort() }
                PluginLogs.add("下载失败 " + fileName + ": 无法打开保存目标")
                return JSONObject().put("ok", false).put("path", "").put("error", "无法打开保存目标").toString()
            }
            return try {
                val src = resp.body?.byteStream() ?: throw IllegalStateException("响应为空")
                src.use { i -> out.use { o -> i.copyTo(o) } }
                dest.commit()
                PluginLogs.add("下载完成 " + fileName)
                JSONObject().put("ok", true).put("path", dest.path).put("error", "").toString()
            } catch (e: Exception) {
                runCatching { dest.abort() }
                PluginLogs.add("下载失败 " + fileName + ": " + (e.message ?: e.toString()))
                JSONObject().put("ok", false).put("path", "").put("error", e.message ?: "写入失败").toString()
            }
        }
    }

    private fun fileNameOf(name: String, url: String): String {
        val raw = name.trim().substringAfterLast('/').substringAfterLast('\\')
        if (raw.isNotBlank()) return raw
        val seg = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        if (seg.isBlank()) return "plugin-" + System.currentTimeMillis()
        return runCatching { java.net.URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8") }.getOrDefault(seg)
    }

    private fun parseHeaders(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        runCatching {
            val o = JSONObject(json)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) out[k] = v
            }
        }
        return out
    }

    private fun callBack(fn: String, id: String, json: String) {
        val w = webView() ?: return
        val js = "window." + fn + " && window." + fn + "(" + JSONObject.quote(id) + "," + JSONObject.quote(json) + ");"
        w.post { runCatching { w.evaluateJavascript(js, null) } }
    }
}
