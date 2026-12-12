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

    /** Всего на одно появление машины: круги ожидания перезапускаются, пока машина рядом по Bluetooth (радио машины без CarLife). */
    const val BUDGET_MS = 20 * 60_000L
    /** Столько без удержания - машина уехала и вернулась: бюджет снова полный. */
    const val BUDGET_RESET_GAP_MS = 30 * 60_000L
    /**
     * HOG (обзор 12-12, 01 R8): всего за календарные сутки. 2026-12-11: 26 мин удержания за день, почти всё - появления
     * машины без CarLife (бюджет на появление каждый раз полный). Критерий PDCA м5 (≤ 10 мин в день) не меняем до 5 поездок.
     */
    const val DAILY_MS = 30 * 60_000L
}

/**
 * HOG (01 R8): суточный предел удержания процессора в ожидании ГУ поверх [WaitBudget]. Хранится снаружи (SharedPreferences
 * сервиса): процесс между появлениями машины умирает. [day] - номер суток (LocalDate.toEpochDay), чистая логика.
 */
object DailyWaitCap {
    fun remaining(today: Long, day: Long, usedMs: Long, capMs: Long = WaitWake.DAILY_MS): Long =
        if (day != today) capMs else (capMs - usedMs).coerceAtLeast(0L)

    /** Сколько потрачено за [today] после удержания [heldMs]; новые сутки начинаются с нуля. */
    fun used(today: Long, day: Long, usedMs: Long, heldMs: Long): Long =
        (if (day == today) usedMs else 0L) + heldMs.coerceAtLeast(0L)
}

/**
 * HOG: общий бюджет удержания процессора в ожидании ГУ (ревью лучших практик, 2026-12-09). Сбрасывается сессией
 * или долгим перерывом без удержания. Чистая логика: время передаётся снаружи.
 */
class WaitBudget(private val capMs: Long = WaitWake.BUDGET_MS, private val resetGapMs: Long = WaitWake.BUDGET_RESET_GAP_MS) {
    private var usedMs = 0L
    private var lastEndMs = Long.MIN_VALUE

    /** Сколько можно держать сейчас; 0 - бюджет исчерпан. */
    fun remaining(nowMs: Long): Long {
        if (lastEndMs != Long.MIN_VALUE && nowMs - lastEndMs >= resetGapMs) usedMs = 0L
        return (capMs - usedMs).coerceAtLeast(0L)
    }

    fun spent(heldMs: Long, nowMs: Long) {
        usedMs += heldMs.coerceAtLeast(0L)
        lastEndMs = nowMs
    }

    /** Сессия началась: следующее появление машины - с полным бюджетом. */
    fun reset() { usedMs = 0L; lastEndMs = Long.MIN_VALUE }
}
