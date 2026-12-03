package com.yegorkapomidorka.headswap.aa

import kotlin.math.abs
import kotlin.math.exp

/**
 * HOG CarLink: масштаб карты одним пальцем, как в Google Maps на телефоне: двойное касание, второе не отпускать и
 * вести вниз - приблизить, вверх - отдалить. Часть ГУ шлёт только один палец (VW BT 5075: за 5 дней 534 касания,
 * ни одного второго пальца; запрос поддержки 2026-11-25 «не могу увеличить или уменьшить карту»), щипок двумя
 * пальцами на них невозможен. Жест превращается в щипок двумя пальцами в формате TOUCH_ACTION ГУ (POINTER_DOWN с
 * индексом 1 и координатами второго пальца в px/py), дальше его ведёт обычный путь мультитача моста.
 *
 * Второе касание до решения не уходит в AA: сдвиг больше [START_PX] - щипок; отпустили раньше - обычное касание
 * (DOWN+UP в точке касания, двойной тап в списке или на клавиатуре не теряется). Первое касание уходит как есть.
 * Настоящий второй палец от ГУ, CANCEL и любое не-одиночное событие идут как есть и сбрасывают жест.
 * Синхронный, без таймеров: время приходит с каждым событием. [width] - ширина кадра ГУ (пальцы щипка не выходят за край).
 */
