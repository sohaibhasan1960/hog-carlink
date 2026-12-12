package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Источник времён (ADR 0048): таблица министерства, запасной расчёт с поправками Аммана, сверка и хранение. */
class PrayerTimesTest {
    private val amman = 31.9539 to 35.9106
    private val aqaba = 29.53 to 35.01
    private val date = LocalDate.of(2030, 1, 3)
    private val zone = ZoneId.of("Asia/Amman")

    private fun minutesOf(ms: LongArray, d: LocalDate) = IntArray(6) { i ->
        val t = Instant.ofEpochMilli(ms[i]).atZone(zone)
        ((t.toLocalDate().toEpochDay() - d.toEpochDay()) * 1440 + t.hour * 60 + t.minute).toInt()
    }

    /** Синтетический «официальный» день: запасной расчёт Аммана со сдвигом [shift] минут. */
    private fun officialNearCalc(shift: IntArray = IntArray(6)): AwqafTable.Day {
        val calc = PrayerTimes.fallback(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val m = minutesOf(calc.millis, date)
        return AwqafTable.Day(date, IntArray(6) { m[it] + shift[it] })
    }

    @Test fun ammanFallbackOffsets() {
        val plain = PrayerCalc.day(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val fb = PrayerTimes.fallback(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val d = IntArray(6) { ((fb.millis[it] - plain.millis[it]) / 60_000).toInt() }
        assertArrayEquals(intArrayOf(0, -7, 0, 0, 2, 0), d)
    }

    /** Решение менеджера (ифтар): ручной Магриб +2 в Аммане без таблицы - всего +2 к расчёту, не +4. */
    @Test fun userOffsetReplacesAmmanBuiltIn() {
        val plain = PrayerCalc.day(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val r = PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.SHAFI,
            intArrayOf(0, 0, 0, 0, 2, 0)) { _, _ -> null }!!
        assertEquals(PrayerTimes.Source.CALCULATED, r.source)
        val d = IntArray(6) { ((r.times.millis[it] - plain.millis[it]) / 60_000).toInt() }
        assertArrayEquals(intArrayOf(0, -7, 0, 0, 2, 0), d)
        // ручной восход -3 заменяет встроенный -7; остальные встроенные остаются
        assertArrayEquals(intArrayOf(0, -3, 0, 0, 2, 0), PrayerTimes.combine(intArrayOf(0, -7, 0, 0, 2, 0), intArrayOf(0, -3, 0, 0, 0, 0)))
        // не Амман - встроенных нет, ручная как есть
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 2, 0), PrayerTimes.combine(IntArray(6), intArrayOf(0, 0, 0, 0, 2, 0)))
    }

    // ревью G3: явно выбранный 0 отменяет встроенную поправку Аммана; не тронутый - оставляет её
    @Test fun explicitZeroCancelsAmmanBuiltIn() {
        val builtIn = intArrayOf(0, -7, 0, 0, 2, 0)
        val none = BooleanArray(6)
        assertArrayEquals(builtIn, PrayerTimes.combine(builtIn, IntArray(6), none))
        val maghribZero = BooleanArray(6).also { it[4] = true }
        assertArrayEquals(intArrayOf(0, -7, 0, 0, 0, 0), PrayerTimes.combine(builtIn, IntArray(6), maghribZero))
        val maghribThree = BooleanArray(6).also { it[4] = true }
        assertArrayEquals(intArrayOf(0, -7, 0, 0, 3, 0), PrayerTimes.combine(builtIn, intArrayOf(0, 0, 0, 0, 3, 0), maghribThree))
        // через resolve: Магриб явный 0 = чистый метод 23 (закат + 5)
        val plain = PrayerCalc.day(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val r = PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.SHAFI,
            IntArray(6), maghribZero) { _, _ -> null }!!
        val d = IntArray(6) { ((r.times.millis[it] - plain.millis[it]) / 60_000).toInt() }
        assertArrayEquals(intArrayOf(0, -7, 0, 0, 0, 0), d)
    }

    // ноль из прежних версий (ключ есть, метки нет) встроенную поправку не отменяет; новый явный ноль - отменяет
    @Test fun legacyZeroKeepsBuiltIn() {
        assertEquals(false, PrayerTimes.adjustChosen(false, 0))
        assertEquals(true, PrayerTimes.adjustChosen(true, 0))
        assertEquals(true, PrayerTimes.adjustChosen(false, 2))
    }

    // Y2: «موافق» на показанном 0 - не выбор; 2 -> 0 - выбор
    @Test fun okWithoutChangeIsNotAChoice() {
        assertEquals(false, PrayerTimes.isAdjustChange(0, 0))
        assertEquals(true, PrayerTimes.isAdjustChange(2, 0))
        assertEquals(true, PrayerTimes.isAdjustChange(0, -3))
    }

    @Test fun otherCitiesNoOffset() {
        assertArrayEquals(IntArray(6), PrayerTimes.fallbackAdjust(aqaba.first, aqaba.second, CalcMethod.JORDAN))
        // Зарка - регион 1 таблицы, но не Амман для поправок
        assertArrayEquals(IntArray(6), PrayerTimes.fallbackAdjust(32.07, 36.09, CalcMethod.JORDAN))
        // Амман, но выбран другой метод - без поправок
        assertArrayEquals(IntArray(6), PrayerTimes.fallbackAdjust(amman.first, amman.second, CalcMethod.MWL))
    }

    /** Ревью F1: ручные поправки - только к расчёту; у таблицы министерства их нет, сохранённые снова действуют при расчёте. */
    @Test fun officialUsedWhenStoredWithoutUserAdjust() {
        val off = officialNearCalc(intArrayOf(0, 1, 0, -1, 1, 0))
        val user = intArrayOf(0, 0, 0, 0, 3, 0)
        val r = PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.SHAFI, user) { reg, d ->
            if (reg == 1 && d == date) off else null
        }!!
        assertEquals(PrayerTimes.Source.OFFICIAL, r.source)
        assertEquals(1, r.region)
        val got = minutesOf(r.times.millis, date)
        assertArrayEquals(off.minutes, got)
        // тот же пользователь, таблицы нет - расчёт с его поправкой (Магриб +3 вместо встроенных +2)
        val calc = PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.SHAFI, user) { _, _ -> null }!!
        assertEquals(PrayerTimes.Source.CALCULATED, calc.source)
        val plain = PrayerCalc.day(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val adj = PrayerTimes.combine(PrayerTimes.AMMAN_FALLBACK, user)
        assertArrayEquals(IntArray(6) { minutesOf(plain.millis, date)[it] + adj[it] }, minutesOf(calc.times.millis, date))
    }

