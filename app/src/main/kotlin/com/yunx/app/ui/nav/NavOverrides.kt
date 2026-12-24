/*
 * 学通导航 - 条目内容本机覆盖（详情页编辑）
 *
 * 站点数据随 links.json / longdesc.json 发布；这里放的是用户在本机改过的内容：
 *   { id: {name, desc, cat, sub, tags[], long[]} }
 * 改过的字段在列表、搜索、详情盖板里优先使用；可导出 JSON 交给站长回写站点数据。
 */

package com.yunx.app.ui.nav

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

object NavOverrides {

    private const val PREF = "nav_overrides"
    private const val KEY = "items"

    data class Ov(
        val name: String = "",
        val desc: String = "",
        val cat: String = "",
        val sub: String = "",
        val tags: List<String> = emptyList(),
        val long: List<String> = emptyList()
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun strArr(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>(a.length())
        for (i in 0 until a.length()) {
            val s = a.optString(i)
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    fun all(ctx: Context): LinkedHashMap<String, Ov> {
        val out = LinkedHashMap<String, Ov>()
        runCatching {
            val o = JSONObject(prefs(ctx).getString(KEY, "{}"))
            val it = o.keys()
            while (it.hasNext()) {
                val id = it.next()
                val v = o.optJSONObject(id) ?: continue
                out[id] = Ov(
                    name = v.optString("name"),
                    desc = v.optString("desc"),
                    cat = v.optString("cat"),
                    sub = v.optString("sub"),
                    tags = strArr(v.optJSONArray("tags")),
                    long = strArr(v.optJSONArray("long"))
                )
            }
        }
        return out
    }

    fun get(ctx: Context, id: String): Ov? = if (id.isBlank()) null else all(ctx)[id]

    private fun write(ctx: Context, map: Map<String, Ov>) {
        val o = JSONObject()
        for ((id, ov) in map) {
            val v = JSONObject()
            v.put("name", ov.name)
            v.put("desc", ov.desc)
            v.put("cat", ov.cat)
            v.put("sub", ov.sub)
            v.put("tags", JSONArray(ov.tags))
            v.put("long", JSONArray(ov.long))
            o.put(id, v)
        }
        prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    fun save(ctx: Context, id: String, ov: Ov) {
        if (id.isBlank()) return
        val cur = all(ctx)
        cur[id] = ov
        write(ctx, cur)
    }

    fun remove(ctx: Context, id: String) {
        val cur = all(ctx)
        cur.remove(id)
        write(ctx, cur)
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
    }

    /** 把覆盖层套到站内条目的副本上；没改过的原样返回 */
    fun apply(item: NavItem, ovs: Map<String, Ov>): NavItem {
        val ov = ovs[item.id] ?: return item
        return item.copy(
            name = ov.name.ifBlank { item.name },
            desc = ov.desc,
            cat = ov.cat.ifBlank { item.cat },
            sub = ov.sub,
            tags = ov.tags
        )
    }

    fun exportJson(ctx: Context): String {
        val root = JSONObject()
        root.put("v", 1)
        root.put("app", "xuetong-nav")
        root.put("items", JSONObject(prefs(ctx).getString(KEY, "{}")))
        return root.toString(2)
    }
}

/** 我的修改：列出本机改过的条目，可逐条撤销、导出 JSON、清空 */
@Composable
fun NavOverridesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var ver by remember { mutableStateOf(0) }
    val ovs = remember(ver) { NavOverrides.all(ctx) }
    val baseNames = remember {
        runCatching {
            val arr = JSONObject(NavStore.readText(ctx)).getJSONArray("links")
            val m = HashMap<String, String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                m[o.optString("id")] = o.optString("name")
            }
            m
        }.getOrDefault(HashMap<String, String>())
    }
    androidx.activity.compose.BackHandler(enabled = true) { onBack() }
    Scaffold { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("←") }
                Text(
                    "我的修改（" + ovs.size + "）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (ovs.isNotEmpty()) {
                    TextButton(onClick = {
                        val json = NavOverrides.exportJson(ctx)
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("xuetong-edits", json))
                        Toast.makeText(ctx, "修改内容 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    }) { Text("导出") }
                    TextButton(onClick = {
                        NavOverrides.clear(ctx)
                        ver++
                    }) { Text("清空") }
                }
            }
            HorizontalDivider()
            if (ovs.isEmpty()) {
                Text(
                    "还没有修改。在任意站点详情页点「编辑」改过的内容会列在这里。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(ovs.keys.toList()) { id ->
                        val ov = ovs[id]
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    ov?.name.orEmpty().ifBlank { baseNames[id] ?: id },
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1
                                )
                                Text(
                                    "编号 " + id + ((if (ov?.desc.orEmpty().isNotEmpty()) " · " + ov?.desc else "")),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                            }
                            TextButton(onClick = {
                                NavOverrides.remove(ctx, id)
                                ver++
                            }) { Text("撤销") }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}