class OneFingerZoom(
    private val width: () -> Int,
    private val sink: (action: Int, x: Int, y: Int, px: Int, py: Int) -> Unit,
) {
    private enum class State { IDLE, FIRST_DOWN, PENDING, PINCH }

    private val lock = Any()
    private var state = State.IDLE
    private var downAt = 0L
    private var downX = 0
    private var downY = 0
    private var tapUpAt = NEVER          // конец последнего короткого касания: начало окна двойного
    private var tapX = 0
    private var tapY = 0
    private var cx = 0                   // центр щипка
    private var cy = 0
    private var half = 0                 // текущая половина расстояния между пальцами щипка

    /** Сколько щипков собрано (для лога). */
    var pinches = 0
        private set

    fun onTouch(action: Int, x: Int, y: Int, px: Int, py: Int, nowMs: Long) = synchronized(lock) {
        val act = action and 0xFF
        val single = action ushr 8 == 0 && px == 0 && py == 0
        if (!single || act !in SINGLE_ACTS) {
            passThrough(action, x, y, px, py)
            return@synchronized
        }
        when (act) {
            AapMessages.TOUCH_DOWN -> onDown(x, y, nowMs)
            AapMessages.TOUCH_MOVE -> onMove(x, y, nowMs)
            else -> onUp(x, y, nowMs)
        }
    }

    /** Сессия закрыта: жест сбрасываем без досылки. */
    fun reset() = synchronized(lock) {
        state = State.IDLE
        tapUpAt = NEVER
    }

    private fun onDown(x: Int, y: Int, now: Long) {
        if (state == State.PINCH) endPinch()          // UP потерян: закрыть щипок, иначе в AA висят два пальца
        val second = now - tapUpAt in 0..DOUBLE_GAP_MS && near(x, y, tapX, tapY, SLOP_PX)
        tapUpAt = NEVER
        downAt = now
        downX = x
        downY = y
        if (second) {
            state = State.PENDING                     // ждём: щипок или обычное касание
        } else {
            state = State.FIRST_DOWN
            sink(AapMessages.TOUCH_DOWN, x, y, 0, 0)
        }
    }

    private fun onMove(x: Int, y: Int, now: Long) {
        when (state) {
            State.PENDING -> {
                val dx = abs(x - downX)
                val dy = abs(y - downY)
                if (dx < START_PX && dy < START_PX) {
                    // HOG: второе касание держат на месте дольше [HOLD_MS] - это удержание (метка на карте), а не масштаб:
                    // отдать касание сейчас, а не только после отпускания (ревью 2026-12-03, п.21). Таймеров нет -
                    // решение по времени очередного MOVE (ГУ шлёт их и при неподвижном пальце)
                    if (now - downAt >= HOLD_MS) {
                        state = State.FIRST_DOWN
                        sink(AapMessages.TOUCH_DOWN, downX, downY, 0, 0)
                    }
                    return
                }
                if (dx > dy) {
                    // HOG: сдвиг вбок - это протяжка карты после быстрого касания, а не масштаб: отдать как обычный
                    // жест сразу, без скачка в конце (ревью 2026-12-03, п.20)
                    state = State.FIRST_DOWN
                    sink(AapMessages.TOUCH_DOWN, downX, downY, 0, 0)
                    sink(AapMessages.TOUCH_MOVE, x, y, 0, 0)
                    return
                }
                startPinch()
                movePinch(y)
            }
            State.PINCH -> movePinch(y)
            State.FIRST_DOWN -> sink(AapMessages.TOUCH_MOVE, x, y, 0, 0)
            State.IDLE -> sink(AapMessages.TOUCH_MOVE, x, y, 0, 0)   // DOWN потерян: как раньше
        }
    }

    private fun onUp(x: Int, y: Int, now: Long) {
        when (state) {
            State.PENDING -> {                        // не сдвинули: обычное второе касание
                sink(AapMessages.TOUCH_DOWN, downX, downY, 0, 0)
                sink(AapMessages.TOUCH_UP, x, y, 0, 0)
            }
            State.PINCH -> endPinch()
            State.FIRST_DOWN -> {
                sink(AapMessages.TOUCH_UP, x, y, 0, 0)
                if (now - downAt <= TAP_MAX_MS && near(x, y, downX, downY, SLOP_PX)) {
                    tapUpAt = now
                    tapX = x
                    tapY = y
                }
            }
            State.IDLE -> sink(AapMessages.TOUCH_UP, x, y, 0, 0)
        }
        state = State.IDLE
    }

    private fun startPinch() {
        state = State.PINCH
        pinches++
        // центр щипка не у края кадра: иначе пальцам некуда расходиться (лог 2026-11-27 22:16: касание у x=1171 из 1280,
        // пальцы разошлись лишь на 107 px, карта почти не приблизилась, четыре попытки за 20 с)
        val w = width()
        cx = if (w > 4 * MIN_HALF_PX) downX.coerceIn(w / 4, w - w / 4) else downX
        cy = downY
        half = clampHalf(START_HALF_PX)
        sink(AapMessages.TOUCH_DOWN, cx - half, cy, 0, 0)
        sink(POINTER_DOWN_1, cx - half, cy, cx + half, cy)
    }

    /** Вниз от точки касания - пальцы расходятся (приблизить), вверх - сходятся (отдалить). */
    private fun movePinch(y: Int) {
        half = clampHalf((START_HALF_PX * exp((y - downY).toDouble() / SCALE_PX)).toInt())
        sink(AapMessages.TOUCH_MOVE, cx - half, cy, cx + half, cy)
    }

    private fun endPinch() {
        sink(POINTER_UP_1, cx - half, cy, cx + half, cy)
        sink(AapMessages.TOUCH_UP, cx - half, cy, 0, 0)
        state = State.IDLE
    }

    /** Пальцы щипка остаются в кадре и не дают координату 0 (0,0 у второго пальца = «координат нет»). */
    private fun clampHalf(want: Int): Int {
        val room = minOf(cx - 1, width() - 2 - cx).coerceAtLeast(MIN_HALF_PX)
        return want.coerceIn(MIN_HALF_PX, room)
    }

    private fun passThrough(action: Int, x: Int, y: Int, px: Int, py: Int) {
        if (state == State.PENDING) sink(AapMessages.TOUCH_DOWN, downX, downY, 0, 0)   // решили без нас: досылаем DOWN
        if (state == State.PINCH) endPinch()
        state = State.IDLE
        tapUpAt = NEVER
        sink(action, x, y, px, py)
    }

    private fun near(x: Int, y: Int, x0: Int, y0: Int, r: Int) = abs(x - x0) <= r && abs(y - y0) <= r

    companion object {
        const val TAP_MAX_MS = 250L          // первое касание - короткое
        const val DOUBLE_GAP_MS = 350L       // второе - не позже
        const val SLOP_PX = 50               // и рядом с первым (пиксели кадра ГУ)
        const val START_PX = 12              // сдвиг, после которого второе касание - щипок
        const val HOLD_MS = 400L             // второе касание на месте дольше - удержание, не щипок
        const val START_HALF_PX = 100        // начальное расстояние пальцев от центра
        const val MIN_HALF_PX = 12
        const val SCALE_PX = 120.0           // сдвиг на 120 px меняет расстояние в e раз
        const val POINTER_DOWN_1 = AapMessages.TOUCH_POINTER_DOWN or (1 shl 8)
        const val POINTER_UP_1 = AapMessages.TOUCH_POINTER_UP or (1 shl 8)
        private const val NEVER = Long.MIN_VALUE / 2
        private val SINGLE_ACTS = setOf(AapMessages.TOUCH_DOWN, AapMessages.TOUCH_MOVE, AapMessages.TOUCH_UP)
    }
}
