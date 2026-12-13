package com.yegorkapomidorka.headswap.dex

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import com.yegorkapomidorka.headswap.AppLog

/**
 * HOG CarLink (ADR 0071): «Свой лаунчер» сам включает беспроводную отладку на время активации и выключает её, когда
 * доступ получен и лаунчер дорабатывает, или попытка кончилась. Сопряжение по-прежнему одно, с кодом от человека.
 *
 * Право WRITE_SECURE_SETTINGS выдаёт adb shell активации с телефона ([PhoneActivationPolicy.grantCommand]). Android не
 * сужает его до одной настройки: ограничение только здесь - пишем один ключ [KEY] и выключаем только то, что включили сами
 * (отметка [PREF_OURS_AT] на диске: активация перезапускает процесс). На Android 17 отладка нужна хосту VDM для
 * перезапуска ([VdmHostRestart.blocker], ADR 0033) - там после активации её не выключаем, пока не выключат переключатель.
 */
internal object WirelessDebugAuto {
    const val KEY = "adb_wifi_enabled"
    /** Между автозапусками активации из машины: петля «машина - отказ - активация» не крутится чаще. */
    const val COOLDOWN_MS = 2 * 60_000L
    /**
     * Окно отметки: включили мы, а система сбросила (диалог «разрешить в этой сети») - если человек разрешит позже, в окне
     * это всё ещё наше. Дальше отметка «протухла»: выключаем, если включено, и забываем.
     */
    const val STALE_MS = 3 * 60_000L
    /** После READY лаунчер ещё работает в группе adbd (проверка живучести 6 с, хост VDM, права уведомлений). */
    const val OFF_AFTER_READY_MS = 20_000L

    enum class Off { TURN_OFF, NOT_OURS, KEEP_REQUIRED, NO_PERMISSION, ALREADY_OFF }

    // --- чистые правила (тесты) ---

    fun shouldTurnOn(enabled: Boolean, canWrite: Boolean, debugOn: Boolean, wifi: Boolean): Boolean =
        enabled && canWrite && !debugOn && wifi

    fun offDecision(ours: Boolean, canWrite: Boolean, debugOn: Boolean, keepRequired: Boolean): Off = when {
        !ours -> Off.NOT_OURS
        !debugOn -> Off.ALREADY_OFF
        keepRequired -> Off.KEEP_REQUIRED
        !canWrite -> Off.NO_PERMISSION
        else -> Off.TURN_OFF
    }

    /** Отметку забываем только когда выключено и окно позднего включения прошло (или выключение сделано нами). */
    fun forgetMark(decision: Off, oursAt: Long, now: Long): Boolean =
        decision == Off.ALREADY_OFF && (now - oursAt >= STALE_MS || now < oursAt)

    fun mayAutoStart(enabled: Boolean, canWrite: Boolean, paired: Boolean, busy: Boolean, now: Long, lastAuto: Long): Boolean =
        enabled && canWrite && paired && !busy && (lastAuto <= 0 || now - lastAuto >= COOLDOWN_MS || now < lastAuto)

    fun stale(oursAt: Long, now: Long): Boolean = oursAt > 0 && (now - oursAt >= STALE_MS || now < oursAt)

    /**
     * Напоминание «выключите отладку» на главном экране, и в режиме лаунчера, и после «скрыть»: отладка открыта по нашей
     * отметке вне попытки - значит, выключить не вышло (нет права, сбой записи). Свою, включённую человеком, не трогаем.
     */
    fun offExpected(ours: Boolean, keepRequired: Boolean, busy: Boolean): Boolean = ours && !keepRequired && !busy

    // --- телефон ---

