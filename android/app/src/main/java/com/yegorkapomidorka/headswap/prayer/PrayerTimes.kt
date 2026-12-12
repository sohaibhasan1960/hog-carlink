package com.yegorkapomidorka.headswap.prayer

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * HOG CarLink (ADR 0048): откуда берутся времена дня.
 *  1. Таблица Министерства вакфов Иордании для региона телефона (сохранена [OfficialStore], сверена [PrayerReconcile]).
 *  2. Нет таблицы на эту дату (нет сети, не Иордания, день отброшен) - расчёт на телефоне: метод 23 aladhan
 *     (Фаджр 18°, Иша 18°, Аср шафиитский, Магриб = закат + 5) и только в Аммане поправки восход −7, Магриб = закат + 7.
 * Поправки пользователя («как в мечети рядом») ложатся поверх обоих источников.
 */
object PrayerTimes {
    enum class Source { OFFICIAL, CALCULATED }

    data class Resolved(val times: DayTimes, val source: Source, val region: Int?)

    /** Поправки запасного расчёта для Аммана, мин по [Prayer]: восход −7, Магриб +2 к методу (закат + 5 -> закат + 7). */
    val AMMAN_FALLBACK = intArrayOf(0, -7, 0, 0, 2, 0)

    /** Поправки запасного расчёта для места: только метод Иордании и только в Аммане; иначе нули (разница пишется в лог). */
    fun fallbackAdjust(lat: Double, lon: Double, method: CalcMethod): IntArray =
        if (method == CalcMethod.JORDAN && AwqafRegions.isAmman(lat, lon)) AMMAN_FALLBACK.copyOf() else IntArray(6)

    /** Запасной расчёт без поправок пользователя - он же эталон сверки с таблицей. */
    fun fallback(date: LocalDate, lat: Double, lon: Double, method: CalcMethod, madhab: Madhab): DayTimes? =
        PrayerCalc.day(date, lat, lon, method, madhab, fallbackAdjust(lat, lon, method))

    /** Таблица министерства применима: Иордания, метод Иордании и шафиитский Аср (как в таблице), регион известен. */
    fun officialRegion(country: String?, lat: Double, lon: Double, method: CalcMethod, madhab: Madhab): Int? =
        if (country.equals("JO", ignoreCase = true) && method == CalcMethod.JORDAN && madhab == Madhab.SHAFI)
            AwqafRegions.regionFor(lat, lon) else null

    /**
     * По каждому намазу: ручная поправка, если задана, иначе встроенная. [userSet] - пользователь сам выбрал значение
     * (в том числе 0: так он отменяет встроенную поправку Аммана). Без [userSet] заданной считается только не-0.
     */
    fun combine(builtIn: IntArray, user: IntArray, userSet: BooleanArray? = null): IntArray =
        IntArray(6) { i ->
            val u = user.getOrElse(i) { 0 }
            val set = userSet?.getOrElse(i) { false } ?: (u != 0)
            if (set) u else builtIn[i]
        }

    /** Нажатие «OK» в окне поправки - выбор, только если значение изменено против показанного (решение Y2). Чистая. */
    fun isAdjustChange(shown: Int, picked: Int): Boolean = picked != shown

    /** Поправка задана: выбрана в окне с G10 ([flag]) или не 0 (старые версии). Чистая. */
    fun adjustChosen(flag: Boolean, value: Int): Boolean = flag || value != 0

