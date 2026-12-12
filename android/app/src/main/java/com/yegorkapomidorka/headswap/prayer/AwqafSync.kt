package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.link.diag.WLog
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * HOG CarLink (ADR 0048): загрузка таблицы Министерства вакфов для региона телефона.
 *  - не чаще раза в 24 ч (+ случайная задержка до [JITTER_OK_MS]), при ошибке - повтор с удвоением паузы от 30 мин до 24 ч;
 *  - лёгкая нагрузка: страница + (поиск региона) + страницы пейджера (не больше [MAX_PAGES]), пауза между запросами;
 *  - запускается попутно (пересчёт будильников, экран намаза) в своей нити, без новых будильников и пробуждений;
 *  - каждый день сверяется с расчётом ([PrayerReconcile]), отброшенные дни не сохраняются; итог - строки `WL prayer`.
 * Разметка страницы может смениться - тогда дней нет, в лог уходит причина, остаётся расчёт.
 */
object AwqafSync {
    const val URL_PAGE = "https://awqaf.gov.jo/ar/Pages/PrayerTime"
    private const val PREFS = "prayer_awqaf"
    private const val K_NEXT = "next_at"
    private const val K_FAILS = "fails"
    private const val K_LAST_OK = "last_ok"
    /** Регион последней попытки: сменился (переезд) - загрузить сразу, не ждать суток (ревью N1). */
    private const val K_REGION = "region"
    const val DAY_MS = 24 * 60 * 60_000L
    const val JITTER_OK_MS = 2 * 60 * 60_000L
    const val BACKOFF_MIN_MS = 30 * 60_000L
    const val MAX_PAGES = 4
    private const val GAP_MS = 1_500L
    private const val TIMEOUT_MS = 20_000
    private val running = AtomicBoolean(false)

    // ---- политика (чистая, под тест) ----

    /** Следующая попытка после удачи: сутки плюс случайная задержка (не все телефоны в одну минуту). */
    fun nextAfterSuccess(now: Long, rnd: Random): Long = now + DAY_MS + rnd.nextLong(0, JITTER_OK_MS)

    /** После [fails] неудач подряд: 30 мин, 1 ч, 2 ч ... не больше суток; плюс до 10% случайно. */
    fun nextAfterFailure(now: Long, fails: Int, rnd: Random): Long {
        val shift = (fails - 1).coerceIn(0, 10)
        val base = (BACKOFF_MIN_MS shl shift).coerceAtMost(DAY_MS)
        return now + base + rnd.nextLong(0, base / 10 + 1)
    }

    /** Пора: срок наступил (или часы телефона ушли назад больше чем на двое суток - срок недостоверен). */
    fun due(now: Long, nextAt: Long): Boolean = now >= nextAt || nextAt - now > 2 * DAY_MS + JITTER_OK_MS

    /** С учётом региона: другой регион, чем при прошлой попытке, - пора сразу ([lastRegion] 0 - не было). */
    fun due(now: Long, nextAt: Long, region: Int, lastRegion: Int): Boolean =
        (lastRegion != 0 && region != lastRegion) || due(now, nextAt)

