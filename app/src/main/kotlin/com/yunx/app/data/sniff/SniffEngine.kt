/*
 * 学通导航 - 网页资源嗅探引擎（0.1.96）
 *
 * 参考开源实现：KiruFetch（Android，shouldInterceptRequest + JS 注入 + 类型分类）、
 * cat-catch 猫抓（fetch/XHR hook + DOM 持续扫描）。这里只做「收集与分类」，
 * 不依赖 Activity/UI，方便单元测试。
 *
 * 来源：net  = WebView 请求拦截（带请求头）
 *       hook = 页面内 fetch/XHR hook（能拿到真实媒体地址与 Content-Type）
 *       dom  = DOM 扫描（图片/视频/链接/懒加载属性，含 iframe 与 shadowRoot）
 *
 * 页面内 hook 写在 HOOK_JS 里，用 WebViewCompat.addDocumentStartJavaScript 在
 * 文档开始执行（旧内核退回 onPageFinished 时再注入）。桥接对象 __navSniff。
 */
package com.yunx.app.data.sniff

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URI

/** 一条被发现的资源。size < 0 表示尚未探测（打开列表时用 HEAD/Range 补）。 */
data class SniffItem(
    val url: String,
    var kind: String,
    var cat: String,
    var source: String = "",
    var mime: String = "",
    var size: Long = -1L,
    val headers: MutableMap<String, String> = HashMap()
)

object SniffRules {

