package com.yegorkapomidorka.headswap.link.car

/**
 * HOG CarLink (ADR 0085): звук после конца беспроводной сессии. Захват рабочего стола снимается сразу, и всё, что
 * играло в машине (YouTube, музыка, Коран), уходит в динамик телефона (лог 2026-12-14: 14:15:33 MOVIE, 23:45:23 MUSIC
 * на «встроенный динамик»). Решаем: ставить ли на паузу при закрытии и продолжать ли Коран, когда машина вернулась
 * (обрыв посреди поездки: 23:45:23 -> 23:45:45; сколько звук был слышен в телефоне, по логу не видно). Чистая логика, время снаружи (elapsedRealtime).
 */
object CarExitAudio {
    /** Сколько после обрыва ждём ту же машину, чтобы продолжить поставленное нами на паузу. Обрыв в логе - 22 с. */
    const val RESUME_WINDOW_MS = 5 * 60_000L

    /**
     * Сессия закрылась: паузу ставим только по воздуху (у кабеля свой путь - DesktopMusicPlayback.physicalDetach),
     * только если машина успела принять экран, и не по «Стоп» (человек у телефона и решил сам).
     */
    fun pauseOnClose(wireless: Boolean, everStarted: Boolean, stopRequested: Boolean): Boolean =
        wireless && everStarted && !stopRequested

    /**
     * Машина снова приняла экран. Коран продолжаем, если на паузу его поставили мы ([pausedAt] > 0, когда), окно не
     * вышло, сура всё ещё загружена и всё ещё на паузе (человек не трогал её с телефона).
     */
    fun resumeQuran(pausedAt: Long, now: Long, quranActive: Boolean, pausedNow: Boolean): Boolean =
        pausedAt > 0L && now >= pausedAt && now - pausedAt <= RESUME_WINDOW_MS && quranActive && pausedNow
}
