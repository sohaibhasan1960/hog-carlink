package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId

/** HOG CarLink: настройки намаза, азана, икамы и азкаров. */
class PrayerPrefs(ctx: Context) {
    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("prayer", Context.MODE_PRIVATE)

    /** Главный выключатель: без него будильники не ставятся. */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    val hasLocation: Boolean get() = sp.contains("lat")
    val lat: Double get() = java.lang.Double.longBitsToDouble(sp.getLong("lat", 0))
    val lon: Double get() = java.lang.Double.longBitsToDouble(sp.getLong("lon", 0))
    val place: String get() = sp.getString("place", "") ?: ""
    val country: String? get() = sp.getString("country", null)

    fun setLocation(lat: Double, lon: Double, place: String, country: String?) {
        sp.edit().putLong("lat", java.lang.Double.doubleToRawLongBits(lat)).putLong("lon", java.lang.Double.doubleToRawLongBits(lon))
            .putString("place", place).putString("country", country).apply()
    }

    /** null - по стране. */
    var methodOverride: CalcMethod?
        get() = sp.getString("method", null)?.let { n -> CalcMethod.values().firstOrNull { it.name == n } }
        set(v) = sp.edit().putString("method", v?.name).apply()

    var madhabOverride: Madhab?
        get() = sp.getString("madhab", null)?.let { n -> Madhab.values().firstOrNull { it.name == n } }
        set(v) = sp.edit().putString("madhab", v?.name).apply()

    val method: CalcMethod get() = methodOverride ?: CalcMethod.forCountry(country)
    val madhab: Madhab get() = madhabOverride ?: Madhab.forCountry(country)

    /** Поправка в минутах к расчёту (по [Prayer]), чтобы совпасть с мечетью. */
    fun adjust(p: Prayer): Int = sp.getInt("adj_${p.name}", 0)
    /**
     * Пользователь сам выбрал поправку (и 0 тоже): она заменяет встроенную поправку Аммана (ADR 0048). Метка `adj_set_*`
     * пишется с G10; ноль, сохранённый прежними версиями (нажали «OK» на 0), без метки встроенную поправку не отменяет.
     */
    fun adjustSet(p: Prayer): Boolean = PrayerTimes.adjustChosen(sp.getBoolean("adj_set_${p.name}", false), adjust(p))
    fun setAdjust(p: Prayer, v: Int) = sp.edit().putInt("adj_${p.name}", v.coerceIn(-30, 30)).putBoolean("adj_set_${p.name}", true).apply()

    fun adhanOn(p: Prayer): Boolean = sp.getBoolean("adhan_${p.name}", true)
    fun setAdhanOn(p: Prayer, v: Boolean) = sp.edit().putBoolean("adhan_${p.name}", v).apply()

    var iqamaOn: Boolean
        get() = sp.getBoolean("iqama", true)
        set(v) = sp.edit().putBoolean("iqama", v).apply()

    fun iqamaMinutes(p: Prayer): Int = sp.getInt("iqama_${p.name}", PrayerPlan.DEFAULT_IQAMA[p] ?: 15)
    fun setIqamaMinutes(p: Prayer, v: Int) = sp.edit().putInt("iqama_${p.name}", v.coerceIn(1, 60)).apply()

    /** Звук азана: true - всегда, false - только когда телефон подключён к машине (иначе уведомление). */
    var soundAlways: Boolean
        get() = sp.getBoolean("sound_always", false)
        set(v) = sp.edit().putBoolean("sound_always", v).apply()

    /** Свой файл азана (content://, постоянное разрешение); пусто - встроенная запись. */
    var adhanUri: String
        get() = sp.getString("adhan_uri", "") ?: ""
        set(v) = sp.edit().putString("adhan_uri", v).apply()

    var adhanName: String
        get() = sp.getString("adhan_name", "") ?: ""
        set(v) = sp.edit().putString("adhan_name", v).apply()

    var morningOn: Boolean
        get() = sp.getBoolean("morning", true)
        set(v) = sp.edit().putBoolean("morning", v).apply()

    var eveningOn: Boolean
        get() = sp.getBoolean("evening", true)
        set(v) = sp.edit().putBoolean("evening", v).apply()

    var morningAfterFajr: Int
        get() = sp.getInt("morning_after", 30)
        set(v) = sp.edit().putInt("morning_after", v.coerceIn(0, 180)).apply()

    var eveningAfterAsr: Int
        get() = sp.getInt("evening_after", 30)
        set(v) = sp.edit().putInt("evening_after", v.coerceIn(0, 180)).apply()

    /** Азкары утра/вечера: сами начинают звучать в машине (иначе - уведомление с кнопкой «Слушать»). */
    var adhkarAutoPlay: Boolean
        get() = sp.getBoolean("adhkar_autoplay", true)
        set(v) = sp.edit().putBoolean("adhkar_autoplay", v).apply()

