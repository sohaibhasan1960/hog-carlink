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

    /**
     * HOG (ADR 0076, решение صهيب 2026-12-14): два режима и ничего больше. false - «قراءة مستمرة»: страница за страницей,
     * как обычное чтение; true - «تكرار الصفحة»: одна страница по кругу, пока не остановят. Без пауз, без повтора аята,
     * без повторения прошлых страниц.
     */
    var repeatPage: Boolean
        get() = sp.getBoolean("repeatPage", false)
        set(v) = sp.edit().putBoolean("repeatPage", v).apply()

    /** Повторов страницы: 0 - по кругу («تكرار الصفحة»), 1 - один раз и дальше («قراءة مستمرة»). */
    val repeat: Int get() = if (repeatPage) 0 else 1

    /** Аят звучит один раз (ADR 0076: повтор аята убран). */
    val ayahRepeat: Int get() = 1

    /** Страниц в одной очереди: при непрерывном чтении [CHUNK], дальше очередь продолжается сама. */
    val pagesPerSession: Int get() = if (repeatPage) 1 else CHUNK

    /**
     * HOG (ADR 0072): только чтецы со слитной записью суры и проверенным временем аятов ([HifzTimed.VOICES]); сохранённый
     * прежде другой чтец (в том числе «المعلّم» с паузами на повтор) - муратталь аль-Хусари. Сохранённое значение не стирается.
     */
    var voice: QuranPages.Voice
        get() = continuous(sp.getString("voice", null)?.let { n -> QuranPages.Voice.values().firstOrNull { it.name == n } })
        set(v) = sp.edit().putString("voice", v.name).apply()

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

    /** Повторение прошлых страниц перед новой убрано (ADR 0076). */
    val reviewPages: Int get() = 0

    companion object {
        /** Чтец плана: из [HifzTimed.VOICES], иначе (не выбран или без слитной записи) - муратталь аль-Хусари. */
        fun continuous(v: QuranPages.Voice?): QuranPages.Voice = if (v != null && v in HifzTimed.VOICES) v else QuranPages.Voice.HUSARY

        /** Выбор чтеца плана на экране: только слитные, в порядке списка. */
        val VOICES: List<QuranPages.Voice> get() = QuranPages.Voice.values().filter { it in HifzTimed.VOICES }
        /** Страниц в одной очереди непрерывного чтения (время аятов качается на эти суры). */
        const val CHUNK = 5
    }
}
