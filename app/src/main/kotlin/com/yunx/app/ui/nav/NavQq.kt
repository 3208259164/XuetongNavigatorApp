package com.yunx.app.ui.nav

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

// 腾讯中间页模板：号码插进 troop_uin= 或 uin= 后，页面本身不展示任何群号
private const val TPL_GROUP = "https://imgcache.qq.com/club/themes/mobile/middle_page/index.html?url=https%3A%2F%2Fclub.vip.qq.com%2Ftransfer%3Fbundle_name%3Dmini_game_%26page_name%3DMiniGameTaskCenter%26kr_turbo_display%3D1%26kr_min_res_version%3D3350%26new_year_actid%3Dact2026_festival%26act_id%3D10059_3_AwNeJF%26bottom_nav_bar_immersive%3D1%26adtag%3Dpcqrcode%26open_kuikly_info%3D%257B%2522error_url%2522%253A%2522mqqapi%253A%255C%252F%255C%252Fgroup%255C%252Fjoin_troop%253Fsrc_type%253Dinternal%2526version%253D1%2526troop_uin%3D%2526subsource_id%253D1030%2526is_need_jump_aio%3D1%2522%257D%26traceDetail%3Dbase64-eyJhcHBpZCI6Im91dHNpZGUiLCJwYWdlX2lkIjoibm90X3FxIn0%253D&qq_aio_chat_type=3"
private const val TPL_FRIEND = "https://imgcache.qq.com/club/themes/mobile/middle_page/index.html?url=https%3A%2F%2Fclub.vip.qq.com%2Ftransfer%3Fbundle_name%3Dmini_game_%26page_name%3DMiniGameTaskCenter%26kr_turbo_display%3D1%26kr_min_res_version%3D3350%26new_year_actid%3Dact2026_festival%26act_id%3D10059_3_AwNeJF%26bottom_nav_bar_immersive%3D1%26adtag%3Dpcqrcode%26open_kuikly_info%3D%257B%2522error_url%2522%253A%2522mqqapi%253A%252F%252Fcard%252Fshow_pslcard%253Fsrc_type%253Dinternal%2526version%253D1%2526uin%253D%2526card_type%253Dperson%2526source%253Dqrcode%2522%257D%26traceDetail%3Dbase64-eyJhcHBpZCI6Im91dHNpZGUiLCJwYWdlX2lkIjoibm90X3FxIn0%253D&qq_aio_chat_type=3"

private fun buildQqUrl(tpl: String, key: String, v: String): String? {
    val re = Regex("(%2526)" + key + "(%3D|%253D)(%2526)")
    if (!re.containsMatchIn(tpl)) return null
    return tpl.replace(re) { m ->
        m.groupValues[1] + key + m.groupValues[2] + v + m.groupValues[3]
    }
}

@Composable
fun NavQq(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    var num by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }

    fun go(key: String, tpl: String, label: String) {
        val v = num.filter { it.isDigit() }
        if (v.isEmpty()) { hint = "请输入" + label; return }
        if (v.length < 5 || v.length > 12) { hint = "号码应为 5 到 12 位数字，请核对"; return }
        val url = buildQqUrl(tpl, key, v)
        if (url == null) { hint = "链接模板异常，请反馈"; return }
        hint = "正在跳转"
        val ok = runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (!ok) hint = "没有可打开的应用，请确认已安装 QQ 或浏览器"
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(start = 4.dp, end = 16.dp, top = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "QQ 群与号",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }

            Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                Text(
                    "输入群号或 QQ 号，点按钮直接跳转。号码只在你的手机上拼进链接，页面不留存。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = num,
                    onValueChange = { s -> num = s.filter { it.isDigit() }.take(12); hint = "" },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("输入群号或 QQ 号") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { go("troop_uin", TPL_GROUP, "群号") },
                        modifier = Modifier.weight(1f)
                    ) { Text("加群") }
                    OutlinedButton(
                        onClick = { go("uin", TPL_FRIEND, "QQ 号") },
                        modifier = Modifier.weight(1f)
                    ) { Text("加 QQ") }
                }
                if (hint.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    "加群填群号，加好友填 QQ 号，两者不是同一个号码。跳转后由腾讯页面完成加群或加好友，软件不保存你输入的内容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
