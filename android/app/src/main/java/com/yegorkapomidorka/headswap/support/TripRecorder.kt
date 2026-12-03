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
 * Ограничение: если процесс убит посреди рейса, этот рейс теряется (рейс не сохраняется на диск).
 */
object TripRecorder {
    private const val PREFS = "trip_summaries"
    private const val K_LIST = "list"
    /** Между сводками: в самих сводках пустых строк нет (управляющие символы в XML настроек ненадёжны). */
    private const val SEP = "\n\n\n"
    const val KEEP = 10
    private const val CHANNEL = "trip_summary"
    private const val NOTIF_ID = 7320

    private val log = TripLog()
    @Volatile private var app: Context? = null
    /** Запись и уведомление - не на нити журнала (часто главной или сетевой). */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "trip-summary").apply { isDaemon = true } }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Рейс закрывается тишиной и без новых строк WL (Стоп, конец ожидания без автовыключения). */
    private val idleCheck = Runnable { log.idle(System.currentTimeMillis())?.let { t -> worker.execute { publish(t) } } }

    fun install(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        WLog.tap = { line -> onLine(line) }
    }

    private fun onLine(line: String) {
        val trip = try { log.feed(line, System.currentTimeMillis()) } catch (e: Exception) {
            AppLog.i("ملخص الرحلة: строка не разобрана (${e.javaClass.simpleName})")
            null
        }
        if (log.active) {
            main.removeCallbacks(idleCheck)
            main.postDelayed(idleCheck, TripLog.IDLE_END_MS + 1_000)
        }
        if (trip != null) worker.execute { publish(trip) }
    }

    private fun publish(trip: TripLog.Trip) {
        val ctx = app ?: return
        try {
            val text = text(ctx, trip)
            save(ctx, text)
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
