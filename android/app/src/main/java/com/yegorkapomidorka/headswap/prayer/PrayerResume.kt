package com.yegorkapomidorka.headswap.prayer

/**
 * HOG CarLink: чистые решения плеера (без Android, под тесты).
 *
 * Возобновление: азан, икама и азкары утра/вечера прерывают суру, план заучивания или аудиокнигу; после их естественного
 * конца прерванное продолжается с места (ревью 2026-12-03, п.32: раньше после азана наступала тишина, сура и повторы
 * терялись). Стоп водителя и потеря фокуса (звонок, другой плеер по просьбе водителя) не возобновляют.
 */
object PrayerResume {
    /** Что продолжить: сура с позиции, страница плана (или прослушивание страницы) либо книга с позиции. */
    data class Target(
        val kind: PrayerPlayer.What,
        val surah: Int = 0,
        val posMs: Long = 0L,
        val page: Int = 0,
        val plan: Boolean = true,
        val bookId: String = "",
    )

    private val INTERRUPTERS = setOf(
        PrayerPlayer.What.ADHAN, PrayerPlayer.What.TEST_ADHAN, PrayerPlayer.What.IQAMA,
        PrayerPlayer.What.MORNING, PrayerPlayer.What.EVENING,
    )
    private val LONG_FORM = setOf(PrayerPlayer.What.QURAN, PrayerPlayer.What.HIFZ, PrayerPlayer.What.BOOK)

    /** [incoming] прерывает играющее [playing] так, что после него стоит продолжить. */
    fun interrupts(incoming: PrayerPlayer.What, playing: PrayerPlayer.What?): Boolean =
        incoming in INTERRUPTERS && playing in LONG_FORM

    /**
     * Что помнить после запуска [incoming]: новое прерывание долгого - его цель [captured]; прерывание прерывания
     * (икама во время азана после суры) - прежняя цель [pending]; новый долгий звук водителя - ничего.
     */
    fun remember(incoming: PrayerPlayer.What, captured: Target?, pending: Target?): Target? = when {
        captured != null -> captured
        incoming in INTERRUPTERS -> pending
        else -> null
    }

    /**
     * План заучивания: сколько страниц плана считать дослушанными, когда звучание перешло со страницы [savedPage] на
     * [nowPage] (очередь идёт страница за страницей, все повторы подряд). Назад или та же страница - 0.
     */
    fun pagesDone(savedPage: Int, nowPage: Int): Int = (nowPage - savedPage).coerceAtLeast(0)

    /** Последняя дослушанная страница ворда - последняя страница мусхафа: хатм. */
    fun khatm(lastPage: Int): Boolean = lastPage >= com.yegorkapomidorka.headswap.quran.QuranPages.PAGES

    /** Страница плана после ворда: следующая, а после хатма - снова первая (повторение). */
    fun nextPlanPage(lastPage: Int): Int = if (khatm(lastPage)) 1 else lastPage + 1

    /**
     * HOG (05 R1): что играет кнопка «Играть» (руль, экран машины) после полной остановки, когда наша сессия - источник
     * AA: последний долгий звук - план заучивания, сура с места или книга; если ничего не было - азкары по времени
     * суток (null). Сура без номера и книга, которой больше нет, не считаются.
     */
    fun onPlayAfterStop(lastLong: String, lastSurah: Int, bookExists: Boolean): PrayerPlayer.What? = when (lastLong) {
        "HIFZ" -> PrayerPlayer.What.HIFZ
        "QURAN" -> if (lastSurah in 1..com.yegorkapomidorka.headswap.quran.Quran.SURAHS) PrayerPlayer.What.QURAN else null
        "BOOK" -> if (bookExists) PrayerPlayer.What.BOOK else null
        else -> null
    }

    /** HOG: пауза перед повтором потока суры после ошибки; null - повторы исчерпаны (ревью п.36). */
    private val STREAM_RETRY_MS = longArrayOf(3_000L, 10_000L)
    fun streamRetryMs(done: Int): Long? = STREAM_RETRY_MS.getOrNull(done)
}
