package com.yegorkapomidorka.headswap.link.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Build
import com.yegorkapomidorka.headswap.link.diag.WLog

/**
 * HOG CarLink (ревью 2026-12-03, п.13): в открытой или «гостевой» (вход через страницу) сети Wi-Fi кафе или офиса
 * маяк не шлём и ГУ из неё не пускаем: иначе первым подключиться мог бы любой чужой телефон или ноутбук в этой сети.
 * Сеть машины, хотспот телефона и Wi-Fi Direct не затрагиваются; домашняя сеть с паролем - как раньше.
 */
object PublicWifi {
    /** Решение без Android: [open] - сеть без пароля (null - неизвестно), [captive] - вход через страницу. */
    fun untrusted(open: Boolean?, captive: Boolean): Boolean = open == true || captive

    /** Имя интерфейса Wi-Fi-сети, к которой телефон подключён как клиент (дом, работа); null - такой нет. */
    fun staIface(ctx: Context): String? = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm.allNetworks.firstNotNullOfOrNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@firstNotNullOfOrNull null
            // VPN тоже сообщает транспорт Wi-Fi под собой: его интерфейс (tun0) - не сеть дома
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                cm.getLinkProperties(n)?.interfaceName else null
        }
    } catch (e: Exception) {
        WLog.ev(WLog.LINK, "sta-check-fail", "err" to e.javaClass.simpleName)
        null
    }

    /** Имя интерфейса текущей Wi-Fi-сети клиента, если она открытая или гостевая; иначе null. */
    fun untrustedIface(ctx: Context): String? = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        cm.allNetworks.firstNotNullOfOrNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@firstNotNullOfOrNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@firstNotNullOfOrNull null
            val open = if (Build.VERSION.SDK_INT >= 31) (caps.transportInfo as? WifiInfo)?.currentSecurityType?.let {
                it == WifiInfo.SECURITY_TYPE_OPEN || it == WifiInfo.SECURITY_TYPE_OWE
            } else null
            val captive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            if (untrusted(open, captive)) cm.getLinkProperties(n)?.interfaceName else null
        }
    } catch (e: Exception) {
        WLog.ev(WLog.LINK, "public-wifi-check-fail", "err" to e.javaClass.simpleName)
        null
    }
}
