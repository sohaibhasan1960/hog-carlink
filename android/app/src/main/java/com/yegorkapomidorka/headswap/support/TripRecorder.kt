package com.yegorkapomidorka.headswap.support

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.link.diag.TripLog
import com.yegorkapomidorka.headswap.link.diag.WLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * HOG CarLink: ملخّص الرحلة. Слушает строки [WLog] ([TripLog]), на конце рейса пишет короткую сводку (последние
 * [KEEP]) и показывает уведомление с кнопкой «مشاركة». Ставится из BridgeService.onCreate.
 *
 * ADR 0040: открытый рейс раз в минуту сохраняется в настройки ([K_OPEN], только числа); после смерти процесса
 * рейс восстанавливается и получает строку `WL trip proc-death`. Готовые сводки - текст ([K_LIST], как раньше) и
 * поля ([K_JSON]). Всё остаётся на телефоне: наружу только кнопкой «مشاركة» или в zip поддержки вручную.
 */
object TripRecorder {
    private const val PREFS = "trip_summaries"
    private const val K_LIST = "list"
    /** Поля готовых сводок (JSON-массив, новые первыми), для проверки 06 R3 и 02 §9.ج по пяти рейсам. */
    private const val K_JSON = "list_json"
    /** Открытый рейс ([TripLog.snapshot]) и когда он сохранён. */
    private const val K_OPEN = "open"
    private const val K_OPEN_AT = "open_at"
    private const val FLUSH_MS = 60_000L
    /** Между сводками: в самих сводках пустых строк нет (управляющие символы в XML настроек ненадёжны). */
    private const val SEP = "\n\n\n"
    const val KEEP = 10
    private const val CHANNEL = "trip_summary"
    private const val NOTIF_ID = 7320

