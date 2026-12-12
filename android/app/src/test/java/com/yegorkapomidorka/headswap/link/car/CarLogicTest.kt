package com.yegorkapomidorka.headswap.link.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLogicTest {
    @Test
    fun macComparisonIgnoresCase() {
        assertTrue(CarMac.same("AA:BB:CC:DD:EE:FF", "aa:bb:cc:dd:ee:ff"))
        assertTrue(CarMac.same("aa:bb:cc:dd:ee:ff", "aa:bb:cc:dd:ee:ff"))
        assertFalse(CarMac.same("AA:BB:CC:DD:EE:FF", "AA:BB:CC:DD:EE:00"))
    }

    @Test
    fun macNullNeverMatches() {
        assertFalse(CarMac.same(null, "aa:bb:cc:dd:ee:ff"))
        assertFalse(CarMac.same("aa:bb:cc:dd:ee:ff", null))
        assertFalse(CarMac.same(null, null))
    }

    @Test
    fun debounceFiresOnlyAfterDelay() {
        var now = 1_000L
        val d = AutoOffDebounce(10_000L) { now }
        assertFalse(d.fire())      // не взведён
        d.arm()
        assertTrue(d.pending)
        now += 9_999L
        assertFalse(d.fire())
        assertTrue(d.pending)      // рано: остаётся взведённым
        now += 1L
        assertTrue(d.fire())
        assertFalse(d.pending)
        assertFalse(d.fire())      // срабатывает один раз
    }

    @Test
    fun debounceCancelledByReconnect() {
        var now = 0L
        val d = AutoOffDebounce(10_000L) { now }
        d.arm()
        now += 5_000L
        d.cancel()                 // пришёл ACL_CONNECTED
        now += 60_000L
        assertFalse(d.fire())
        assertFalse(d.pending)
    }

    @Test
    fun debounceBurstRearmsFromLastDisconnect() {
        // всплески ACL у ГУ: каждый новый DISCONNECTED сдвигает срок
        var now = 0L
        val d = AutoOffDebounce(10_000L) { now }
        d.arm()
        now += 7_000L
        d.arm()
        now += 7_000L              // 14 с от первого, 7 с от второго
        assertFalse(d.fire())
        now += 3_000L
        assertTrue(d.fire())
    }

    @Test
    fun waitingDebounceIsLongerThanSessionDebounce() {
        // 01 R3: пока ждём ГУ, BT может мигнуть вместе с радио ГУ; в сессии и вне ожидания - прежние 10 с
        assertEquals(30_000L, AutoOffPolicy.debounceMs(waiting = true))
        assertEquals(10_000L, AutoOffPolicy.debounceMs(waiting = false))
        var now = 0L
        val d = AutoOffDebounce(10_000L) { now }
        d.arm(AutoOffPolicy.debounceMs(waiting = true))
        now += 12_000L             // лог 12-11: BT вернулся через 12 с - прежний отбой уже сработал бы
        assertFalse(d.fire())
        now += 18_000L
        assertTrue(d.fire())
    }

    @Test
    fun autoOffDeferredWhileCarNetworkIsUpOrJustLost() {
        // сеть машины выдана: машина включена, BT мигнул - перепроверить через 5 с
        assertEquals(5_000L, AutoOffPolicy.deferMs(netAvailable = true, sinceNetLostMs = null, deferredMs = 0L))
        // сеть пропала 10 с назад (лог 12-11: car-lost за 10 с до отбоя) - ждём остаток 30 с
        assertEquals(20_000L, AutoOffPolicy.deferMs(netAvailable = false, sinceNetLostMs = 10_000L, deferredMs = 0L))
        // пропала давно или не терялась и не выдана - гасим как раньше
        assertNull(AutoOffPolicy.deferMs(netAvailable = false, sinceNetLostMs = 30_000L, deferredMs = 0L))
        assertNull(AutoOffPolicy.deferMs(netAvailable = false, sinceNetLostMs = null, deferredMs = 0L))
    }

    @Test
    fun autoOffDeferralIsBounded() {
        // машина ушла, а сеть почему-то числится выданной: не дольше 5 мин
        assertNull(AutoOffPolicy.deferMs(netAvailable = true, sinceNetLostMs = null, deferredMs = AutoOffPolicy.MAX_DEFER_MS))
        assertEquals(1_000L, AutoOffPolicy.deferMs(netAvailable = true, sinceNetLostMs = null, deferredMs = AutoOffPolicy.MAX_DEFER_MS - 1_000L))
        assertEquals(2_000L, AutoOffPolicy.deferMs(netAvailable = false, sinceNetLostMs = 1_000L, deferredMs = AutoOffPolicy.MAX_DEFER_MS - 2_000L))
    }

    @Test
    fun minIntervalLimitsRate() {
        var now = 5_000L
        val m = MinInterval(60_000L) { now }
        assertTrue(m.tryAcquire())
        now += 59_999L
        assertFalse(m.tryAcquire())
        now += 1L
        assertTrue(m.tryAcquire())
        assertEquals(false, m.tryAcquire())
    }

    /** Все условия выполнены; тесты по одному ломают по условию. */
    private fun request(
        carWifiSet: Boolean = true,
        waiting: Boolean = true,
        session: Boolean = false,
        usb: Boolean = false,
        requesting: Boolean = false,
        waitedMs: Long = CAR_NET_DELAY_MS,
        sixOfSix: Boolean = false,
        wifiDirect: Boolean = false,
    ) = CarNetPolicy.shouldRequest(carWifiSet, waiting, session, usb, requesting, waitedMs, sixOfSix, wifiDirect)

    @Test
    fun carNetRequestedAfterDelayWhileWaiting() {
        assertTrue(request())
        assertTrue(request(waitedMs = CAR_NET_DELAY_MS + 1))
    }

    @Test
    fun carNetNotRequestedBeforeDelay() {
        assertFalse(request(waitedMs = CAR_NET_DELAY_MS - 1))
        assertFalse(request(waitedMs = 0))
    }

    @Test
    fun carNetDelayZeroOnlyRightAfterCarWasOnline() {
        assertEquals(CAR_NET_DELAY_MS, CarNetPolicy.delayMs(null))              // машины не было: ждём её в сети телефона
        assertEquals(0L, CarNetPolicy.delayMs(0))
        assertEquals(0L, CarNetPolicy.delayMs(11_000))                         // выдернули кабель, AA grace 8 с
        assertEquals(CAR_NET_DELAY_MS, CarNetPolicy.delayMs(CAR_RECENT_MS))
        assertEquals(CAR_NET_DELAY_MS, CarNetPolicy.delayMs(-1))              // часы назад: как не было
    }

    @Test
    fun carNetDelayZeroWhenCarConnectedByBluetooth() {
        assertEquals(0L, CarNetPolicy.delayMs(null, carBtNear = true))         // холодный старт, машина по BT рядом
        assertEquals(0L, CarNetPolicy.delayMs(CAR_RECENT_MS * 10, carBtNear = true))
        assertEquals(CAR_NET_DELAY_MS, CarNetPolicy.delayMs(null, carBtNear = false))
        assertEquals(0L, CarNetPolicy.delayMs(null, carNetProven = true))      // ГУ уже приходила через свою сеть
        assertEquals("wpa2", CarSecPolicy.first(null, hasPass = true))
        assertEquals("wpa3", CarSecPolicy.first("wpa3", hasPass = true))
        assertEquals("open", CarSecPolicy.first("wpa2", hasPass = false))
        assertTrue(CarSecPolicy.retryWpa3(null, "wpa2", hasPass = true))         // защита ещё не известна: пробуем WPA3
        assertFalse(CarSecPolicy.retryWpa3("wpa2", "wpa2", hasPass = true))     // WPA2 уже удавался: машины просто нет в эфире
        assertFalse(CarSecPolicy.retryWpa3(null, "wpa3", hasPass = true))
        // HOG: WPA3 недавно уже пробовали - не повторяем раньше чем через 10 минут
        assertFalse(CarSecPolicy.retryWpa3(null, "wpa2", hasPass = true, sinceWpa3Ms = 60_000L))
        assertTrue(CarSecPolicy.retryWpa3(null, "wpa2", hasPass = true, sinceWpa3Ms = CarSecPolicy.WPA3_RETRY_GAP_MS))
        assertEquals(CAR_NET_DELAY_MS, CarNetPolicy.delayMs(CAR_RECENT_MS, carNetProven = false))
    }

    @Test
    fun carNetRetriedWhileHeadUnitWifiIsNotUpYet() {
        assertEquals(CAR_NET_RETRY_MS, CarNetPolicy.retryDelayMs(0, "no-network"))
        assertEquals(CAR_NET_RETRY_MS, CarNetPolicy.retryDelayMs(CAR_NET_RETRY_MAX - 1, "no-network"))
        assertNull(CarNetPolicy.retryDelayMs(CAR_NET_RETRY_MAX, "no-network"))       // хватит: подсказка
        assertNull(CarNetPolicy.retryDelayMs(0, "error:IllegalArgumentException"))     // кривой пароль повтором не лечится
    }

    @Test
    fun carNetRequestedAtOnceWithZeroDelay() {
        assertTrue(CarNetPolicy.shouldRequest(true, true, false, false, false, 0, false, false, delayMs = 0))
        assertFalse(CarNetPolicy.shouldRequest(true, true, true, false, false, 0, false, false, delayMs = 0))
        assertFalse(CarNetPolicy.shouldRequest(true, true, false, false, false, 0, false, true, delayMs = 0))
    }

    @Test
    fun carNetNotRequestedWithoutCarWifi() {
        assertFalse(request(carWifiSet = false))
    }

    @Test
    fun carNetNotRequestedWhenNotWaiting() {
        assertFalse(request(waiting = false))
    }

    @Test
    fun carNetNotRequestedDuringAnySession() {
        assertFalse(request(session = true))
        assertFalse(request(usb = true))
        assertFalse(request(session = true, usb = true))
    }

    @Test
    fun carNetNotRequestedTwiceOrAfterSixOfSix() {
        assertFalse(request(requesting = true))
        assertFalse(request(sixOfSix = true))
    }

    @Test
    fun carNetNotRequestedForWifiDirectCar() {
        assertFalse(request(wifiDirect = true))
        assertFalse(request(wifiDirect = true, waitedMs = CAR_NET_DELAY_MS * 10))
    }

    @Test
    fun carNetReleasedWhenWaitingStopsOrServiceDies() {
        assertTrue(CarNetPolicy.shouldRelease(CarNetEvent.AUTO_OFF))
        assertTrue(CarNetPolicy.shouldRelease(CarNetEvent.STOP))
        assertTrue(CarNetPolicy.shouldRelease(CarNetEvent.USB_WINS))
        assertTrue(CarNetPolicy.shouldRelease(CarNetEvent.DESTROY))
    }

    @Test
    fun carNetHeldAcrossSessions() {
        assertFalse(CarNetPolicy.shouldRelease(CarNetEvent.SESSION_START))
        assertFalse(CarNetPolicy.shouldRelease(CarNetEvent.SESSION_END))
    }

    @Test
    fun pendingCarNetCancelledWhenWirelessSessionCameOverAnotherLan() {
        assertTrue(CarNetPolicy.releaseOnSessionStart(wireless = true, requesting = true))      // 21:43: Wi-Fi дома
        assertFalse(CarNetPolicy.releaseOnSessionStart(wireless = true, requesting = false))    // сессия по сети машины
        assertFalse(CarNetPolicy.releaseOnSessionStart(wireless = false, requesting = true))    // USB: USB_WINS
    }

    /** Все условия выполнены; тесты по одному ломают по условию. */
    private fun btHint(
        waiting: Boolean = true,
        session: Boolean = false,
        waitedMs: Long = BT_HINT_MS,
        accepts: Int = 0,
        targetInfo: Boolean = false,
        carBt: Boolean = true,
        mode: CarConnMode = CarConnMode.UNKNOWN,
        shown: Boolean = false,
    ) = BtReconnectHint.shouldShow(waiting, session, waitedMs, accepts, targetInfo, carBt, mode, shown)

    @Test
    fun btHintNotShownAfterTargetInfo() {
        assertFalse(btHint(targetInfo = true))
        assertFalse(btHint(targetInfo = true, mode = CarConnMode.BT_CARLIFE, waitedMs = BT_HINT_MS * 10))
    }

    @Test
    fun btHintShownWhenCarConnectedButSilent() {
        assertTrue(btHint())
        assertTrue(btHint(waitedMs = BT_HINT_MS + 1))
        assertTrue(btHint(mode = CarConnMode.BT_CARLIFE))
    }

    @Test
    fun btHintNotShownBeforeDelay() {
        assertFalse(btHint(waitedMs = BT_HINT_MS - 1))
    }

    @Test
    fun btHintNotShownWhenNotWaitingOrSessionRunning() {
        assertFalse(btHint(waiting = false))
        assertFalse(btHint(session = true))
    }

    @Test
    fun btHintNotShownAfterCarAccepted() {
        assertFalse(btHint(accepts = 1))
    }

    @Test
    fun btHintNotShownWithoutCarBluetooth() {
        assertFalse(btHint(carBt = false))
    }

    @Test
    fun btHintNotShownForHotspotCar() {
        assertFalse(btHint(mode = CarConnMode.HOTSPOT))
    }

    @Test
    fun btHintShownOncePerWait() {
        assertFalse(btHint(shown = true))
    }

    @Test
    fun presenceEventsMapToNearAndGone() {
        assertEquals(CarPresence.NEAR, CarPresencePolicy.of(2))      // EVENT_BT_CONNECTED
        assertEquals(CarPresence.NEAR, CarPresencePolicy.of(0))      // EVENT_BLE_APPEARED
        assertEquals(CarPresence.GONE, CarPresencePolicy.of(3))      // EVENT_BT_DISCONNECTED
        assertEquals(CarPresence.GONE, CarPresencePolicy.of(1))      // EVENT_BLE_DISAPPEARED
        assertEquals(CarPresence.IGNORE, CarPresencePolicy.of(6))    // EVENT_ASSOCIATION_REMOVED
        assertEquals(CarPresence.IGNORE, CarPresencePolicy.of(4))    // self-managed: не наш случай
    }

    @Test
    fun huRebootNeedsBothRadiosWithinFiveSecondsOnce() {
        assertTrue(HuReboot.together(btGoneAt = 10_000, netLostAt = 13_000, countedAt = 0))
        assertTrue(HuReboot.together(btGoneAt = 15_000, netLostAt = 10_000, countedAt = 0))
        assertFalse(HuReboot.together(btGoneAt = 10_000, netLostAt = 15_001, countedAt = 0))
        assertFalse(HuReboot.together(btGoneAt = 0, netLostAt = 1_000, countedAt = 0))
        // засчитанная пара второй раз не считается; новая потеря после неё - считается
        assertFalse(HuReboot.together(btGoneAt = 10_000, netLostAt = 13_000, countedAt = 13_000))
        assertTrue(HuReboot.together(btGoneAt = 20_000, netLostAt = 13_000 + 9_000, countedAt = 13_000))
        // строка - только если машина вернулась: выключение зажигания в конце поездки перезагрузкой не считается
        assertTrue(HuReboot.returned(dropAt = 10_000, nowMs = 40_000))
        assertFalse(HuReboot.returned(dropAt = 10_000, nowMs = 10_000 + HuReboot.BACK_MS + 1))
        assertFalse(HuReboot.returned(dropAt = 0, nowMs = 40_000))
    }
}
