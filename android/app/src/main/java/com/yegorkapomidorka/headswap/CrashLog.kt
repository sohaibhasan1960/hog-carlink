package com.yegorkapomidorka.headswap

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Почему умер процесс. Java-краш пишется в лог перехватчиком до передачи системному обработчику.
 * Нативный краш, ANR, kill по памяти перехватить нельзя: на следующем старте (SDK 30+) читаем
 * ApplicationExitInfo и пишем в новый лог все смерти, которых ещё не видели.
 */
object CrashLog {
    private const val PREFS = "crashlog"
    private const val KEY_SEEN = "exit_seen_ts"
    private const val TRACE_MAX = 64 * 1024
    private const val STRINGS_MAX = 120

    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                AppLog.e("CRASH !!!!!! необработанное исключение в потоке '${t.name}'", e)
                AppLog.detail(sw.toString().prependIndent("    "))
                com.yegorkapomidorka.headswap.support.AutoReport.markPending(ctx, "CRASH ${e.javaClass.name}: ${e.message} (поток ${t.name})", AppLog.file)
            } catch (_: Throwable) {
            }
            AppLog.flushNow()      // HOG: буфер лога на диск до смерти процесса
            prev?.uncaughtException(t, e)
        }
        // HOG: binder-вызов истории завершений и чтение трейса ANR (до 64 КБ) - в фоне, не на главной нити при открытии
        // приложения (ревью 2026-12-03, п.90). Отчёт о прошлом сбое, помеченный здесь, спросит/уйдёт при следующем показе.
        val app = ctx.applicationContext ?: ctx
        Thread({
            try {
                logExitReasons(app)
            } catch (e: Exception) {
                AppLog.e("CRASH причины прошлых завершений не прочитаны", e)
            }
        }, "exit-reasons").apply { isDaemon = true }.start()
    }

    private fun logExitReasons(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getLong(KEY_SEEN, 0L)
        val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
            .filter { it.timestamp > seen }
            .sortedBy { it.timestamp }
        if (list.isEmpty()) return
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        for (x in list) {
            val bad = x.reason in setOf(
                ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_ANR,
                ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_SIGNALED,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            )
            val line = "EXIT прошлое завершение ${fmt.format(Date(x.timestamp))}: ${reasonName(x.reason)} " +
                "status=${x.status} pid=${x.pid} процесс=${x.processName} важность=${x.importance} " +
                "pss=${x.pss / 1024} МБ rss=${x.rss / 1024} МБ в_рейсе=${tripFlag(x.processStateSummary)} описание=${x.description}"
            if (bad) AppLog.e("$line !!!!!!") else AppLog.i(line)
            // HOG CarLink: в автоотчёт - только настоящие сбои; Java-краш уже помечен перехватчиком
            val trace = if (x.reason == ApplicationExitInfo.REASON_ANR || x.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                dumpTrace(x)
            } else null
            if (shouldReport(x.reason, x.importance)) {
                // HOG: начало трейса (у ANR сверху - главная нить) прямо в причину: сам трейс пишется в новый журнал, а в
                // отчёт уходил прошлый - самое важное не доходило (ревью 2026-12-03, п.73)
                val head = trace?.take(REPORT_TRACE_CHARS)?.let { "\n--- трейс (начало) ---\n$it" } ?: ""
                com.yegorkapomidorka.headswap.support.AutoReport.markPending(ctx,
                    "EXIT ${reasonName(x.reason)} ${fmt.format(Date(x.timestamp))}: ${x.description}$head", previousLog(ctx))
            }
        }
        prefs.edit().putLong(KEY_SEEN, list.last().timestamp).apply()
    }

    /** ANR - текстовый дамп потоков; нативный краш - tombstone в protobuf (SDK 31+), из него берём печатные строки. */
    @TargetApi(30)
    private fun dumpTrace(x: ApplicationExitInfo): String? {
        val bytes = try {
            x.traceInputStream?.use { s ->
                val buf = ByteArray(TRACE_MAX)
                var n = 0
                while (n < buf.size) {
                    val r = s.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        } catch (e: Exception) {
            AppLog.e("EXIT трейс не прочитан", e)
            null
        } ?: run {
            AppLog.i("EXIT трейса нет")
            return null
        }
        val text = if (x.reason == ApplicationExitInfo.REASON_ANR) {
            String(bytes, Charsets.UTF_8)
        } else {
            printableStrings(bytes).take(STRINGS_MAX).joinToString("\n")
        }
        AppLog.i("EXIT трейс (${bytes.size} Б${if (bytes.size >= TRACE_MAX) ", обрезан" else ""}):")
        AppLog.detail(text.prependIndent("    "))
        return text
    }

    /** HOG: сколько начала трейса ANR/нативного сбоя кладём в причину автоотчёта. */
    private const val REPORT_TRACE_CHARS = 3_000

    private val REPORT_REASONS = setOf(
        ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
    )

    /**
     * HOG: в автоотчёт - настоящие сбои, а также убийство за нехватку памяти, если процесс в тот момент работал как
     * служба переднего плана (мост в машине): иначе такие обрывы в поездке видны только в журнале (ревью 2026-12-03, п.89).
     */
    fun shouldReport(reason: Int, importance: Int): Boolean =
        reason in REPORT_REASONS ||
            (reason == ApplicationExitInfo.REASON_LOW_MEMORY && importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)

    /** Журнал прошлого запуска: второй по новизне (первый - только что открытый). */
    private fun previousLog(ctx: Context): java.io.File? =
        com.yegorkapomidorka.headswap.ui.LogShare.logFiles(ctx).firstOrNull { it != AppLog.file }

    private fun printableStrings(b: ByteArray): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (v in b) {
            val c = v.toInt() and 0xFF
            if (c in 0x20..0x7E) {
                cur.append(c.toChar())
            } else {
                if (cur.length >= 6) out.add(cur.toString())
                cur.setLength(0)
            }
        }
        if (cur.length >= 6) out.add(cur.toString())
        return out
    }

    /**
     * HOG 09 R1(ج)/R11: метка «процесс умер внутри рейса» в ApplicationExitInfo (setProcessStateSummary, до 128 байт,
     * только для анализа). Ставит [com.yegorkapomidorka.headswap.support.TripRecorder] при каждом сохранении рейса на
     * диск; только 0/1, без времени и мест. Читается здесь в строку EXIT журнала; при отправке AutoReport.redact её вырезает.
     */
    fun markTrip(ctx: Context, open: Boolean) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            ctx.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(tripMarker(open))
        } catch (_: Exception) {
        }
    }

    /** Байты метки рейса. Чистая. */
    fun tripMarker(open: Boolean): ByteArray = (if (open) "hogtrip=1" else "hogtrip=0").toByteArray(Charsets.US_ASCII)

    /** Метка рейса из записи о завершении: "1", "0" или "-" (метки нет: старая версия или процесс без рейса). Чистая. */
    fun tripFlag(summary: ByteArray?): String = when (summary?.toString(Charsets.US_ASCII)) {
        "hogtrip=1" -> "1"
        "hogtrip=0" -> "0"
        else -> "-"
    }

    /**
     * HOG 09 R11: умеет ли система отличать убийство по памяти (LOW_MEMORY) от прочих сигналов. false - на этом
     * телефоне такие смерти приходят как SIGNALED. null - API < 30. В `device.txt` не пишется: это новые данные в
     * отчётах, решение за владельцем (G10, решение менеджера Y1).
     */
    fun lowMemoryKillReportSupported(): Boolean? =
        if (Build.VERSION.SDK_INT >= 30) try { ActivityManager.isLowMemoryKillReportSupported() } catch (_: Exception) { null } else null

    /** Имя причины ApplicationExitInfo.REASON_*. Числа 14-16 - API 34 (компилируются как константы). Чистая. */
    fun reasonName(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH (Java)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        14 -> "FREEZER"                 // REASON_FREEZER (API 34)
        15 -> "PACKAGE_STATE_CHANGE"    // REASON_PACKAGE_STATE_CHANGE (API 34)
        16 -> "PACKAGE_UPDATED"         // REASON_PACKAGE_UPDATED (API 34)
        else -> "reason=$r"
    }
}
