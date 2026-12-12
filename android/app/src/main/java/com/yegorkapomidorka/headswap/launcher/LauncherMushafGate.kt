package com.yegorkapomidorka.headswap.launcher

import com.yegorkapomidorka.headswap.aa.AaBridgeCore

/**
 * HOG CarLink, 10 R4 (ADR 0068, решение менеджера 2026-12-12): мусхаф в окне лаунчера занимает всю область справа
 * от рейки и закрывает навигатор, поэтому он открыт только после настоящей стоянки. Источник - GPS телефона
 * ([com.yegorkapomidorka.headswap.aa.PhoneSpeed]), пороги те же, что у пути AA ([AaBridgeCore.PHONE_PARK_KMH],
 * [AaBridgeCore.PHONE_MOVE_KMH], [AaBridgeCore.SPEED_FRESH_MS]); нет свежей скорости - считаем, что едем.
 * Стоянка должна длиться [STOP_HOLD_MS] без перерыва. Уже открытый мусхаф держится, пока скорость ниже
 * [AaBridgeCore.PHONE_MOVE_KMH] (дрожание GPS на месте его не закрывает).
 */
internal class LauncherMushafGate(private val stopHoldMs: Long = STOP_HOLD_MS) {
    private var stoppedSince = NEVER
    private var lastCall = NEVER

    /**
     * Можно ли сейчас показывать мусхаф (окном или плашкой). [kmh] < 0 - точек не было; [atMs] - момент точки, [now] - в тех
     * же часах (elapsedRealtime). [open] - мусхаф уже на экране (порог выхода [AaBridgeCore.PHONE_MOVE_KMH]).
     * Отсчёт стоянки сбрасывается при скорости выше порога, при потере источника, при перерыве в вызовах дольше
     * [AaBridgeCore.SPEED_FRESH_MS] (не знаем, что было между ними) и по [reset]: каждый раз 15 с заново (ADR 0068).
     */
    fun allowed(kmh: Float, atMs: Long, now: Long, open: Boolean): Boolean {
        if (lastCall != NEVER && now - lastCall > AaBridgeCore.SPEED_FRESH_MS) stoppedSince = NEVER
        lastCall = now
        val fresh = kmh >= 0f && atMs > 0L && now - atMs in 0..AaBridgeCore.SPEED_FRESH_MS
        val stopped = fresh && kmh < AaBridgeCore.PHONE_PARK_KMH
        if (open && stoppedSince != NEVER && now - stoppedSince >= stopHoldMs) {
            // показан после стоянки: закрываем, только когда поехали или пропал источник
            if (fresh && kmh < AaBridgeCore.PHONE_MOVE_KMH) return true
            stoppedSince = NEVER
            return false
        }
        if (!stopped) { stoppedSince = NEVER; return false }
        if (stoppedSince == NEVER) stoppedSince = now
        return now - stoppedSince >= stopHoldMs
    }

    /** Мусхаф закрыт (или отказ): следующий показ - снова после полных [STOP_HOLD_MS] стоянки. */
    fun reset() { stoppedSince = NEVER }

    /** Секунды стоянки для лога; -1 - не стоим. */
    fun stoppedSec(now: Long): Long = if (stoppedSince == NEVER) -1 else (now - stoppedSince) / 1000

    companion object {
        const val STOP_HOLD_MS = 15_000L
        /** Сколько держать GPS включённым после отказа: успеть набрать 15 с стоянки и открыть отложенно. */
        const val GPS_WARM_MS = 60_000L
        private const val NEVER = Long.MIN_VALUE / 4

        /**
         * Плашка «Слоёв» с приложением [pkg]: своё приложение в каталоге лаунчера - только мусхаф, и он на плашке
         * тоже под воротами (иначе он встаёт вместо навигатора на ходу, обзор G9 M2).
         */
        fun tileShowable(pkg: String, ownPkg: String, mushafAllowed: Boolean): Boolean = pkg != ownPkg || mushafAllowed
    }
}

/** Чистая часть [LauncherActions.mushafWatch] (обзор G9-2, B1 и F2). */
internal object MushafWatchLogic {
    /**
     * Мусхаф сейчас окном. В режиме чужого лаунчера на экране то, что в `appKey`; `area` там не меняется и может
     * остаться от прошлого открытия (B1) - по ней не судим.
     */
    fun window(foreign: Boolean, areaIsMushaf: Boolean, appKeyIsMushaf: Boolean): Boolean =
        if (foreign) appKeyIsMushaf else areaIsMushaf

    /** GPS лаунчеру нужен, только пока мусхаф на экране, выбран плашкой или ждёт стоянки после отказа. */
    fun gpsNeeded(window: Boolean, tile: Boolean, pending: Boolean): Boolean = window || tile || pending

    /**
     * Отложенное открытие живо, пока пользователь ничего не открыл сам (экран тот же, что при отказе) и не вышел срок.
     * Снимается только после того, как мусхаф действительно на экране.
     */
    fun pendingAlive(screenAtRefusal: String, screenNow: String, now: Long, until: Long): Boolean =
        screenAtRefusal == screenNow && now < until
}