    fun canWrite(ctx: Context): Boolean =
        ctx.checkSelfPermission(PhoneActivationPolicy.SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun debugOn(ctx: Context): Boolean = runCatching { Settings.Global.getInt(ctx.contentResolver, KEY, 0) == 1 }.getOrDefault(false)

    /** Android 17: хост рабочего стола перезапускается только при включённой беспроводной отладке (ADR 0033). */
    fun keepRequired(): Boolean = VdmDesktop.supported

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(PREF_ENABLED, true)

    /** С экрана настроек: запись в Settings - не на главном потоке. Выключение переключателя гасит и на Android 17. */
    fun setEnabled(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        prefs(app).edit { putBoolean(PREF_ENABLED, on) }
        AppLog.i("WDA auto=${if (on) "on" else "off"}")
        if (!on) Thread({ turnOffIfOurs(app, "switch-off", force = true) }, "wda-off").start()
    }

    private fun oursAt(ctx: Context): Long = prefs(ctx).getLong(PREF_OURS_AT, 0L)

    fun ours(ctx: Context): Boolean = oursAt(ctx) > 0

    /** Перед поиском портов активации (рабочая нить). Отметку пишем до самой записи: процесс может смениться в любой момент. */
    fun turnOnForActivation(ctx: Context): Boolean {
        val debugOn = debugOn(ctx)
        if (!shouldTurnOn(enabled(ctx), canWrite(ctx), debugOn, PhoneAdb.wifiAvailable(ctx))) {
            AppLog.i("WDA on skipped enabled=${enabled(ctx)} canWrite=${canWrite(ctx)} debugOn=$debugOn")
            return false
        }
        prefs(ctx).edit(commit = true) { putLong(PREF_OURS_AT, System.currentTimeMillis()) }
        scheduleSweep(ctx)
        val written = runCatching { Settings.Global.putInt(ctx.contentResolver, KEY, 1) }
            .onFailure { AppLog.i("WDA on failed ${it.javaClass.simpleName}") }.getOrDefault(false)
        // система может сразу вернуть 0 (нет Wi-Fi, сеть ещё не разрешена): отметку держим окно STALE_MS - позднее «разрешить» наше
        val on = written && debugOn(ctx)
        if (!written) prefs(ctx).edit { remove(PREF_OURS_AT) }
        AppLog.i("WDA on written=$written on=$on")
        return on
    }

    /**
     * Доступ получен, попытка кончилась, отметка протухла или выключили переключатель: гасим, только если включали сами.
     * [force] - и на Android 17 (человек сам выключил автоуправление).
     */
    fun turnOffIfOurs(ctx: Context, why: String, force: Boolean = false) {
        val at = oursAt(ctx)
        if (at <= 0) return
        val now = System.currentTimeMillis()
        val decision = offDecision(true, canWrite(ctx), debugOn(ctx), keepRequired() && !force)
        when (decision) {
            Off.TURN_OFF -> {
                runCatching { Settings.Global.putInt(ctx.contentResolver, KEY, 0) }
                    .onFailure { AppLog.i("WDA off failed ${it.javaClass.simpleName}") }
                if (!debugOn(ctx)) prefs(ctx).edit { remove(PREF_OURS_AT) }   // не вышло - отметка остаётся: напоминание и sweep
            }
            Off.ALREADY_OFF -> if (force || forgetMark(decision, at, now)) prefs(ctx).edit { remove(PREF_OURS_AT) }
            else -> Unit   // KEEP_REQUIRED, NO_PERMISSION: отметка остаётся - переключатель и напоминание её видят
        }
        AppLog.i("WDA off why=$why decision=$decision on=${debugOn(ctx)} ours=${ours(ctx)}")
    }

    /** Из нового процесса после READY: выключить, когда лаунчер доработает. Нить, не главный поток инструментирования. */
    fun turnOffAfterReady(ctx: Context) {
        if (!ours(ctx)) return
        val app = ctx.applicationContext
        Thread({
            runCatching { Thread.sleep(OFF_AFTER_READY_MS) }
            turnOffIfOurs(app, "ready")
        }, "wda-off-ready").start()
    }

    /** Отметка протухла (попытка оборвалась вместе с процессом, отказ инструментирования): не оставлять отладку открытой. */
    fun sweep(ctx: Context) {
        if (stale(oursAt(ctx), System.currentTimeMillis())) turnOffIfOurs(ctx, "stale")
    }

    /** Машина пришла, а доступа нет: запустить активацию самим. true - запущена, человеку писать «подождите». */
    fun autoStart(ctx: Context, why: String): Boolean {
        val now = System.currentTimeMillis()
        val state = PhoneActivationState(ctx)
        val paired = state.paired && PhoneAdb.hasIdentity(ctx)
        if (!mayAutoStart(enabled(ctx), canWrite(ctx), paired, PhoneActivation.busy, now, prefs(ctx).getLong(PREF_LAST_AUTO, 0L))) return false
        if (!PhoneAdb.wifiAvailable(ctx)) {
            AppLog.i("WDA auto-start skipped why=$why: no Wi-Fi")
            return false
        }
        val started = runCatching { PhoneActivation.start(ctx) }
            .onFailure { AppLog.i("WDA auto-start failed ${it.javaClass.simpleName}") }.isSuccess
        if (started) prefs(ctx).edit { putLong(PREF_LAST_AUTO, now) }
        AppLog.i("WDA auto-start why=$why started=$started")
        return started
    }

    fun offExpected(ctx: Context): Boolean = offExpected(ours(ctx), keepRequired(), PhoneActivation.busy)

    /** Подстраховка вне процесса: через окно отметки - sweep, даже если ни сервис, ни экран не поднимутся. */
    private fun scheduleSweep(ctx: Context) {
        runCatching {
            val pi = PendingIntent.getBroadcast(ctx, 71, Intent(ctx, SweepReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ctx.getSystemService(AlarmManager::class.java)
                .set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + STALE_MS + 15_000L, pi)
        }.onFailure { AppLog.i("WDA sweep alarm failed ${it.javaClass.simpleName}") }
    }

    /** Будильник окна отметки. Не экспортирован. */
    class SweepReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            Thread({ try { sweep(context.applicationContext) } finally { pending.finish() } }, "wda-sweep").start()
        }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "wireless_debug_auto"
    private const val PREF_ENABLED = "enabled"
    private const val PREF_OURS_AT = "ours_at"
    private const val PREF_LAST_AUTO = "last_auto"
}