    @Test fun calculatedWhenNoTableOrNotApplicable() {
        val off = officialNearCalc()
        val any: (Int, LocalDate) -> AwqafTable.Day? = { _, _ -> off }
        // нет дня в хранилище
        assertEquals(PrayerTimes.Source.CALCULATED,
            PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.SHAFI, IntArray(6)) { _, _ -> null }!!.source)
        // ханафитский Аср выбран вручную - таблица (шафиитская) не подходит
        assertEquals(PrayerTimes.Source.CALCULATED,
            PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.HANAFI, IntArray(6), official = any)!!.source)
        // Палестина: метод тот же, таблица Иордании - нет
        assertNull(PrayerTimes.officialRegion("PS", 31.78, 35.23, CalcMethod.JORDAN, Madhab.SHAFI))
        // Эр-Рияд
        assertNull(PrayerTimes.officialRegion("SA", 24.71, 46.67, CalcMethod.MAKKAH, Madhab.SHAFI))
    }

    @Test fun reconcileOkWarnRejectOrder() {
        val calc = PrayerTimes.fallback(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!.millis
        fun shifted(vararg s: Int) = LongArray(6) { calc[it] + s[it] * 60_000L }
        assertEquals(PrayerReconcile.Verdict.OK, PrayerReconcile.check(shifted(0, 1, 0, -1, 2, 0), calc).verdict)
        val w = PrayerReconcile.check(shifted(0, -3, 0, 0, 0, 0), calc)
        assertEquals(PrayerReconcile.Verdict.WARN, w.verdict)
        assertEquals("0,-3,0,0,0,0", PrayerReconcile.diffs(w))
        // ровно 5 - ещё не отказ (порог «больше ±5»)
        assertEquals(PrayerReconcile.Verdict.WARN, PrayerReconcile.check(shifted(0, 0, 0, 0, 5, 0), calc).verdict)
        assertEquals(PrayerReconcile.Verdict.REJECT, PrayerReconcile.check(shifted(0, 0, 0, 0, 6, 0), calc).verdict)
        assertEquals(PrayerReconcile.Verdict.REJECT, PrayerReconcile.check(shifted(-6, 0, 0, 0, 0, 0), calc).verdict)
        // Ирбид (синтетика): восход таблицы на 6 мин раньше - день принят с предупреждением, восход таблицы остаётся
        val irbid = PrayerReconcile.check(shifted(0, -6, 0, 0, 0, 0), calc)
        assertEquals(PrayerReconcile.Verdict.WARN, irbid.verdict)
        assertEquals("warn:sunrise", irbid.why)
        // восход: до 15 мин - предупреждение, дальше - отказ (ревью N3)
        assertEquals(PrayerReconcile.Verdict.WARN, PrayerReconcile.check(shifted(0, -15, 0, 0, 0, 0), calc).verdict)
        assertEquals("far:sunrise", PrayerReconcile.check(shifted(0, -16, 0, 0, 0, 0), calc).why)
        assertEquals(PrayerReconcile.Verdict.REJECT, PrayerReconcile.check(shifted(0, 20, 0, 0, 0, 0), calc).verdict)
        // пять намазов - по-прежнему отказ
        assertEquals(PrayerReconcile.Verdict.REJECT, PrayerReconcile.check(shifted(0, -6, 0, 0, 0, 6), calc).verdict)
        val broken = calc.copyOf().also { it[0] = it[1] + 60_000 }
        assertEquals("order", PrayerReconcile.check(broken, calc).why)
    }

    /** Восход таблицы Аммана (−7) против расчёта без поправок - только предупреждение (восход не намаз). */
    @Test fun ammanTableAgainstPlainCalcOnlyWarns() {
        val plain = PrayerCalc.day(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!.millis
        val fb = PrayerTimes.fallback(date, amman.first, amman.second, CalcMethod.JORDAN, Madhab.SHAFI)!!.millis
        val r = PrayerReconcile.check(fb, plain)
        assertEquals(PrayerReconcile.Verdict.WARN, r.verdict)
        assertEquals("warn:sunrise", r.why)
        assertEquals(PrayerReconcile.Verdict.OK, PrayerReconcile.check(fb, fb).verdict)
    }

    /** Золотой тест: сохранённая таблица читается обратно и даёт те же времена (и старше 60 дней вычищается). */
    @Test fun storeRoundTripAndPrune() {
        val dir = Files.createTempDirectory("hog-prayer").toFile()
        try {
            val f = File(dir, OfficialStore.FILE)
            val off = officialNearCalc(intArrayOf(0, 1, 0, 0, -1, 0))
            val old = AwqafTable.Day(date.minusDays(90), off.minutes)
            OfficialStore(f).put(1, listOf(off, old), 1234L, date)
            val again = OfficialStore(f)       // новый экземпляр - чтение с диска
            val e = again.get(1, date)
            assertNotNull(e)
            assertArrayEquals(off.minutes, e!!.day.minutes)
            assertEquals(1234L, e.fetchedAt)
            assertNull("старше 60 дней", again.get(1, date.minusDays(90)))
            val r = PrayerTimes.resolve(date, amman.first, amman.second, "JO", CalcMethod.JORDAN, Madhab.SHAFI, IntArray(6)) { reg, d ->
                again.get(reg, d)?.day
            }!!
            assertEquals(PrayerTimes.Source.OFFICIAL, r.source)
            assertArrayEquals(off.minutes, minutesOf(r.times.millis, date))
            // испорченный файл - как пустой
            f.writeText("{not json")
            assertNull(OfficialStore(f).get(1, date))
        } finally {
            dir.deleteRecursively()
        }
    }
}