    /** 扩展名 → 分类（video / audio / image / doc / archive / other） */
    val EXT_CAT: Map<String, String> = buildMap {
        listOf("mp4", "webm", "flv", "mkv", "mov", "avi", "rmvb", "3gp", "wmv", "ts", "mpd", "m3u8").forEach { put(it, "video") }
        listOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "wma", "opus").forEach { put(it, "audio") }
        listOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif", "ico").forEach { put(it, "image") }
        listOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "mobi", "csv", "md", "rtf", "chm",
            "srt", "vtt", "ass", "ssa", "lrc"
        ).forEach { put(it, "doc") }
        listOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "iso", "exe", "msi", "dmg").forEach { put(it, "archive") }
        listOf("bin", "dat", "torrent").forEach { put(it, "other") }
    }

    /** 只有这些 Sec-Fetch-Dest 才可能是可下载资源 */
    private val DEST_CAT: Map<String, String> = mapOf(
        "image" to "image", "video" to "video", "audio" to "audio"
    )

    /** 页面子资源里明确不是下载项的 dest */
    private val DEST_SKIP: Set<String> = setOf("script", "stylesheet", "font", "worker", "sharedworker", "manifest", "serviceworker")

    fun kindFromExt(ext: String): String {
        val e = ext.lowercase()
        return when (e) {
            "m3u8", "m3u" -> "HLS"
            "jpeg" -> "JPG"
            else -> e.uppercase()
        }
    }

    fun extOf(url: String): String {
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.length - 1) return ""
        val ext = name.substring(dot + 1)
        return if (ext.length in 1..5) ext else ""
    }

    private fun catFromMime(mime: String, ext: String): Pair<String, String>? {
        val m = mime.substringBefore(';').trim().lowercase()
        if (m.isEmpty()) return null
        if (m == "application/vnd.apple.mpegurl" || m == "application/x-mpegurl" || m == "audio/mpegurl" || m == "audio/x-mpegurl") {
            return "HLS" to "video"
        }
        if (m == "video/mp2t") return "TS" to "video"
        if (m == "image/svg+xml") return "SVG" to "image"
        if (m == "image/x-icon" || m == "image/vnd.microsoft.icon") return "ICO" to "image"
        if (m == "application/pdf") return "PDF" to "doc"
        if (m == "application/epub+zip") return "EPUB" to "doc"
        if (m == "application/zip") return "ZIP" to "archive"
        if (m == "application/x-rar-compressed" || m == "application/vnd.rar") return "RAR" to "archive"
        if (m == "application/x-7z-compressed") return "7Z" to "archive"
        if (m == "application/vnd.android.package-archive") return "APK" to "archive"
        if (m.startsWith("text/html") || m.startsWith("text/css") || m.contains("javascript")) return null
        val slash = m.indexOf('/')
        if (slash <= 0) return null
        val major = m.substring(0, slash)
        val minor = m.substring(slash + 1).substringAfter('+')
        val cat = when (major) {
            "image" -> "image"
            "video" -> "video"
            "audio" -> "audio"
            else -> return null
        }
        val k = when (minor) {
            "mpegurl", "x-mpegurl" -> "HLS"
            "jpeg" -> "JPG"
            "quicktime" -> "MOV"
            "x-matroska" -> "MKV"
            "x-msvideo" -> "AVI"
            "mpeg" -> "MP3"
            "x-flac", "flac" -> "FLAC"
            "x-wav", "wav" -> "WAV"
            "ogg" -> if (major == "video") "OGV" else "OGG"
            else -> minor.uppercase()
        }
        return k to cat
    }

    /**
     * 判定一条 URL 是否是可下载资源：先看扩展名，再看 MIME，再看 Sec-Fetch-Dest / Accept 提示。
     * 返回 null 表示不是（脚本、样式、字体、页面本身、未知类型）。
     */
    fun classify(url: String, mime: String = "", dest: String = "", accept: String = ""): Pair<String, String>? {
        val d = dest.lowercase()
        if (d in DEST_SKIP) return null
        val ext = extOf(url)
        val extCat = EXT_CAT[ext]
        val byMime = catFromMime(mime, ext)
        // 扩展名优先（同分类时用扩展名给出的 kind，更准，如 m3u8 → HLS）
        if (extCat != null) {
            if (ext == "json" || ext == "html" || ext == "htm") return null
            return kindFromExt(ext) to extCat
        }
        if (byMime != null) return byMime
        when (d) {
            "image" -> return "IMG" to "image"
            "video" -> return "VIDEO" to "video"
            "audio" -> return "AUDIO" to "audio"
        }
        val a = accept.lowercase()
        if (a.startsWith("image/") && d != "document") return "IMG" to "image"
        if (a.startsWith("video/")) return "VIDEO" to "video"
        return null
    }

    /** URL 规整：去空白、去 # 片段、相对地址按 base 解析；只保留 http/https */
    fun normUrl(raw: String?, base: String? = null): String? {
        var s = raw?.trim() ?: return null
        if (s.isEmpty()) return null
        val lower = s.lowercase()
        if (lower.startsWith("blob:") || lower.startsWith("data:") || lower.startsWith("javascript:") ||
            lower.startsWith("about:") || lower.startsWith("mailto:") || lower.startsWith("tel:")
        ) return null
        if (s.startsWith("//")) s = "https:$s"
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) {
            val b = base ?: return null
            s = runCatching { URI(b).resolve(s.replace(" ", "%20")).toString() }.getOrNull() ?: return null
        }
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) return null
        val hash = s.indexOf('#')
        if (hash > 0) s = s.substring(0, hash)
        return s.take(2000)
    }

    fun hostOf(url: String): String {
        val noScheme = url.substringAfter("://").substringBefore('/')
        return noScheme.substringBefore('@').substringBefore(':')
    }

    fun nameFromUrl(url: String): String {
        val base = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
        if (base.isBlank()) return hostOf(url)
        return runCatching { java.net.URLDecoder.decode(base, "UTF-8") }.getOrDefault(base)
    }

    /** 214 → 214.00B，3.10KB 这种 KB 视频工厂风格的大小文本 */
    fun formatSize(bytes: Long): String {
        if (bytes < 0) return ""
        if (bytes < 1024) return String.format("%.2fB", bytes.toDouble())
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.2fKB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.2fMB", mb)
        return String.format("%.2fGB", mb / 1024.0)
    }

    /** 按分类分组时的固定顺序 */
    fun catOrder(cat: String): Int = when (cat) {
        "video" -> 0
        "audio" -> 1
        "image" -> 2
        "doc" -> 3
        "archive" -> 4
        else -> 5
    }

    fun catLabel(cat: String): String = when (cat) {
        "video" -> "视频"
        "audio" -> "音频"
        "image" -> "图片"
        "doc" -> "文档"
        "archive" -> "压缩包"
        else -> "其他"
    }
}

/** 资源收集器：按 URL 去重，容量上限可配，线程安全 */
class SniffEngine(private val max: Int = 1500) {

    private val map = LinkedHashMap<String, SniffItem>()
    private val lock = Any()

