package com.yunx.app.ui.nav

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/*
 * 走 QQ 原生协议直接拉起客户端。
 * 腾讯的网页中间页（imgcache/club.vip.qq.com）是给特定客户端版本准备的活动页，
 * 在不少机型上停在加载失败，因此不再使用。
 */
private fun groupScheme(v: String): String =
    "mqqapi://group/join_troop?src_type=internal&version=1&troop_uin=$v" +
        "&subsource_id=1030&is_need_jump_aio=1"

private fun friendScheme(v: String): String =
    "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=$v" +
        "&card_type=person&source=qrcode"

@Composable
fun NavQq(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    var num by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }

    fun go(group: Boolean, label: String) {
        val v = num.filter { it.isDigit() }
        if (v.isEmpty()) {
            hint = "请输入" + label
            return
        }
        if (v.length < 5 || v.length > 12) {
            hint = "号码应为 5 到 12 位数字，请核对"
            return
        }
        val url = if (group) groupScheme(v) else friendScheme(v)
        hint = "正在打开 QQ"
        val r = runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
        if (r.isFailure) hint = "本机没有安装 QQ，无法跳转"
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 4.dp, end = 16.dp, top = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "搜索隐藏 Q群/Q号",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }

            Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                Text(
                    "输入群号或 QQ 号码，点按钮直接打开 QQ 的加群页或名片页。号码只在你的手机上拼进链接，软件不保存。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = num,
                    onValueChange = { s ->
                        num = s.filter { it.isDigit() }.take(12)
                        hint = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("输入群号或 QQ 号") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { go(true, "群号") },
                        modifier = Modifier.weight(1f)
                    ) { Text("加群") }
                    OutlinedButton(
                        onClick = { go(false, "QQ 号") },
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
                    "加群填群号，加好友填 QQ 号，两者不是同一个号码。跳转后由 QQ 自己处理，加载失败的老版中间页已经不用了。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
