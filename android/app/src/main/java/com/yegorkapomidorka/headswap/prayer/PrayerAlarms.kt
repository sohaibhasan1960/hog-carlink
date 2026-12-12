package com.yegorkapomidorka.headswap.prayer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.CarLifeState
import com.yegorkapomidorka.headswap.MainActivity
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

/**
 * HOG CarLink: будильники намаза. Событие намаза (азан, икама, азкары) - setAlarmClock: Doze и менеджер батареи Honor
 * его не откладывают. Напоминание зикра - точный будильник (USE_EXACT_ALARM). После срабатывания - следующий.
 */
object PrayerAlarms {
    private const val REQ_MAIN = 7101
    private const val REQ_DHIKR = 7102
    const val ACTION_ALARM = "com.hog.carlink.PRAYER_ALARM"
    const val EXTRA_KIND = "kind"
    const val EXTRA_PRAYER = "prayer"
    const val EXTRA_AT = "at"
    const val EXTRA_KEY = "key"

    /** Пересчитать и поставить оба будильника (или снять, если выключено). */
    fun reschedule(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val prefs = PrayerPrefs(app)
        val main = pending(app, REQ_MAIN, null)
        val dhikr = pending(app, REQ_DHIKR, null)
        am.cancel(main)
        am.cancel(dhikr)
        if (!prefs.enabled || !prefs.hasLocation) return
        // HOG (ADR 0048): таблица министерства для Иордании - попутно, не чаще раза в сутки; новые дни - пересчёт
        AwqafSync.maybe(app) { reschedule(app) }
        // HOG (батарея): вне машины будильники не ставим - телефон не просыпается ради уведомлений. Сессия моста
        // или машина рядом по Bluetooth ставят их снова (BridgeService). Исключение - «азан везде» (soundAlways).
        if (!inCar(app) && !prefs.soundAlways) {
            AppLog.i("намаз: вне машины - будильники не ставлю")
            PrayerAlarmHealth.record(app, PrayerAlarmHealth.Last.OUTSIDE)
            return
        }
        val now = System.currentTimeMillis()
        val today = prefs.day(LocalDate.now()) ?: return
        val tomorrow = prefs.day(LocalDate.now().plusDays(1)) ?: return
        val cfg = prefs.config()
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.US)
        PrayerPlan.next(now, today, tomorrow, cfg, prefs.fired)?.let { e ->
            val show = PendingIntent.getActivity(app, REQ_MAIN, Intent(app, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_PRAYER, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            try {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(e.at, show), pending(app, REQ_MAIN, e))
                AppLog.i("намаз: будильник ${e.kind} ${e.prayer ?: ""} ${fmt.format(Date(e.at))}")
                PrayerAlarmHealth.record(app, PrayerAlarmHealth.Last.SET, e.kind, e.prayer, e.at)
            } catch (x: SecurityException) {
                AppLog.i("намаз: будильник не поставлен: ${x.message}")
                // HOG (04 R7): неудача видна на экране намаза, а не только в логе
                PrayerAlarmHealth.record(app, PrayerAlarmHealth.Last.FAILED, e.kind, e.prayer)
            }
        }
        PrayerPlan.nextDhikr(now, today, tomorrow, cfg)?.let { e ->
            try {
                if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.at, pending(app, REQ_DHIKR, e))
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.at, pending(app, REQ_DHIKR, e))
            } catch (x: SecurityException) {
                AppLog.i("намаз: напоминание зикра не поставлено: ${x.message}")
            }
        }
    }

    private fun pending(ctx: Context, req: Int, e: PrayerPlan.Event?): PendingIntent {
        val i = Intent(ctx, PrayerAlarmReceiver::class.java).setAction(ACTION_ALARM)
        if (e != null) i.putExtra(EXTRA_KIND, e.kind.name).putExtra(EXTRA_PRAYER, e.prayer?.name).putExtra(EXTRA_AT, e.at).putExtra(EXTRA_KEY, e.key)
        return PendingIntent.getBroadcast(ctx, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * Телефон в машине: идёт сессия моста или выбранная машина рядом по Bluetooth. HOG: флаги в памяти теряются, если
     * система убила процесс посреди поездки - тогда азан приходил немым уведомлением и следующие будильники снимались
     * (ревью 2026-12-03, п.46). Поэтому ещё и отметка на диске, не старше [CAR_MEMORY_MS].
     */
    fun inCar(ctx: Context): Boolean =
        CarLifeState.running || CarLifeState.carAuto || carRemembered(carAt(ctx), System.currentTimeMillis())

    /** Чистое решение (под тест): отметка «в машине» свежее [CAR_MEMORY_MS] (и не из будущего). */
    fun carRemembered(carAt: Long, now: Long): Boolean = carAt > 0 && now - carAt in 0..CAR_MEMORY_MS

    /** Машина появилась (отметка = сейчас) или ушла штатно (отметка стирается). */
    fun rememberCar(ctx: Context, inCar: Boolean) {
        val sp = ctx.applicationContext.getSharedPreferences(CAR_PREFS, Context.MODE_PRIVATE)
        if (inCar) sp.edit().putLong(K_CAR_AT, System.currentTimeMillis()).apply() else sp.edit().remove(K_CAR_AT).apply()
    }

    private fun carAt(ctx: Context): Long =
        ctx.applicationContext.getSharedPreferences(CAR_PREFS, Context.MODE_PRIVATE).getLong(K_CAR_AT, 0L)

    const val CAR_MEMORY_MS = 3 * 60 * 60_000L
    private const val CAR_PREFS = "prayer_car"
    private const val K_CAR_AT = "car_at"
}

/**
 * События системы (перезагрузка, смена времени/пояса, обновление приложения, снова выданное разрешение на точные
 * будильники - 04 R8): пересчёт будильников. Экспортирован ради них; чужие действия не принимаем.
 */
class PrayerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        AppLog.init(ctx)
        AppLog.i("намаз: ${intent.action} - пересчёт будильников")
        PrayerAlarms.reschedule(ctx)
    }

    companion object {
        /** Должны совпадать с intent-filter в AndroidManifest.xml (тест PrayerReceiverManifestTest). */
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            // AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED (API 31; строкой - minSdk 29)
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}

/** Срабатывание будильника. Не экспортирован: чужое приложение не может включить азан. */
class PrayerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != PrayerAlarms.ACTION_ALARM) return
        AppLog.init(ctx)
        val kind = intent.getStringExtra(PrayerAlarms.EXTRA_KIND)?.let { k -> PrayerPlan.Kind.values().firstOrNull { it.name == k } }
        val prayer = intent.getStringExtra(PrayerAlarms.EXTRA_PRAYER)?.let { p -> Prayer.values().firstOrNull { it.name == p } }
        val at = intent.getLongExtra(PrayerAlarms.EXTRA_AT, 0)
        val now = System.currentTimeMillis()
        // отметить до звука: даже опоздавшее событие не планируем повторно
        intent.getStringExtra(PrayerAlarms.EXTRA_KEY)?.let { PrayerPrefs(ctx).markFired(it, LocalDate.now()) }
        if (kind != null && !PrayerPlan.stale(at, now)) PrayerEvents.fire(ctx, kind, prayer)
        else AppLog.i("намаз: событие $kind опоздало или пустое, пропускаю")
        PrayerAlarms.reschedule(ctx)
    }
}
