package com.yegorkapomidorka.headswap.aa

/**
 * HOG: экран машины пополам (решение владельца 2026-12-09, вариант «أ»): мусхаф крупно, AA (карта) полосой сбоку.
 * Только при перекодировании: GlRelay рисует в полосу окно кадра AA в натуральную величину (без уменьшения - текст
 * карты читаемый), а в основную часть - страницу мусхафа. Чистая геометрия, координаты кадра ГУ (0,0 - левый верх).
 *
 * [outW]x[outH] - кадр для ГУ; [stripW] - ширина полосы AA; [stripLeft] - полоса слева (руль слева, карта ближе
 * к водителю); [windowX] - с какого x кадра AA начинается показанное окно (0 - левый край с рейкой приложений).
 */
data class SplitLayout(
    val outW: Int,
    val outH: Int,
    val stripW: Int = defaultStripW(outW),
    val stripLeft: Boolean = true,
    val windowX: Int = 0,
) {
    init {
        require(outW > 0 && outH > 0) { "кадр $outW x $outH" }
        require(stripW in 1 until outW) { "полоса $stripW при ширине $outW" }
        require(windowX in 0..outW - stripW) { "окно с x=$windowX не помещается" }
    }

    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Int, py: Int): Boolean = px >= x && px < x + w && py >= y && py < y + h
    }

    /** Полоса AA. */
    val strip: Rect get() = Rect(if (stripLeft) 0 else outW - stripW, 0, stripW, outH)

    /** Основная часть: мусхаф. */
    val main: Rect get() = Rect(if (stripLeft) stripW else 0, 0, outW - stripW, outH)

    /** glViewport для прямоугольника: у GL начало снизу. */
    fun viewport(r: Rect): IntArray = intArrayOf(r.x, outH - r.y - r.h, r.w, r.h)

    /**
     * Текстурные u окна AA внутри кропа [crop] (u0..u1 - весь кадр AA без полей). По v - весь кроп: окно во всю высоту.
     * Возвращает (u0, u1).
     */
    fun aaWindowU(crop: VideoCrop): FloatArray {
        val span = crop.u1 - crop.u0
        return floatArrayOf(crop.u0 + span * windowX / outW, crop.u0 + span * (windowX + stripW) / outW)
    }

    sealed interface Hit {
        /**
         * Касание в полосе: x от левого края полосы, y как в кадре (дальше mapTouch). AA кладёт интерфейс в полосу
         * полями UpdateUiConfig и считает касания от левого поля, а не от края кадра: при карте справа (поле 856)
         * абсолютный x уводил касание за правый край интерфейса, и AA его не принимал (стенд 2026-12-11).
         */
        data class Aa(val x: Int, val y: Int) : Hit
        /** Касание мусхафа: координаты внутри основной части. */
        data class Mushaf(val x: Int, val y: Int) : Hit
    }

    fun hit(x: Int, y: Int): Hit {
        val s = strip
        return if (s.contains(x, y)) Hit.Aa(x - s.x, y)
        else Hit.Mushaf((x - main.x).coerceIn(0, main.w - 1), y.coerceIn(0, outH - 1))
    }

    /** Точка в полосе для пальца, ушедшего за неё посреди жеста AA: прижать к краю полосы. */
    fun toAa(x: Int, y: Int): Hit.Aa {
        val s = strip
        return Hit.Aa((x - s.x).coerceIn(0, s.w - 1), y.coerceIn(0, outH - 1))
    }

    companion object {
        /** Треть кадра: на 1280 - 432 px (около 300 dp у ID.6), карта с рейкой приложений и куском маршрута. */
        fun defaultStripW(outW: Int): Int = (outW / 3 / 8 * 8).coerceAtLeast(8)

        /**
         * Решение владельца 2026-12-10: карта справа, на месте карточки музыки AA, мусхаф слева. AA кладёт интерфейс
         * в правую часть кадра (UpdateUiConfig), поэтому окно - тоже правый край кадра.
         */
        fun mapRight(outW: Int, outH: Int): SplitLayout {
            val w = defaultStripW(outW)
            return SplitLayout(outW, outH, stripW = w, stripLeft = false, windowX = outW - w)
        }
    }
}

/**
 * HOG: кому жест - решается на DOWN и держится до UP/CANCEL, чтобы палец, съехавший с карты на мусхаф, не рвал
 * жест AA пополам. Действия как у MotionEvent (action & 0xFF): 0 DOWN, 1 UP, 2 MOVE, 3 CANCEL, 5/6 второй палец.
 */
class SplitTouchRouter {
    private enum class Owner { NONE, AA, MUSHAF }
    private var owner = Owner.NONE
    /** Мусхафу второй палец: остаток жеста (после POINTER_UP палец 0 может быть другим) не отдаём - ложное листание. */
    private var mushafMulti = false

    /**
     * Куда отправить событие. Null - выбросить. Жест без DOWN (раздел включили, пока палец лежал на карте) - AA:
     * он видел DOWN и должен получить UP, иначе на карте «залипнет» нажатие.
     */
    @Synchronized
    fun route(layout: SplitLayout, action: Int, x: Int, y: Int): SplitLayout.Hit? {
        val a = action and 0xFF
        if (a == 0) {
            owner = if (layout.hit(x, y) is SplitLayout.Hit.Aa) Owner.AA else Owner.MUSHAF
            mushafMulti = false
        }
        if (owner == Owner.MUSHAF && (a == 5 || a == 6)) mushafMulti = true
        val hit = when (owner) {
            Owner.AA, Owner.NONE -> layout.toAa(x, y)
            Owner.MUSHAF -> if (mushafMulti) null
                else layout.hit(x, y).let { it as? SplitLayout.Hit.Mushaf ?: mushafEdge(layout, x, y) }
        }
        if (a == 1 || a == 3) {
            owner = Owner.NONE
            mushafMulti = false
        }
        return hit
    }

    @Synchronized
    fun reset() {
        owner = Owner.NONE
        mushafMulti = false
    }

    private fun mushafEdge(layout: SplitLayout, x: Int, y: Int): SplitLayout.Hit.Mushaf {
        val m = layout.main
        return SplitLayout.Hit.Mushaf((x - m.x).coerceIn(0, m.w - 1), y.coerceIn(0, layout.outH - 1))
    }
}
