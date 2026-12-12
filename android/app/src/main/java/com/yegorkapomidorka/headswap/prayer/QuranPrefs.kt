package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import com.yegorkapomidorka.headswap.quran.Quran

/** HOG CarLink: чтец, последняя сура и позиция («Продолжить»), непрерывное чтение. */
class QuranPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("quran", Context.MODE_PRIVATE)

    var reciter: Quran.Reciter
        get() = sp.getString("reciter", null)?.let { n -> Quran.Reciter.values().firstOrNull { it.name == n } } ?: Quran.Reciter.ALAFASY
        set(v) = sp.edit().putString("reciter", v.name).apply()

    var lastSurah: Int
        get() = sp.getInt("last_surah", 0)
        set(v) {
            if (v != lastSurah) sp.edit().putInt("last_surah", v).putLong("last_pos", 0).apply()
        }

    var lastPosMs: Long
        get() = sp.getLong("last_pos", 0)
        set(v) = sp.edit().putLong("last_pos", v).apply()

    /**
     * HOG: мусхаф на экране машины и во время движения - для пассажира, читающего вслед за чтецом. Включено по
     * умолчанию (просьба владельца), выключается на телефоне. Выключено - мусхаф только на стоянке.
     */
    var mushafDriving: Boolean
        get() = sp.getBoolean("mushafDriving", true)
        set(v) = sp.edit().putBoolean("mushafDriving", v).apply()

    /**
     * HOG: при перекодировании видео мусхаф крупно, а карта AA полосой сбоку (решение владельца 2026-12-09). Без
     * перекодирования - как раньше, мусхаф на весь экран.
     */
    var mushafSplit: Boolean
        get() = sp.getBoolean("mushafSplit", true)
        set(v) = sp.edit().putBoolean("mushafSplit", v).apply()

    /**
     * HOG: при подключении к машине продолжить Коран с места остановки (сура или страница плана заучивания).
     * С hog.57 по умолчанию выключено (05 R3, решение владельца 2026-12-12): звук в первые секунды сессии AA
     * перебивался в 3 из 5 подключений, и это против MA-1. Продолжает кнопка «Играть» на руле (05 R1); включившие
     * переключатель сами - остаются со своим выбором.
     */
    var autoResume: Boolean
        get() = sp.getBoolean("autoResume", AUTO_RESUME_DEFAULT)
        set(v) = sp.edit().putBoolean("autoResume", v).apply()

    /** Что звучало последним: «QURAN» (сура) или «HIFZ» (план заучивания) - откуда продолжать. */
    var lastKind: String
        get() = sp.getString("lastKind", "QURAN") ?: "QURAN"
        set(v) = sp.edit().putString("lastKind", v).apply()

    /**
     * HOG (05 R1): последний долгий звук для кнопки «Играть» после полной остановки: «HIFZ», «QURAN», «BOOK» или пусто.
     * Отдельно от [lastKind]: его читает автопродолжение при подключении, и книга не должна менять его выбор.
     */
    var lastLong: String
        get() = sp.getString("lastLong", null) ?: lastKind
        set(v) = sp.edit().putString("lastLong", v).apply()

    /** Последняя аудиокнига (id) - для [lastLong] = «BOOK». */
    var lastBook: String
        get() = sp.getString("lastBook", "") ?: ""
        set(v) = sp.edit().putString("lastBook", v).apply()

    /** После суры - следующая. */
    var continuous: Boolean
        get() = sp.getBoolean("continuous", true)
        set(v) = sp.edit().putBoolean("continuous", v).apply()

    /** Скорость чтения: 1, 1.5 или 2 ([Quran.SPEEDS]); чужое значение - ближайшее допустимое. */
    var speed: Float
        get() = Quran.snapSpeed(sp.getFloat("speed", 1f))
        set(v) = sp.edit().putFloat("speed", Quran.snapSpeed(v)).apply()

    companion object {
        /** 05 R3: автопродолжение при подключении по умолчанию выключено. */
        const val AUTO_RESUME_DEFAULT = false
    }
}