    /** Времена дня: официальные, если есть сохранённый день региона, иначе запасной расчёт; плюс [user] минут. */
    fun resolve(
        date: LocalDate, lat: Double, lon: Double, country: String?, method: CalcMethod, madhab: Madhab,
        user: IntArray, userSet: BooleanArray? = null, official: (Int, LocalDate) -> AwqafTable.Day?,
    ): Resolved? {
        val region = officialRegion(country, lat, lon, method, madhab)
        val day = region?.let { official(it, date) }
        if (day != null) {
            // HOG (ревью F1, решение менеджера): ручные поправки - только к расчёту. Таблица министерства уже совпадает
            // с мечетями; поправка «как в мечети» поверх неё сдвинула бы время дважды. Поправки не стираются и снова
            // действуют, если источником станет расчёт.
            return Resolved(DayTimes(date, day.millis()), Source.OFFICIAL, region)
        }
        // HOG (решение менеджера, ифтар): своя поправка пользователя по намазу заменяет встроенную поправку Аммана,
        // а не складывается с ней (Магриб +2 у пользователя = +2 к расчёту, не +4)
        val adj = combine(fallbackAdjust(lat, lon, method), user, userSet)
        val calc = PrayerCalc.day(date, lat, lon, method, madhab, adj) ?: return null
        return Resolved(calc, Source.CALCULATED, region)
    }
}

/**
 * HOG CarLink (ADR 0048): сохранённые дни таблицы министерства - файл JSON на телефоне, по региону и дате, со временем
 * загрузки и источником. Хранится не больше [KEEP_DAYS] дней назад. Читается часто (индикатор, будильники) - держим в памяти.
 */
class OfficialStore(private val file: File) {
    data class Entry(val day: AwqafTable.Day, val fetchedAt: Long)

    private var cache: MutableMap<Int, MutableMap<LocalDate, Entry>>? = null

    @Synchronized
    fun get(region: Int, date: LocalDate): Entry? = load()[region]?.get(date)

    @Synchronized
    fun days(region: Int): Int = load()[region]?.size ?: 0

    /** Добавить сверенные дни региона и вычистить старые (старше [today] − [KEEP_DAYS]). */
    @Synchronized
    fun put(region: Int, days: List<AwqafTable.Day>, fetchedAt: Long, today: LocalDate) {
        val all = load()
        val m = all.getOrPut(region) { HashMap() }
        for (d in days) m[d.date] = Entry(d, fetchedAt)
        val oldest = today.minusDays(KEEP_DAYS)
        for (r in all.values) r.keys.removeAll { it < oldest }
        save(all)
    }

    private fun load(): MutableMap<Int, MutableMap<LocalDate, Entry>> {
        cache?.let { return it }
        val out = HashMap<Int, MutableMap<LocalDate, Entry>>()
        try {
            if (file.isFile) {
                val root = JSONObject(file.readText())
                val regions = root.optJSONObject("regions") ?: JSONObject()
                for (rk in regions.keys()) {
                    val region = rk.toIntOrNull() ?: continue
                    val days = regions.getJSONObject(rk)
                    val m = HashMap<LocalDate, Entry>()
                    for (dk in days.keys()) {
                        val o = days.getJSONObject(dk)
                        val arr = o.getJSONArray("m")
                        if (arr.length() != 6) continue
                        val date = LocalDate.parse(dk)
                        m[date] = Entry(AwqafTable.Day(date, IntArray(6) { arr.getInt(it) }), o.optLong("at"))
                    }
                    out[region] = m
                }
            }
        } catch (_: Exception) {
            // испорченный файл - как пустой: следующая загрузка перепишет
        }
        cache = out
        return out
    }

    private fun save(all: Map<Int, Map<LocalDate, Entry>>) {
        val regions = JSONObject()
        for ((r, days) in all) {
            val o = JSONObject()
            for ((d, e) in days) {
                o.put(d.toString(), JSONObject().put("m", JSONArray(e.day.minutes.toList())).put("at", e.fetchedAt).put("source", SOURCE))
            }
            regions.put(r.toString(), o)
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().put("v", 1).put("regions", regions).toString())
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
        cache = all.mapValues { it.value.toMutableMap() }.toMutableMap()
    }

    companion object {
        const val KEEP_DAYS = 60L
        const val SOURCE = "official_table"
        const val FILE = "prayer_official.json"

        @Volatile private var shared: OfficialStore? = null

        /** Один экземпляр на процесс (кэш в памяти общий для будильников, экрана и вкладки машины). */
        @Synchronized
        fun get(ctx: android.content.Context): OfficialStore =
            shared ?: OfficialStore(File(ctx.applicationContext.filesDir, FILE)).also { shared = it }
    }
}
