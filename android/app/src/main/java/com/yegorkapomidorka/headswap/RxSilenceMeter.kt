package com.yegorkapomidorka.headswap

/**
 * HOG CarLink 01 R9, «сначала замер»: паузы приёма от ГУ по счётчику принятых байт, шаг - tick сессии (1 с).
 * Ничего не закрывает: самая длинная пауза за сессию и паузы дольше [watchMs] (столько ждал бы будущий сторож тишины).
 * До первого байта не считает - там своя строка «ГУ молчит». Чистая логика: время и счётчик приходят параметрами, одна нить.
 */
class RxSilenceMeter(val watchMs: Long) {
    var maxGapMs = 0L
        private set
    /** Сколько пауз дошло до [watchMs]. */
    var overCount = 0
        private set

    private var seenBytes = 0L
    private var seenAtMs = NONE
    private var open = false

    sealed class Event {
        /** Пауза дошла до [watchMs]. */
        data class Start(val gapMs: Long) : Event()
        /** Приём возобновился после паузы, дошедшей до [watchMs]. */
        data class End(val gapMs: Long) : Event()
    }

    /** Очередной замер. Возвращает событие начала/конца длинной паузы или null. */
    fun sample(nowMs: Long, rxBytes: Long): Event? {
        if (rxBytes == 0L) return null
        if (rxBytes != seenBytes || seenAtMs == NONE) {
            val ended = if (open) Event.End(nowMs - seenAtMs) else null
            open = false
            seenBytes = rxBytes
            seenAtMs = nowMs
            return ended
        }
        val gap = nowMs - seenAtMs
        if (gap > maxGapMs) maxGapMs = gap
        if (!open && gap >= watchMs) {
            open = true
            overCount++
            return Event.Start(gap)
        }
        return null
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