    /**
     * 记录一条资源。返回 true 表示列表有实质变化（新增或补齐了大小/MIME）。
     */
    fun record(
        rawUrl: String?,
        base: String? = null,
        mime: String = "",
        size: Long = -1L,
        source: String = "",
        headers: Map<String, String>? = null,
        dest: String = "",
        accept: String = ""
    ): Boolean {
        val u = SniffRules.normUrl(rawUrl, base) ?: return false
        val cls = SniffRules.classify(u, mime, dest, accept)
        val cleanMime = mime.trim().take(80)
        synchronized(lock) {
            val old = map[u]
            if (old != null) {
                var changed = false
                if (old.mime.isBlank() && cleanMime.isNotBlank()) { old.mime = cleanMime; changed = true }
                if (old.size < 0 && size >= 0) { old.size = size; changed = true }
                if (old.source.isBlank() && source.isNotBlank()) { old.source = source; changed = true }
                if (cls != null && (old.kind == "IMG" || old.kind == "VIDEO" || old.kind == "AUDIO")) {
                    old.kind = cls.first
                    old.cat = cls.second
                    changed = true
                }
                if (headers != null) {
                    for ((k, v) in headers) {
                        if (k.isBlank() || v.isBlank()) continue
                        if (!old.headers.containsKey(k)) { old.headers[k] = v; changed = true }
                    }
                }
                return changed
            }
            if (cls == null) return false
            if (map.size >= max) return false
            val it = SniffItem(u, cls.first, cls.second, source, cleanMime, size)
            if (headers != null) {
                for ((k, v) in headers) if (k.isNotBlank() && v.isNotBlank()) it.headers[k] = v
            }
            map[u] = it
            return true
        }
    }

    /** HEAD/Range 探测回来后补大小与 MIME */
    fun updateMeta(url: String, mime: String, size: Long): Boolean {
        synchronized(lock) {
            val it = map[url] ?: return false
            var changed = false
            if (mime.isNotBlank() && it.mime != mime) { it.mime = mime; changed = true }
            if (size >= 0 && it.size != size) { it.size = size; changed = true }
            val cls = SniffRules.classify(url, mime)
            if (cls != null && it.kind != cls.first) { it.kind = cls.first; it.cat = cls.second; changed = true }
            return changed
        }
    }

    fun list(): List<SniffItem> = synchronized(lock) { map.values.toList() }

    fun snapshot(): List<SniffItem> = list()

    fun get(url: String): SniffItem? = synchronized(lock) { map[url] }

    fun count(): Int = synchronized(lock) { map.size }

    fun clear() = synchronized(lock) { map.clear() }
}

/**
 * 页面 JS ↔ 原生 的嗅探桥。JS 里叫 window.__navSniff.add(url, mime, size)。
 * 用 @JavascriptInterface 暴露，调用发生在 JS 线程。
 */
class SniffBridge(
    private val engine: SniffEngine,
    private val onChange: () -> Unit
) {
    /** 当前页面的 URL，用来把相对地址解析成绝对地址 */
    @Volatile
    var base: String = ""

    /** 是否支持文档开始注入（不支持时由 Activity 在 onPageFinished 补注入） */
    @Volatile
    var docStart: Boolean = false

    @JavascriptInterface
    fun add(url: String?, mime: String?, size: String?) {
        val n = size?.trim()?.toLongOrNull() ?: -1L
        val changed = engine.record(
            url, base = base.ifBlank { null }, mime = mime ?: "", size = n, source = "hook"
        )
        if (changed) runCatching { onChange() }
    }
}

object SniffHook {

    const val BRIDGE = "__navSniff"

