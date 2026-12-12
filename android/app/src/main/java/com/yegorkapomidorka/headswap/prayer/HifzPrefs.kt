package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import com.yegorkapomidorka.headswap.quran.QuranPages

/**
 * HOG CarLink: план заучивания по страницам мусхафа. Текущая страница (1..604), сколько раз повторять каждую,
 * сколько страниц за одно прослушивание и чтец «по аятам». Последняя дослушанная страница - для «продолжить».
 */
class HifzPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("hifz", Context.MODE_PRIVATE)

    var page: Int
        get() = sp.getInt("page", 1).coerceIn(1, QuranPages.PAGES)
        set(v) = sp.edit().putInt("page", v.coerceIn(1, QuranPages.PAGES)).apply()

    /** Повторов каждой страницы; 0 - без конца. */
    var repeat: Int
        get() = sp.getInt("repeat", 3).let { r -> if (r in QuranPages.REPEATS) r else 3 }
        set(v) = sp.edit().putInt("repeat", v).apply()

    /** Сколько раз подряд звучит каждый аят (1 - без повтора аята; страница повторяется отдельно - [repeat]). */
    var ayahRepeat: Int
        get() = sp.getInt("ayahRepeat", 1).let { r -> if (r in QuranPages.AYAH_REPEATS) r else 1 }
        set(v) = sp.edit().putInt("ayahRepeat", v).apply()

    /** Страниц за одно прослушивание (1..5). */
    var pagesPerSession: Int
        get() = sp.getInt("pages", 1).coerceIn(1, MAX_PAGES)
        set(v) = sp.edit().putInt("pages", v.coerceIn(1, MAX_PAGES)).apply()

    var voice: QuranPages.Voice
        get() = sp.getString("voice", null)?.let { n -> QuranPages.Voice.values().firstOrNull { it.name == n } }
            ?: QuranPages.Voice.HUSARY_MUALLIM
        set(v) = sp.edit().putString("voice", v.name).apply()

    /**
     * Сокращать долгую тишину в записях (у «المعلّم» после каждого аята 3-4 с на повтор за чтецом, у ряда чтецов
     * 1-2 с в начале файла): тишина длиннее 1.5 с ужимается до 0.8 с, обычные паузы чтения (до 1 с) не трогаются.
     */
    var trimPauses: Boolean
        get() = sp.getBoolean("trimPauses", true)
        set(v) = sp.edit().putBoolean("trimPauses", v).apply()

    /** Дослушанных до конца страниц всего (прогресс плана). */
    var done: Int
        get() = sp.getInt("done", 0)
        set(v) = sp.edit().putInt("done", v.coerceAtLeast(0)).apply()

    /**
     * HOG (05 R2): где остановился план - страница, повтор (с 1) и аят (сура * 1000 + аят; 0 - басмала). Следующий
     * запуск этой страницы продолжает отсюда, а не с первого повтора. 0 - нет сохранённого места.
     */
    val resumePage: Int get() = sp.getInt("resumePage", 0)
    val resumeRep: Int get() = sp.getInt("resumeRep", 0)
    val resumeAyah: Int get() = sp.getInt("resumeAyah", 0)

    fun saveResume(page: Int, rep: Int, ayah: Int) =
        sp.edit().putInt("resumePage", page).putInt("resumeRep", rep).putInt("resumeAyah", ayah).apply()

    fun clearResume() = sp.edit().remove("resumePage").remove("resumeRep").remove("resumeAyah").apply()

    /** HOG (05 R12): страниц повторения перед новой страницей плана (0 - без повторения), по одному разу каждая. */
    /**
     * HOG (решение менеджера после ревью G4): план из файла суры mp3quran с обрезкой по времени аятов - экспериментально,
     * по умолчанию выключено до проверки на слух и подписи шариатского проверяющего (строка 85). Выключено - everyayah.
     */
    var surahTimed: Boolean
        get() = sp.getBoolean("surahTimed", SURAH_TIMED_DEFAULT)
        set(v) = sp.edit().putBoolean("surahTimed", v).apply()

    var reviewPages: Int
        get() = sp.getInt("reviewPages", 0).let { r -> if (r in REVIEW_PAGES) r else 0 }
        set(v) = sp.edit().putInt("reviewPages", v).apply()

    companion object {
        /** Выбор повторения: 0 - нет, иначе столько предыдущих страниц. */
        val REVIEW_PAGES = intArrayOf(0, 1, 2, 3, 5)
        const val SURAH_TIMED_DEFAULT = false
        const val MAX_PAGES = 5
    }
}