    private val log = TripLog()
    /** ADR 0093: до какого этапа дошла попытка связи - для отчёта connectIssues на конце рейса. */
    private val connect = com.yegorkapomidorka.headswap.link.diag.ConnectLog()
    @Volatile private var app: Context? = null
    /** Запись и уведомление - не на нити журнала (часто главной или сетевой). */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "trip-summary").apply { isDaemon = true } }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Рейс закрывается тишиной и без новых строк WL (Стоп, конец ожидания без автовыключения или после него). */
    private val idleCheck = Runnable { idleNow() }
    /** Раз в минуту, пока рейс открыт: сохранить его на диск. */
    private val flush = object : Runnable {
        override fun run() {
            val ctx = app ?: return
            if (!log.active) return
            worker.execute { saveOpen(ctx) }
            main.postDelayed(this, FLUSH_MS)
        }
    }

    fun install(ctx: Context) {
        if (app != null) return
        val c = ctx.applicationContext
        app = c
        val restored = restoreOpen(c)
        WLog.tap = { line -> onLine(line) }
        ConnectIssues.kick(c)      // ADR 0093: очередь отчётов, оставшаяся с прошлого процесса
        if (restored) {
            WLog.ev("trip", "proc-death", "reason" to exitReason(c))
            main.postDelayed(flush, FLUSH_MS)
        }
    }

    private fun finishAttempt(t: TripLog.Trip) = try { connect.finish(t.endMs) } catch (_: Exception) { null }

    private fun idleNow() {
        log.idle(System.currentTimeMillis())?.let { t ->
            val att = finishAttempt(t)
            worker.execute { publish(t, att) }
        }
        scheduleIdle()
    }

    private fun scheduleIdle() {
        main.removeCallbacks(idleCheck)
        if (!log.active) return
        val grace = log.pendingCloseUntil
        val delay = if (grace != null) maxOf(1_000L, grace - System.currentTimeMillis() + 1_000) else TripLog.IDLE_END_MS + 1_000
        main.postDelayed(idleCheck, delay)
    }

    /** Открытый рейс с диска (процесс умер посреди рейса). Слишком старый - закрыть сразу по своим данным. */
    private fun restoreOpen(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = p.getString(K_OPEN, null) ?: return false
        val at = p.getLong(K_OPEN_AT, 0L)
        p.edit().remove(K_OPEN).remove(K_OPEN_AT).apply()
        val closed = try { log.restoreOrClose(org.json.JSONObject(raw), at, System.currentTimeMillis()) } catch (_: Exception) { null }
        val ok = log.active
        AppLog.i("ملخص الرحلة: открытый рейс с диска ${if (ok) "продолжен" else if (closed != null) "закрыт отдельно (старый или после auto-off)" else "не прочитан"}", true)
        if (closed != null) worker.execute { publish(closed) }
        return ok
    }

    private fun saveOpen(ctx: Context) {
        val o = try { log.snapshot() } catch (_: Exception) { null }
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (o == null) e.remove(K_OPEN).remove(K_OPEN_AT) else e.putString(K_OPEN, o.toString()).putLong(K_OPEN_AT, System.currentTimeMillis())
        e.apply()
        // 09 R1(ج): метка в записи о смерти процесса - умер ли он внутри рейса (снимается, когда рейс закрыт)
        com.yegorkapomidorka.headswap.CrashLog.markTrip(ctx, o != null)
    }

    /** Почему умер прошлый процесс (ADR 0040: low_memory|crash|anr|other|unknown). */
    private fun exitReason(ctx: Context): String {
        if (android.os.Build.VERSION.SDK_INT < 30) return "unknown"      // API 30+, minSdk 29
        return try {
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            am?.getHistoricalProcessExitReasons(ctx.packageName, 0, 1)?.firstOrNull()?.let { exitReasonName(it.reason) } ?: "unknown"
        } catch (_: Exception) { "unknown" }
    }

    /** Код ApplicationExitInfo.REASON_* -> слово контракта. Чистая. */
    fun exitReasonName(reason: Int): String = when (reason) {
        3 -> "low_memory"          // REASON_LOW_MEMORY
        4, 5 -> "crash"            // REASON_CRASH, REASON_CRASH_NATIVE
        6 -> "anr"                 // REASON_ANR
        0 -> "unknown"             // REASON_UNKNOWN
        else -> "other"
    }

    private fun onLine(line: String) {
        val now = System.currentTimeMillis()
        val trip = try { log.feed(line, now) } catch (e: Exception) {
            AppLog.i("ملخص الرحلة: строка не разобрана (${e.javaClass.simpleName})")
            null
        }
        // границы рейса (сессия, её конец, автовыключение) - на диск сразу: смерть процесса в минуту ожидания после
        // auto-off не должна выглядеть как proc-death посреди рейса
        val ctx = app
        if (ctx != null && (" link session" in line || " auto-off " in line || line.endsWith(" auto-off"))) worker.execute { saveOpen(ctx) }
        main.post {
            scheduleIdle()
            // раз в минуту, не перевзводить на каждой строке (иначе при строке чаще минуты не сработает никогда)
            if (log.active && !main.hasCallbacks(flush)) main.postDelayed(flush, FLUSH_MS)
        }
        if (trip != null) {
            val att = finishAttempt(trip)       // до новой строки: она уже из следующего рейса
            worker.execute { publish(trip, att) }
        }
        try { connect.feed(line, now) } catch (_: Exception) { }
        // ГУ пришла, телефон не пустил: отчёт сразу, до конца рейса (2026-12-17: рейс не закрылся, отчёта не было)
        if (ctx != null) try {
            connect.earlyFailure(line, now)?.let { a -> worker.execute { try { ConnectIssues.onAttempt(ctx, a) } catch (_: Exception) { } } }
        } catch (_: Exception) { }
    }

    private fun publish(trip: TripLog.Trip, attempt: com.yegorkapomidorka.headswap.link.diag.ConnectLog.Attempt? = null) {
        val ctx = app ?: return
        // ADR 0093: итог попытки связи этого рейса - отчёт владельцу, если связь не удалась (или удалась после отказа)
        // отказ уже ушёл ранним отчётом - второй не шлём; видео после него - «восстановилось», шлём
        if (attempt != null && !(attempt.early && attempt.isFailure)) try { ConnectIssues.onAttempt(ctx, attempt) } catch (_: Exception) { }
        try {
            val text = text(ctx, trip)
            save(ctx, text)
            saveJson(ctx, trip)
            if (!log.active) saveOpen(ctx)      // рейс закрыт - снимок на диске больше не нужен
            WLog.ev("trip", "summary", *TripLog.summaryKv(trip).toTypedArray())
            notify(ctx, headline(ctx, trip), text)
            AppLog.i("ملخص الرحلة: trip-summary sessions=${trip.sessions} drops=${trip.drops.size} durS=${trip.durationMs / 1000}", true)
        } catch (e: Exception) {
            AppLog.i("ملخص الرحلة: не показан (${e.javaClass.simpleName})", true)
        }
    }

    /** Последние сводки, новые первыми. */
    fun recent(ctx: Context): List<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_LIST, "")!!.split(SEP).filter { it.isNotBlank() }

    private fun save(ctx: Context, text: String) {
        val list = (listOf(text) + recent(ctx)).take(KEEP)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_LIST, list.joinToString(SEP)).apply()
    }

    /** Поля последних сводок (новые первыми), до [KEEP]. */
    fun recentFields(ctx: Context): List<Map<String, Long>> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_JSON, null) ?: return emptyList()
        return try {
            val a = org.json.JSONArray(raw)
            (0 until a.length()).map { i -> a.getJSONObject(i).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }
        } catch (_: Exception) { emptyList() }
    }

    private fun saveJson(ctx: Context, t: TripLog.Trip) {
        val o = org.json.JSONObject()
        for ((k, v) in TripLog.summaryKv(t)) o.put(k, (v as Number).toLong())
        o.put("startMs", t.startMs)
        val a = org.json.JSONArray().put(o)
        for (m in recentFields(ctx).take(KEEP - 1)) a.put(org.json.JSONObject(m as Map<*, *>))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_JSON, a.toString()).apply()
    }

    /** Короткая строка для заголовка уведомления. */
    fun headline(ctx: Context, t: TripLog.Trip): String = when {
        t.firstLinkMs == null -> ctx.getString(R.string.trip_head_none)
        t.drops.isEmpty() -> ctx.getString(R.string.trip_head_ok, dur(ctx, t.durationMs))
        else -> ctx.getString(R.string.trip_head_drops, dur(ctx, t.durationMs), t.drops.size)
    }

    /** Полная сводка (её же отправляет «مشاركة»). */
    fun text(ctx: Context, t: TripLog.Trip): String {
        val hm = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val h = SimpleDateFormat("HH:mm", Locale.US)
        return buildString {
            appendLine(ctx.getString(R.string.trip_when, hm.format(Date(t.startMs)), h.format(Date(t.endMs)), dur(ctx, t.durationMs)))
            val first = t.firstLinkMs
            if (first == null) appendLine(ctx.getString(R.string.trip_no_link))
            else {
                appendLine(ctx.getString(R.string.trip_first_link, dur(ctx, first)))
                appendLine(ctx.getString(R.string.trip_connected, connectedPercent(t)))
                if (!t.video) appendLine(ctx.getString(R.string.trip_no_video))
            }
            if (t.drops.isEmpty()) {
                if (first != null) appendLine(ctx.getString(R.string.trip_no_drops))
            } else {
                appendLine(ctx.getString(R.string.trip_drops, t.drops.size))
                for (d in t.drops) appendLine(ctx.getString(R.string.trip_drop_line, h.format(Date(d.atMs)),
                    d.gapMs?.let { dur(ctx, it) } ?: "—", cause(ctx, d.cause)))
            }
            // 06 R2: мусхаф в рейсе (только если открывался) и потеря рейса из-за смерти процесса
            val open = t.f("mushaf.open") ?: 0
            if (open > 0) {
                appendLine(ctx.getString(R.string.trip_mushaf, open.toInt(), dur(ctx, (t.f("mushaf.splitMs") ?: 0) + (t.f("mushaf.fullMs") ?: 0))))
                val peeks = (t.f("mushaf.peek") ?: 0).toInt()
                if (peeks > 0) appendLine(ctx.getString(R.string.trip_mushaf_peek, peeks, (t.f("mushaf.return.car") ?: 0).toInt() +
                    (t.f("mushaf.return.gps") ?: 0).toInt() + (t.f("mushaf.return.none") ?: 0).toInt()))
            }
            if ((t.f("procDeaths") ?: 0) > 0) appendLine(ctx.getString(R.string.trip_proc_death))
        }.trimEnd()
    }

    /** Доля времени на связи после первой связи (без ожидания в начале). Чистая. */
    fun connectedPercent(t: TripLog.Trip): Int {
        val span = t.durationMs - (t.firstLinkMs ?: return 0)
        return if (span <= 0) 100 else ((t.connectedMs * 100 + span / 2) / span).toInt().coerceIn(0, 100)
    }

    private fun dur(ctx: Context, ms: Long): String {
        val s = (ms + 500) / 1000
        return if (s < 60) ctx.getString(R.string.trip_sec, s) else ctx.getString(R.string.trip_min, (s + 30) / 60)
    }

    private fun cause(ctx: Context, c: TripLog.Cause) = ctx.getString(when (c) {
        TripLog.Cause.NETWORK -> R.string.trip_cause_network
        TripLog.Cause.CABLE -> R.string.trip_cause_cable
        TripLog.Cause.STOPPED -> R.string.trip_cause_stopped
        TripLog.Cause.OTHER -> R.string.trip_cause_other
    })

    fun shareIntent(ctx: Context, text: String): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, ctx.getString(R.string.trip_title)),
        ctx.getString(R.string.trip_share),
    )

    private fun notify(ctx: Context, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.trip_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(ctx, NOTIF_ID, Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_SUPPORT, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val share = PendingIntent.getActivity(ctx, NOTIF_ID + 1, shareIntent(ctx, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull().orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, ctx.getString(R.string.trip_share), share).build())
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (_: SecurityException) { }    // уведомления запрещены
    }
}
