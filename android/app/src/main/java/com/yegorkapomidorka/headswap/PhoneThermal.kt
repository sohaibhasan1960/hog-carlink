package com.yegorkapomidorka.headswap

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import com.yegorkapomidorka.headswap.aa.ThermalSource

/** Нагрев телефона из PowerManager: статус (API 29) и прогноз headroom на 10 с (API 30; на старых и без HAL - NaN). */
class PhoneThermal(ctx: Context) : ThermalSource {
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val app = ctx.applicationContext
    private val wm = app.getSystemService(android.net.wifi.WifiManager::class.java)
    private val actm = app.getSystemService(android.app.ActivityManager::class.java)

    init {
        // 02 R9: стенд (debug/smoke) читает файл сбоев видео из папок приложения; в release заглушка
        com.yegorkapomidorka.headswap.aa.VideoFaultControl.attach(app)
    }

    /**
     * Звонок: режим аудио IN_CALL (GSM/VoLTE) или IN_COMMUNICATION с идущей записью микрофона (VoIP: WhatsApp и т.п.).
     * HOG CarLink: голосовое сообщение WhatsApp тоже включает IN_COMMUNICATION, но микрофон не пишет - это не звонок
     * (лог 2026-11-03: «звонки» по 6-722 с без SCO, видео зря падало до 15 fps). Записи других приложений видны без разрешений.
     */
    override fun inCall(): Boolean = try {
        val m = am?.mode ?: AudioManager.MODE_NORMAL
        m == AudioManager.MODE_IN_CALL ||
            (m == AudioManager.MODE_IN_COMMUNICATION && am?.activeRecordingConfigurations?.isNotEmpty() == true)
    } catch (_: Exception) {
        false
    }

    override fun batteryTempC(): Float = try {
        val i = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val t = i?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        if (t == Int.MIN_VALUE) Float.NaN else t / 10f
    } catch (_: Exception) {
        Float.NaN
    }

    /**
     * HOG CarLink 02 R10: частота и RSSI Wi-Fi клиента (SSID не читаем и не пишем). Телефон - точка доступа или
     * владелец P2P-группы: клиентского соединения нет, null (в строке «-»).
     */
    @Suppress("DEPRECATION")
    override fun wifiLink(): com.yegorkapomidorka.headswap.aa.WifiLink? = try {
        val info = wm?.connectionInfo
        val mhz = info?.frequency ?: -1
        // networkId без доступа к местоположению скрыт (-1) так же, как SSID: признак «не клиент» - только частота
        if (info == null || mhz <= 0) null else com.yegorkapomidorka.headswap.aa.WifiLink(mhz, info.rssi)
    } catch (_: Exception) {
        null
    }

    /** HOG CarLink 02 §8: свободная память системы, lowMemory, последний trim процесса и (по запросу) PSS. */
    override fun memory(withPss: Boolean): com.yegorkapomidorka.headswap.aa.MemorySample? = try {
        val mi = android.app.ActivityManager.MemoryInfo()
        actm?.getMemoryInfo(mi)
        val proc = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(proc)
        com.yegorkapomidorka.headswap.aa.MemorySample(
            pssKb = if (withPss) android.os.Debug.getPss() else 0L,
            availMb = mi.availMem / (1024 * 1024),
            low = mi.lowMemory,
            trimLevel = proc.lastTrimLevel,
        )
    } catch (_: Exception) {
        null
    }

    override fun status(): Int = try {
        pm?.currentThermalStatus ?: 0
    } catch (_: Exception) {
        0
    }

    override fun headroom(): Float = if (Build.VERSION.SDK_INT < 30) Float.NaN else try {
        pm?.getThermalHeadroom(HEADROOM_FORECAST_S) ?: Float.NaN
    } catch (_: Exception) {
        Float.NaN
    }

    private companion object {
        const val HEADROOM_FORECAST_S = 10
    }
}
