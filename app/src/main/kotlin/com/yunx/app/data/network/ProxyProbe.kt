/*
 * Xuetong Navigator - 判断这台机器上「有没有可能已经在走代理」
 *
 * 用途只有一个：解析失败后决定那句提醒怎么说，**绝不拿它拦人**。
 * 代理可以有很多层，我们只能看见其中三种：
 * 1. App 设置里自己填的代理（HttpClients）；
 * 2. 系统/WiFi 的 HTTP 代理（ProxySelector，Clash「系统代理」模式走这条）；
 * 3. VPN 传输（Clash TUN、v2rayNG 等，表现为一条 TRANSPORT_VPN 网络）。
 *
 * 还有一批代理是「只对单个 App 生效」的（分应用代理、模块注入），系统层查不出来。
 * 所以这里的结果只能用来选文案，不能用来阻止解析 —— 查不到不代表没有。
 */

package com.yunx.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

object ProxyProbe {

    @Volatile
    private var appContext: Context? = null

    /** 由 `YunXApp.onCreate` 调用一次 */
    fun install(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * 是否检测到任意一种代理痕迹（App 内配置 / 系统 HTTP 代理 / VPN）。
     *
     * ★ 有耗时操作（ProxySelector 可能触发网络状态查询），请在 IO 线程调用。
     */
    fun anyRoute(): Boolean =
        HttpClients.hasProxy() || systemProxyConfigured() || vpnActive()

    /** 系统/WiFi 里配置的 HTTP 代理；Android 的默认 ProxySelector 会读到它 */
    private fun systemProxyConfigured(): Boolean = runCatching {
        val selector = ProxySelector.getDefault() ?: return false
        selector.select(URI("https://www.google.com")).any { p ->
            p != null && p.type() != Proxy.Type.DIRECT && p.address() is InetSocketAddress
        }
    }.getOrDefault(false)

    /** 是否有 VPN 类型的网络在跑（TUN 模式的代理都算） */
    private fun vpnActive(): Boolean = runCatching {
        val ctx = appContext ?: return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }.getOrDefault(false)
}