    /** Полное число повторов (100 раз); иначе длинные повторы читаются один раз с указанием числа. */
    var fullRepeat: Boolean
        get() = sp.getBoolean("full_repeat", false)
        set(v) = sp.edit().putBoolean("full_repeat", v).apply()

    /** Азкары живым голосом (записи «Крепости мусульманина»); false - синтез речи телефона. */
    var adhkarHuman: Boolean
        get() = sp.getBoolean("adhkar_human", true)
        set(v) = sp.edit().putBoolean("adhkar_human", v).apply()

    /** Встроенная запись азана: [ADHAN_CALM] (2:34) или [ADHAN_FAST] (1:26). */
    var adhanBuiltin: String
        get() = sp.getString("adhan_builtin", ADHAN_CALM) ?: ADHAN_CALM
        set(v) = sp.edit().putString("adhan_builtin", v).apply()

    /** Скорость азана: 1.0 / 1.15 / 1.3 (тон не меняется). */
    var adhanSpeed: Float
        get() = sp.getFloat("adhan_speed", 1f)
        set(v) = sp.edit().putFloat("adhan_speed", v).apply()

    /** Голос синтеза речи (имя Voice); пусто - по умолчанию. */
    var ttsVoice: String
        get() = sp.getString("tts_voice", "") ?: ""
        set(v) = sp.edit().putString("tts_voice", v).apply()

    /** Своя запись азкаров утра/вечера (content://, постоянное разрешение); пусто - синтез речи. */
    fun adhkarUri(morning: Boolean): String = sp.getString(if (morning) "morning_uri" else "evening_uri", "") ?: ""
    fun adhkarName(morning: Boolean): String = sp.getString(if (morning) "morning_name" else "evening_name", "") ?: ""
    fun setAdhkarFile(morning: Boolean, uri: String, name: String) =
        sp.edit().putString(if (morning) "morning_uri" else "evening_uri", uri).putString(if (morning) "morning_name" else "evening_name", name).apply()

    /** Напоминание зикра каждые N минут; 0 - выключено. */
    var dhikrEvery: Int
        get() = sp.getInt("dhikr_every", 60)
        set(v) = sp.edit().putInt("dhikr_every", v).apply()

    /** Напоминание за N минут до азана; 0 - выключено. */
    var preAdhanMinutes: Int
        get() = sp.getInt("pre_adhan_min", 0)
        set(v) = sp.edit().putInt("pre_adhan_min", v).apply()

    /** Порядковый номер следующего короткого зикра (по кругу). */
    var dhikrIndex: Int
        get() = sp.getInt("dhikr_index", 0)
        set(v) = sp.edit().putInt("dhikr_index", v).apply()

    /** Ключи сработавших событий (PrayerPlan.Event.key) за последние дни. */
    val fired: Set<String> get() = sp.getStringSet("fired", emptySet()) ?: emptySet()

    fun markFired(key: String, today: LocalDate) {
        val keep = fired.filter { k -> k.substringBefore(':').let { d -> d >= today.minusDays(1).toString() } }.toMutableSet()
        keep.add(key)
        sp.edit().putStringSet("fired", keep).apply()
    }

    fun config() = PrayerPlan.Config(
        adhan = PrayerPlan.FARD.filter { adhanOn(it) }.toSet(),
        iqama = iqamaOn,
        iqamaMinutes = PrayerPlan.FARD.associateWith { iqamaMinutes(it) },
        // HOG (ADR 0072): азкары приостановлены - будильников утра, вечера и зикра нет; сохранённый выбор не трогаем
        morning = morningOn && Adhkar.enabled,
        morningAfterFajr = morningAfterFajr,
        evening = eveningOn && Adhkar.enabled,
        eveningAfterAsr = eveningAfterAsr,
        dhikrEvery = if (Adhkar.enabled) dhikrEvery else 0,
        preAdhanMinutes = preAdhanMinutes,
    )

    /** Времена на дату по сохранённому месту; null - места ещё нет. Источник - [resolved] (ADR 0048). */
    fun day(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DayTimes? = resolved(date)?.times

    /** Времена и их источник: таблица министерства (Иордания) или расчёт на телефоне. */
    fun resolved(date: LocalDate): PrayerTimes.Resolved? {
        if (!hasLocation) return null
        val store = OfficialStore.get(app)
        return PrayerTimes.resolve(date, lat, lon, country, method, madhab, IntArray(6) { adjust(Prayer.values()[it]) },
            BooleanArray(6) { adjustSet(Prayer.values()[it]) }) { r, d ->
            store.get(r, d)?.day
        }
    }

    companion object {
        val DHIKR_STEPS = intArrayOf(0, 15, 30, 60, 120)
        val PRE_ADHAN_STEPS = intArrayOf(0, 5, 10, 15, 20, 30)
        const val ADHAN_CALM = "calm"
        const val ADHAN_FAST = "fast"
        val ADHAN_SPEEDS = floatArrayOf(1f, 1.15f, 1.3f)
    }
}
