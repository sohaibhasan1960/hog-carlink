package com.yegorkapomidorka.headswap.obd

/**
 * HOG CarLink, 11 R9 (ADR 0070): замер, годится ли OBD источником скорости на ID.6. Только строки лога
 * `WL obd speed pid=0D ans=0/1 kmh=N`, поведение приложения не меняется. Пишем первый ответ после подключения,
 * каждую смену «отвечает / не отвечает» и раз в 15 опросов (около 30 с), чтобы лог не разрастался.
 */
internal object ObdMeasure {
    const val EVERY = 15

    fun shouldLog(pollIndex: Int, lastAnswered: Boolean?, answered: Boolean): Boolean =
        pollIndex == 0 || lastAnswered != answered || pollIndex % EVERY == 0
}
