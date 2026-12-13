package com.yegorkapomidorka.headswap.aa

import java.nio.ByteBuffer

/**
 * HOG (ADR 0074): сторож целиком чёрного кадра рабочего стола. Окно с FLAG_SECURE (например, «Сведения о контакте»
 * в WhatsApp) Android не выводит на наш экран без защиты: на ГУ уходит чёрный кадр, а лаунчер под ним не виден.
 * GL-нить раз в [CHECK_MS] читает несколько строк кадра; кадр чёрный [BLACK_MS] подряд - сообщаем один раз,
 * первый нечёрный кадр после этого - сообщаем снятие. Чистая логика, проверяется на JVM.
 */
class BlackFrameWatch(private val blackMs: Long = BLACK_MS) {
    private var since = 0L
    private var reported = false

    /** Новый замер в [nowMs]; true/false - смена состояния, о которой сообщить; null - без перемен. */
    fun sample(nowMs: Long, black: Boolean): Boolean? {
        if (!black) {
            since = 0L
            if (!reported) return null
            reported = false
            return false
        }
        if (since == 0L) since = nowMs
        if (reported || nowMs - since < blackMs) return null
        reported = true
        return true
    }

    companion object {
        const val CHECK_MS = 500L
        const val BLACK_MS = 2_500L
        /** Порог канала: чёрный кадр защищённого окна даёт ровно 0, запас - на сглаживание фильтра. */
        const val LEVEL = 12

        /** Доли высоты, на которых читаем строки: верх, середина, низ - лаунчер с рейкой задевает хотя бы одну. */
        val ROWS = floatArrayOf(0.08f, 0.3f, 0.5f, 0.7f, 0.92f)

        /** Строка RGBA (по 4 байта на пиксель) без единого канала цвета выше [LEVEL]. */
        fun rowBlack(rgba: ByteBuffer, pixels: Int): Boolean {
            for (i in 0 until pixels) {
                val p = i * 4
                if ((rgba.get(p).toInt() and 0xFF) > LEVEL || (rgba.get(p + 1).toInt() and 0xFF) > LEVEL ||
                    (rgba.get(p + 2).toInt() and 0xFF) > LEVEL) return false
            }
            return true
        }
    }
}
