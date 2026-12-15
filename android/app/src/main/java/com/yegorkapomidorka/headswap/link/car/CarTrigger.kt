package com.yegorkapomidorka.headswap.link.car

import android.content.Context
import android.content.Intent
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.BridgeService
import com.yegorkapomidorka.headswap.BuildConfig
import com.yegorkapomidorka.headswap.link.diag.WLog

/**
 * HOG CarLink: one entry point for "the selected car is near / gone", shared by the ACL receiver ([CarAclReceiver]) and
 * the CDM presence service ([CarPresenceService]). Both may fire for the same connection: BridgeService treats a repeated
 * ACTION_WIFI_B_AUTO as auto-mark, and a repeated auto-off only re-arms the debounce. [source] goes to WL to show which
 * path actually woke the app.
 */
object CarTrigger {
    /** true - служба запущена (ревью 2: возобновление гасит свою отметку только при успехе). */
    fun near(ctx: Context, source: String): Boolean {
        if (!BuildConfig.WIRELESS_BETA) return false
        WLog.ev(WLog.TRIGGER, "car-near", "src" to source)
        // HOG (01 R4): батарея, «Ограничено», корзина ожидания, привязка CDM - до старта службы: ограничение как раз ему мешает
        com.yegorkapomidorka.headswap.ui.BackgroundCheck.onCarNear(ctx, source)
        if (com.yegorkapomidorka.headswap.support.AccountGate.required(ctx)) {      // не активировано: нет почты / подписки
            AppLog.i("$source: машина рядом, но приложение не активировано - мост не запускаю")
            WLog.ev(WLog.TRIGGER, "no-account", "src" to source)
            // ADR 0091: после обновления почта нужна и тем, кто раньше обходился без неё - не молчать, позвать в приложение
            com.yegorkapomidorka.headswap.support.AccountGate.notifyNeedEmail(ctx)
            return false
        }
        var started = false
        try {
            ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_WIFI_B_AUTO))
            started = true
        } catch (e: Exception) {      // ForegroundServiceStartNotAllowedException и пр.: из фона без исключений запуск запрещён
            AppLog.e("$source: старт сервиса", e)
            WLog.ev(WLog.TRIGGER, "fgs-fail", "err" to e.javaClass.simpleName, "src" to source)
        }
        // HOG (01 R5 / 03 R6): для проверки пробуждения в режиме установки - машина появилась, служба поднялась ли
        com.yegorkapomidorka.headswap.ui.SetupPrefs.noteCarNear(ctx, source, started)
        return started
    }

    fun gone(ctx: Context, source: String) {
        if (!BuildConfig.WIRELESS_BETA) return
        WLog.ev(WLog.TRIGGER, "car-gone", "src" to source)
        // сервиса нет - гасить нечего; startService на пустой сервис из фона не нужен
        if (!BridgeService.alive) return
        try {
            ctx.startService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_WIFI_B_AUTO_OFF))
        } catch (e: Exception) {
            AppLog.e("$source: отбой сервису", e)
            WLog.ev(WLog.TRIGGER, "fgs-fail", "err" to e.javaClass.simpleName, "action" to "off", "src" to source)
        }
    }
}