    /** 注入到页面文档开始处：hook fetch / XHR + DOM 扫描 + MutationObserver 持续扫描（ES5 写法，不用正则转义） */
    const val HOOK_JS = """(function(){
if(window.__navSniffHooked)return;
window.__navSniffHooked=true;
function rep(u,mime,size){
  try{ if(u && window.__navSniff && window.__navSniff.add) window.__navSniff.add(String(u), String(mime||''), String(size||'')); }catch(e){}
}
function hdr(r,k){ try{ return (r && r.headers && r.headers.get) ? (r.headers.get(k)||'') : ''; }catch(e){ return ''; } }
try{
  var of=window.fetch;
  if(of){
    window.fetch=function(input,init){
      var u='';
      try{ u = (typeof input==='string') ? input : ((input && input.url) || ''); }catch(e){}
      var p=of.apply(this,arguments);
      try{
        if(u && u.indexOf('blob:')!==0 && u.indexOf('data:')!==0) rep(u,'','');
        if(p && p.then) p.then(function(r){
          try{ if(r && r.url && r.url.indexOf('blob:')!==0) rep(r.url, hdr(r,'content-type'), hdr(r,'content-length')); }catch(e){}
        });
      }catch(e){}
      return p;
    };
  }
}catch(e){}
try{
  var xo=XMLHttpRequest.prototype.open, xs=XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open=function(m,u){ try{ this.__navU=u; }catch(e){} return xo.apply(this,arguments); };
  XMLHttpRequest.prototype.send=function(){
    try{
      var x=this;
      x.addEventListener('load',function(){
        try{
          var ct=x.getResponseHeader('content-type')||'', cl=x.getResponseHeader('content-length')||'';
          rep(x.responseURL||x.__navU||'', ct, cl);
        }catch(e){}
      });
    }catch(e){}
    return xs.apply(this,arguments);
  };
}catch(e){}
var EXTS=['mp4','webm','flv','mkv','mov','avi','rmvb','3gp','wmv','ts','mpd','m3u8','mp3','m4a','flac','ogg','wav','aac','wma','opus','jpg','jpeg','png','gif','webp','bmp','svg','avif','ico','pdf','doc','docx','xls','xlsx','ppt','pptx','txt','epub','mobi','csv','chm','srt','vtt','ass','ssa','lrc','zip','rar','7z','tar','gz','bz2','xz','apk','iso','exe','msi','dmg','bin','dat','torrent'];
function looksLikeFile(h){
  try{
    var s=String(h).toLowerCase().split('#')[0].split('?')[0];
    var p=s.lastIndexOf('.'); if(p<0) return false;
    var e=s.substring(p+1); return EXTS.indexOf(e)>=0;
  }catch(e){ return false; }
}
function eachEl(root, fn){
  if(!root || !root.querySelectorAll) return;
  var all=root.querySelectorAll('*');
  for(var i=0;i<all.length;i++){
    var el=all[i];
    try{ fn(el); }catch(e){}
    try{ if(el.shadowRoot) eachEl(el.shadowRoot, fn); }catch(e){}
  }
}
function collect(){
  var docs=[];
  try{ docs.push(document); }catch(e){}
  try{ for(var i=0;i<window.frames.length;i++){ try{ if(window.frames[i].document) docs.push(window.frames[i].document); }catch(e){} } }catch(e){}
  for(var d=0; d<docs.length; d++){
    eachEl(docs[d], function(el){
      try{
        var tag = el.tagName ? el.tagName.toUpperCase() : '';
        if(tag==='VIDEO'||tag==='AUDIO'||tag==='SOURCE'||tag==='TRACK'){
          var s = el.currentSrc || el.src || (el.getAttribute && (el.getAttribute('src')||el.getAttribute('data-src')));
          if(s) rep(s,'','');
          if(tag==='VIDEO' && el.poster) rep(el.poster,'','');
        } else if(tag==='IMG'){
          var a = el.currentSrc || el.src || (el.getAttribute && (el.getAttribute('data-src')||el.getAttribute('data-original')||el.getAttribute('data-lazy-src')||el.getAttribute('data-echo')||el.getAttribute('data-url')));
          if(a) rep(a,'','');
          var ss = el.getAttribute && el.getAttribute('srcset');
          if(ss){
            var segs=ss.split(',');
            for(var k=0;k<segs.length;k++){
              var seg=segs[k];
              var j=0;
              while(j<seg.length && seg.charAt(j)===' ') j++;
              var rest=seg.substring(j);
              var sp=rest.indexOf(' ');
              var tok=(sp>0)?rest.substring(0,sp):rest;
              if(tok) rep(tok,'','');
            }
          }
        } else if(tag==='A'){
          var h = el.getAttribute && el.getAttribute('href');
          if(h && (el.hasAttribute('download') || looksLikeFile(h))) rep(h,'','');
        } else if(tag==='LINK'){
          var rel = ((el.getAttribute && el.getAttribute('rel'))||'').toLowerCase();
          var lh = el.getAttribute && el.getAttribute('href');
          if(lh && (rel==='preload'||rel==='prefetch'||rel==='image_src')) rep(lh,'','');
        }
      }catch(e){}
    });
  }
}
window.__navSniffScan = function(){ try{ collect(); }catch(e){} };
try{
  if(window.MutationObserver && document.documentElement){
    var timer=0;
    var mo=new MutationObserver(function(){
      if(timer) return;
      timer=setTimeout(function(){
        timer=0;
        var now=Date.now();
        if(now - (window.__navSniffLast||0) < 1200) return;
        window.__navSniffLast=now;
        window.__navSniffScan();
      }, 900);
    });
    mo.observe(document.documentElement, {childList:true, subtree:true, attributes:true, attributeFilter:['src','data-src','srcset','href','poster']});
  }
}catch(e){}
try{ window.__navSniffScan(); }catch(e){}
})();"""

    /** 挂桥 + 文档开始注入。返回桥对象（docStart 表示文档开始注入是否生效） */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun attach(web: WebView, engine: SniffEngine, onChange: () -> Unit): SniffBridge {
        val bridge = SniffBridge(engine, onChange)
        runCatching { web.addJavascriptInterface(bridge, BRIDGE) }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, HOOK_JS, setOf("*"))
                bridge.docStart = true
            }
        }
        return bridge
    }
}
