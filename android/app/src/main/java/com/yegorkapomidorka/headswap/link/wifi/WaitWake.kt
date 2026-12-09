package com.yegorkapomidorka.headswap.link.wifi

/**
 * HOG: держать ли процессор, пока ждём, что ГУ подключит 6 сокетов. Только когда телефон уже в сети машины и идёт маяк:
 * машина рядом и включена, а уснувший телефон шлёт маяк редко (2026-12-08 23:02: 41 маяк за 5 мин вместо ~160) и ГУ
 * не подключается. В домашней сети и без маяка не держим: ожидание там может идти часами.
 */
object WaitWake {
    /** Один круг ожидания держим не дольше этого, даже если круг длиннее. */
    const val MAX_MS = 10 * 60_000L
    /** Запас сверх круга: блокировка не должна кончиться раньше, чем ожидание само отпустит её. */
    const val MARGIN_MS = 5_000L

    fun shouldHold(beacon: Boolean, onCarNet: Boolean): Boolean = beacon && onCarNet

    fun timeoutMs(waitMs: Long): Long = minOf(waitMs.coerceAtLeast(0L), MAX_MS) + MARGIN_MS
}
