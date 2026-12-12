package com.yegorkapomidorka.headswap.prayer

/**
 * HOG CarLink (ADR 0048): сверка дня из таблицы министерства с расчётом на телефоне. Без Android, под тест.
 *  - разница по каждому времени в минутах (официальное минус расчёт);
 *  - больше [WARN_MIN] - предупреждение в лог;
 *  - больше [REJECT_MIN] по одному из пяти намазов или нарушен порядок - день отбрасывается, остаётся расчёт;
 *  - восход (не намаз) до [SUNRISE_CAP_MIN] мин - только предупреждение, день и восход таблицы остаются; дальше - отказ
 *    (решение менеджера 2026-12-12: в Ирбиде восход таблицы на 5–6 мин раньше расчёта, ADR 0048).
 * Расчёт для сверки - запасной ([PrayerTimes.fallback]): метод 23 aladhan и поправки Аммана, без поправок пользователя.
 */
object PrayerReconcile {
    const val WARN_MIN = 2
    const val REJECT_MIN = 5
    /** Восход: больше этого - тоже отказ (ревью N3, решение менеджера), меньше - только предупреждение. */
    const val SUNRISE_CAP_MIN = 15

    enum class Verdict { OK, WARN, REJECT }

    data class Result(val verdict: Verdict, val diffMin: IntArray, val why: String) {
        val maxAbs: Int get() = diffMin.maxOfOrNull { kotlin.math.abs(it) } ?: 0
        override fun equals(other: Any?) = other is Result && other.verdict == verdict && other.diffMin.contentEquals(diffMin) && other.why == why
        override fun hashCode() = verdict.hashCode() * 31 + diffMin.contentHashCode()
    }

    /** [official] и [calc] - эпоха в мс по [Prayer]. */
    fun check(official: LongArray, calc: LongArray): Result {
        val diff = IntArray(6) { i -> Math.round((official[i] - calc[i]) / 60_000.0).toInt() }
        if ((1 until 6).any { official[it] <= official[it - 1] }) return Result(Verdict.REJECT, diff, "order")
        val far = Prayer.values().filter { it != Prayer.SUNRISE && kotlin.math.abs(diff[it.ordinal]) > REJECT_MIN }
        if (kotlin.math.abs(diff[Prayer.SUNRISE.ordinal]) > SUNRISE_CAP_MIN) return Result(Verdict.REJECT, diff, "far:sunrise")
        if (far.isNotEmpty()) return Result(Verdict.REJECT, diff, "far:" + far.joinToString(",") { it.name.lowercase() })
        val warn = Prayer.values().filter { kotlin.math.abs(diff[it.ordinal]) > WARN_MIN }
        if (warn.isNotEmpty()) return Result(Verdict.WARN, diff, "warn:" + warn.joinToString(",") { it.name.lowercase() })
        return Result(Verdict.OK, diff, "ok")
    }

    /** «0,-1,0,1,2,0» для строки лога. */
    fun diffs(r: Result): String = r.diffMin.joinToString(",")
}