    /** Время последней удачной загрузки (для строки «صحة التنبيه» и шарика источника); 0 - не было. */
    fun lastOk(ctx: Context): Long = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_LAST_OK, 0L)

    // ---- запуск ----

    /** Попутный запуск: проверяет условия и срок, работа - в отдельной нити. [done] - пришли новые дни. */
    fun maybe(ctx: Context, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val prefs = PrayerPrefs(app)
        if (!prefs.enabled || !prefs.hasLocation) return
        val region = PrayerTimes.officialRegion(prefs.country, prefs.lat, prefs.lon, prefs.method, prefs.madhab) ?: return
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!due(now, sp.getLong(K_NEXT, 0L), region, sp.getInt(K_REGION, 0))) return
        if (!running.compareAndSet(false, true)) return
        sp.edit().putInt(K_REGION, region).apply()
        Thread({
            try {
                val got = run(app, region, prefs)
                val rnd = Random(System.nanoTime())
                val after = System.currentTimeMillis()
                if (got > 0) {
                    sp.edit().putLong(K_NEXT, nextAfterSuccess(after, rnd)).putInt(K_FAILS, 0).putLong(K_LAST_OK, after).apply()
                    done?.invoke()
                } else {
                    val fails = sp.getInt(K_FAILS, 0) + 1
                    sp.edit().putLong(K_NEXT, nextAfterFailure(after, fails, rnd)).putInt(K_FAILS, fails).apply()
                }
            } finally {
                running.set(false)
            }
        }, "awqaf-sync").start()
    }

    /** Загрузить, разобрать, сверить, сохранить. Возвращает число сохранённых дней; 0 - неудача. */
    private fun run(ctx: Context, region: Int, prefs: PrayerPrefs): Int {
        val pages = try {
            download(region)
        } catch (e: Exception) {
            // ответ не 200 при своём User-Agent: с UA телефона не повторяем (решение менеджера 2026-12-12) - остаётся расчёт
            if (e is HttpStatus) WLog.ev(TAG, UA_REJECT, "http" to e.code)
            WLog.ev(TAG, "awqaf-fail", "region" to region, "err" to e.javaClass.simpleName)
            AppLog.i("намаз: таблица министерства не загружена: ${e.javaClass.simpleName}: ${e.message}")
            return 0
        }
        val days = ArrayList<AwqafTable.Day>()
        val bad = ArrayList<String>()
        for (html in pages) {
            val p = AwqafTable.parse(html)
            days += p.days
            bad += p.bad
        }
        val today = LocalDate.now(AwqafTable.ZONE)
        val keep = ArrayList<AwqafTable.Day>()
        var warn = 0
        var rej = 0
        for (d in days.distinctBy { it.date }) {
            val calc = PrayerTimes.fallback(d.date, prefs.lat, prefs.lon, prefs.method, prefs.madhab)
            if (calc == null) { rej++; continue }
            val r = PrayerReconcile.check(d.millis(), calc.millis)
            when (r.verdict) {
                PrayerReconcile.Verdict.OK -> keep += d
                PrayerReconcile.Verdict.WARN -> { warn++; keep += d }
                PrayerReconcile.Verdict.REJECT -> rej++
            }
            // сверка за сутки: сегодняшний день всегда, остальные - только с расхождением
            if (d.date == today || r.verdict != PrayerReconcile.Verdict.OK) {
                WLog.ev(TAG, "awqaf-diff", "region" to region, "date" to d.date, "verdict" to r.verdict.name.lowercase(),
                    "diff" to PrayerReconcile.diffs(r), "why" to r.why)
            }
        }
        WLog.ev(TAG, "awqaf-fetch", "region" to region, "pages" to pages.size, "days" to days.size, "kept" to keep.size,
            "warn" to warn, "rej" to rej, "bad" to bad.size)
        // страница пришла (200), а таблицы в ней нет - возможно, отказ своему User-Agent; без повтора с UA телефона
        if (days.isEmpty()) WLog.ev(TAG, UA_REJECT, "http" to 200)
        if (keep.isEmpty()) return 0
        OfficialStore.get(ctx).put(region, keep, System.currentTimeMillis(), today)
        AppLog.i("намаз: таблица министерства: регион $region, дней ${keep.size} (отброшено $rej)")
        return keep.size
    }

    /**
     * Страницы таблицы региона (текущий месяц с сегодняшнего дня, по 10 строк). Регион 1 - вид по умолчанию,
     * без поиска. Даты поиска пустые: с датами сайт отвечает ошибкой (проверено 12.12.2026), без них - месяц от сегодня.
     */
    private fun download(region: Int): List<String> {
        val cookies = LinkedHashMap<String, String>()
        var html = request(URL_PAGE, null, cookies)
        if (region != 1) {
            Thread.sleep(GAP_MS)
            val f = AwqafTable.formFields(html)
            f[AwqafTable.CITY] = region.toString()
            f[AwqafTable.FROM] = ""
            f[AwqafTable.TO] = ""
            f[AwqafTable.SEARCH] = AwqafTable.SEARCH_LABEL
            f["__EVENTTARGET"] = ""
            f["__EVENTARGUMENT"] = ""
            html = request(URL_PAGE, f, cookies)
        }
        checkRegion(html, region, 1)
        val out = arrayListOf(html)
        var page = 2
        while (page <= MAX_PAGES && page in AwqafTable.pages(html)) {
            Thread.sleep(GAP_MS)
            val f = AwqafTable.formFields(html)
            f[AwqafTable.CITY] = region.toString()
            f["__EVENTTARGET"] = AwqafTable.GRID
            f["__EVENTARGUMENT"] = "Page\$$page"
            html = request(URL_PAGE, f, cookies)
            // HOG (ревью F2): сервер мог потерять состояние и вернуть вид по умолчанию (регион 1) - вся загрузка не в счёт
            checkRegion(html, region, page)
            out += html
            page++
        }
        return out
    }

    private fun request(url: String, form: Map<String, String>?, cookies: MutableMap<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.instanceFollowRedirects = false
            for ((k, v) in headers(url, form != null, cookies, AdhkarAudio.userAgent())) c.setRequestProperty(k, v)
            if (form != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                val body = form.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            c.headerFields["Set-Cookie"]?.forEach { h ->
                val kv = h.substringBefore(';')
                val k = kv.substringBefore('=').trim()
                if (k.isNotEmpty()) cookies[k] = kv.substringAfter('=', "").trim()
            }
            // переход на страницу ошибки сайта (302) - тоже неудача
            if (code != 200) throw HttpStatus(code)
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Страница [page] не того региона: строка `WL prayer awqaf region-mismatch` и отказ всей загрузки. */
    fun checkRegion(html: String, region: Int, page: Int) {
        val got = AwqafTable.selectedCity(html)
        if (got == region) return
        WLog.ev(TAG, REGION_MISMATCH, "want" to region, "got" to (got ?: "?"), "page" to page)
        throw RegionMismatch(region, got, page)
    }

    class RegionMismatch(val want: Int, val got: Int?, val page: Int) : IllegalStateException("region $got != $want, page $page")

    /** Событие лога: `WL prayer awqaf region-mismatch want=… got=… page=…`. */
    const val REGION_MISMATCH = "awqaf region-mismatch"

    /** Ответ сайта не 200 (в том числе переход на страницу ошибки). */
    class HttpStatus(val code: Int) : IllegalStateException("HTTP $code")

    /** Событие лога: `WL prayer awqaf ua-reject http=<код>` (200 - страница без таблицы). */
    const val UA_REJECT = "awqaf ua-reject"

    /**
     * Заголовки запроса (чистая, под тест). User-Agent свой - «HOG-CarLink/<версия>», без модели телефона
     * (решение менеджера 2026-12-12; по умолчанию Dalvik шлёт модель).
     */
    fun headers(url: String, post: Boolean, cookies: Map<String, String>, ua: String): Map<String, String> {
        val h = linkedMapOf("User-Agent" to ua, "Accept-Language" to "ar")
        if (cookies.isNotEmpty()) h["Cookie"] = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        if (post) {
            h["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
            h["Referer"] = url
            h["Origin"] = "https://awqaf.gov.jo"
        }
        return h
    }

    const val TAG = "prayer"
}
