package com.yegorkapomidorka.headswap.dex

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import java.net.InetSocketAddress
import java.net.Socket

/**
 * HOG CarLink, 10 R5 (ADR 0068): видно ли пользователю, что отладка телефона открыта по сети.
 * - [Notice.TCP_OPEN]: adbd слушает TCP 5555 ([VdmHostRestart.FIXED_TCP_PORT], Samsung с Android 17 закрепляет его
 *   до перезагрузки). Пока порт открыт, на главном экране приложения карточка - всегда, её не закрыть.
 * - [Notice.WIFI_REMINDER]: вне этой связки и вне режима «Свой лаунчер» включена «Беспроводная отладка» - напоминание
 *   выключить её, если не нужна (можно скрыть). Если её включило само приложение (ADR 0071) и выключить не вышло -
 *   напоминание и в режиме лаунчера, и после «скрыть» ([WirelessDebugAuto.offExpected]).
 */
internal object AdbExposure {
    enum class Notice { NONE, TCP_OPEN, WIFI_REMINDER }

    /** service.adb.tcp.port: открыт, если там порт 1..65535. */
    fun tcpPortOpen(prop: String?): Boolean = prop?.trim()?.toIntOrNull()?.let { it in 1..65535 } == true

    /**
     * [offExpected] (ADR 0071): автоуправление отладкой включено и попытки нет - отладка должна быть выключена, значит
     * выключить не вышло. Тогда напоминаем и в режиме лаунчера, и после «скрыть»: молча открытой её не оставляем.
     */
    fun notice(
        tcpOpen: Boolean, adbWifi: Boolean, samsungA17: Boolean, desktopMode: Boolean, reminderDismissed: Boolean,
        offExpected: Boolean = false,
    ): Notice = when {
        tcpOpen -> Notice.TCP_OPEN
        adbWifi && !samsungA17 && offExpected -> Notice.WIFI_REMINDER
        adbWifi && !samsungA17 && !desktopMode && !reminderDismissed -> Notice.WIFI_REMINDER
        else -> Notice.NONE
    }

    /**
     * Текущее состояние. Блокирующее (проба loopback до 300 мс): только с рабочей нити. Свойство adbd читается
     * не на всех прошивках, поэтому, если оно пусто, спрашиваем сам порт на 127.0.0.1.
     */
    fun current(ctx: Context, desktopMode: Boolean): Notice {
        val tcp = tcpPortOpen(prop("service.adb.tcp.port")) || probe(VdmHostRestart.FIXED_TCP_PORT)
        val wifi = runCatching { Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) == 1 }.getOrDefault(false)
        val samsungA17 = Build.MANUFACTURER.equals("samsung", ignoreCase = true) && VdmDesktop.supported
        return notice(tcp, wifi, samsungA17, desktopMode, reminderDismissed(ctx), WirelessDebugAuto.offExpected(ctx))
    }

    fun reminderDismissed(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun dismissReminder(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, true) }

    private const val PREFS = "adb_exposure"
    private const val KEY = "wifi_reminder_dismissed"

    /** Скрытый API, но только чтение; если прошивка его закрыла - проба порта ниже. */
    @android.annotation.SuppressLint("PrivateApi")
    private fun prop(name: String): String? = runCatching {
        val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
        (get.invoke(null, name) as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** Только соединение и сразу закрытие: без рукопожатия ADB запроса ключа на телефоне не бывает. */
    private fun probe(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300) }
        true
    }.getOrDefault(false)
}
