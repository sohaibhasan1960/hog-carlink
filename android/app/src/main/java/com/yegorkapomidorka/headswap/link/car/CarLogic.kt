package com.yegorkapomidorka.headswap.link.car

/** Чистая логика автостарта по Bluetooth машины, без android.*: проверяется JVM-тестами. */
object CarMac {
    /** Один и тот же адрес? Регистр не важен (CDM отдаёт MAC строчными, BluetoothDevice - заглавными), null никогда не равен. */
    fun same(a: String?, b: String?): Boolean = a != null && b != null && a.equals(b, ignoreCase = true)
}

/**
 * Debounce отключения машины: ГУ при переподключении даёт всплески ACL_DISCONNECTED/ACL_CONNECTED (в логе Vezel 5 циклов за 7 с),
 * гасить ожидание сразу нельзя. [arm] запускает отсчёт (повторный - сдвигает), [cancel] снимает (пришёл ACL_CONNECTED),
 * [fire] по таймеру отвечает, пора ли гасить: срок вышел и отмены не было; срабатывает один раз. Нить одна (главная).
 */
class AutoOffDebounce(private val delayMs: Long, private val clock: () -> Long) {
    private var dueAt = -1L

    val pending: Boolean get() = dueAt >= 0

    /** HOG (01 R3): срок можно задать явно - во время ожидания он длиннее ([AutoOffPolicy.debounceMs]). */
    fun arm(ms: Long = delayMs) {
        dueAt = clock() + ms
    }

    fun cancel() {
        dueAt = -1L
    }

    fun fire(): Boolean {
        if (dueAt < 0 || clock() < dueAt) return false
        dueAt = -1L
        return true
    }
}

/**
 * HOG CarLink (обзор 12-12, 01 R3, ADR 0044): потеря Bluetooth во время ожидания ГУ - не уход машины, пока жива её Wi-Fi.
 * Лог 2026-12-11 21:44: BT и Wi-Fi машины упали вместе (ГУ перезапускала радио), отбой через 10 с снял ожидание и сеть
 * машины, BT вернулся через 2 с, вход в сеть занял 28 с вместо 10. Чистая логика, время снаружи.
 */
object AutoOffPolicy {
    /** Отбой во время сессии и вне ожидания: как раньше. */
    const val DEBOUNCE_MS = 10_000L
    /** Отбой, пока ждём ГУ без сессии. */
    const val WAIT_DEBOUNCE_MS = 30_000L
    /** Сеть машины пропала недавно (ГУ перезапускает радио): ещё столько не гасим. */
    const val NET_GRACE_MS = 30_000L
    /** Пока сеть машины выдана, перепроверяем так часто. */
    const val RECHECK_MS = 5_000L
    /** Предел откладывания от первого срока отбоя: дальше гасим как раньше, что бы ни было с сетью. */
    const val MAX_DEFER_MS = 5 * 60_000L

    fun debounceMs(waiting: Boolean): Long = if (waiting) WAIT_DEBOUNCE_MS else DEBOUNCE_MS

    /**
     * HOG (ADR 0085): уход машины по Bluetooth гасит ожидание по воздуху, если его начал Bluetooth машины
     * ([autoStarted]) или в этом ожидании уже шла сессия с машиной ([hadSession]). Ручной запуск без сессии - как раньше,
     * его не гасит (ждём машину, BT мигает). Лог 2026-12-14 06:42 и 16:20: ручной запуск, поездка, выход - `auto-off
     * stopped=false`, и сервис слушал ещё 600 с.
     */
    fun stopsWait(autoStarted: Boolean, hadSession: Boolean): Boolean = autoStarted || hadSession

    /**
     * Сессия по воздуху закрылась: ожидание заново не начинаем, только если отбой по BT уже сработал во время сессии
     * ([autoMode] снят). Авторежим - как раньше; ручной запуск - только если отбой пришёл именно во время этой сессии
     * ([btLeftDuringSession]): у ручного запуска [autoMode] ложен с самого начала, и обрыв посреди поездки при машине
     * рядом должен снова ждать машину.
     */
    fun stopAfterSession(autoStarted: Boolean, autoMode: Boolean, hadSession: Boolean, btLeftDuringSession: Boolean): Boolean =
        !autoMode && (autoStarted || (hadSession && btLeftDuringSession))

    /**
     * Срок отбоя вышел, сессии нет, идёт ожидание. null - гасить сейчас; иначе через сколько перепроверить.
     * [netAvailable] - сеть машины выдана; [sinceNetLostMs] - сколько прошло с её потери (null - не терялась в это ожидание);
     * [deferredMs] - сколько уже откладываем.
     */
    fun deferMs(netAvailable: Boolean, sinceNetLostMs: Long?, deferredMs: Long): Long? {
        if (deferredMs >= MAX_DEFER_MS) return null
        val left = MAX_DEFER_MS - deferredMs
        if (netAvailable) return minOf(RECHECK_MS, left)
        if (sinceNetLostMs != null && sinceNetLostMs in 0 until NET_GRACE_MS) return minOf(NET_GRACE_MS - sinceNetLostMs, left)
        return null
    }
}

/** Не чаще раза в [intervalMs]: чужие устройства шлют ACL постоянно, лог не засоряем. */
class MinInterval(private val intervalMs: Long, private val clock: () -> Long) {
    private var last = -1L

    fun tryAcquire(): Boolean {
        val now = clock()
        if (last >= 0 && now - last < intervalMs) return false
        last = now
        return true
    }
}

/** Какой защитой входить в сеть машины. Удачная защита запоминается ([CarWifi.sec]), дальше без перебора: одна сеть - один MAC. */
object CarSecPolicy {
    fun first(remembered: String?, hasPass: Boolean): String = when {
        !hasPass -> "open"
        remembered == "wpa3" -> "wpa3"
        else -> "wpa2"
    }

    /** Повтор WPA3 после неудачи WPA2 - только пока удачная защита неизвестна (иначе машина просто не в эфире). */
    fun retryWpa3(remembered: String?, tried: String, hasPass: Boolean, sinceWpa3Ms: Long? = null): Boolean =
        hasPass && tried == "wpa2" && remembered == null && (sinceWpa3Ms == null || sinceWpa3Ms !in 0 until WPA3_RETRY_GAP_MS)

    /** HOG: WPA3 после WPA2 для новой машины - не чаще раза в 10 минут: каждая попытка - лишний поиск сети (ревью п.11). */
    const val WPA3_RETRY_GAP_MS = 10 * 60_000L
}

/** Через сколько ожидания по Wi-Fi без 6/6 просим вход в сеть машины (до этого ГУ может успеть сама прийти в сеть телефона). */
const val CAR_NET_DELAY_MS = 15_000L

/**
 * Машина была на связи (сессия USB/воздух, сеть машины) не дольше этого назад: сеть машины просим сразу, без
 * [CAR_NET_DELAY_MS]. Выдернули кабель, оборвался Wi-Fi: машина рядом, ждать её в сети телефона незачем (лог Павла
 * 2026-10-17: 15 с тишины на каждом переключении провод -> воздух).
 */
const val CAR_RECENT_MS = 60_000L

/** Сколько система ищет сеть машины и ждёт одобрения; не нашла - подсказка про Wi-Fi вручную. */
const val CAR_NET_TIMEOUT_MS = 90_000L

/**
 * HOG CarLink: повторы запроса сети машины после onUnavailable. Одобренный запрос Android 16 (WifiNetworkFactory,
 * USER_APPROVED_SCAN_RETRY_MAX) сканирует только 3 раза (~30 с) и снимается, если точки ГУ ещё нет в эфире: при запуске
 * по Bluetooth ГУ часто поднимает Wi-Fi позже. Без повтора автостарт на этом останавливался.
 */
const val CAR_NET_RETRY_MAX = 10
const val CAR_NET_RETRY_MS = 5_000L

/** HOG CarLink: ACL и CDM о появлении машины приходят пачкой; перезапуск запроса сети - не чаще. */
const val CAR_NET_KICK_MS = 3_000L

/** Через сколько ожидания без accept на RFCOMM `carlife` подсказываем переподключить Bluetooth (ГУ открывает его только при подключении BT). */
const val BT_HINT_MS = 15_000L

/** Как выбранная машина подключается по воздуху; привязано к её Bluetooth-адресу (см. CarProfile). */
enum class CarConnMode {
    UNKNOWN,
    /** ГУ присылала TARGET_INFO по Bluetooth: Wi-Fi Direct, телефон входит в её группу. */
    BT_CARLIFE,
    /** 6/6 поднялись с пира из подсети маяка, без Wi-Fi Direct. */
    HOTSPOT,
}

/** События, при которых решается судьба запроса сети машины. */
enum class CarNetEvent { AUTO_OFF, STOP, USB_WINS, DESTROY, SESSION_START, SESSION_END }

/** Чистая логика запроса сети машины, без android.*: проверяется JVM-тестами. */
object CarNetPolicy {
    /**
     * HOG (улучшение №3, 2026-12-03): сколько ждать сети машины, прежде чем пускать ГУ через домашний Wi-Fi телефона.
     * Сессия через дом рвётся при выезде (журнал 26.11: 31 с без связи); сеть машины ([CarWifi.proven]) её не рвёт.
     */
    const val PREFER_CAR_NET_MS = 20_000L

    /**
     * Пускать ли ГУ через Wi-Fi-сеть телефона (не машины) сейчас: сеть машины не задана, не проверена, сейчас не
     * запрашивается (Wi-Fi Direct, ошибка запроса, повторы кончились) или ждали её достаточно.
     */
    fun staLanAllowed(carNetSet: Boolean, carNetProven: Boolean, waitedMs: Long, carNetRequested: Boolean = true): Boolean =
        !carNetSet || !carNetProven || !carNetRequested || waitedMs >= PREFER_CAR_NET_MS

    /** HOG: паузы перед повтором после отказа ожидания раньше срока в авторежиме; null - повторы исчерпаны, сдаёмся. */
    val EARLY_FAIL_RETRY_MS = longArrayOf(5_000L, 15_000L, 30_000L)
    fun earlyFailRetryMs(done: Int): Long? = EARLY_FAIL_RETRY_MS.getOrNull(done)

    /**
     * Пора ли слать запрос: сеть машины задана, идёт ожидание по Wi-Fi (авто или ручное), никакой сессии (ни USB, ни
     * воздух) и 6/6 ещё нет, запрос не висит и не выдан, с начала ожидания прошло не меньше [delayMs].
     * Wi-Fi Direct-машине ([wifiDirectCar]) сеть не запрашиваем: телефон входит в группу ГУ, а запрос только мешает.
     */
    fun shouldRequest(
        carWifiSet: Boolean,
        autoOrManualWaiting: Boolean,
        sessionActive: Boolean,
        usbActive: Boolean,
        alreadyRequesting: Boolean,
        waitedMs: Long,
        sixOfSixReady: Boolean,
        wifiDirectCar: Boolean,
        delayMs: Long = CAR_NET_DELAY_MS,
    ): Boolean = carWifiSet && autoOrManualWaiting && !sessionActive && !usbActive && !alreadyRequesting &&
        !sixOfSixReady && !wifiDirectCar && waitedMs >= delayMs

    /**
     * Задержка запроса сети машины: 0, если машина была на связи меньше [CAR_RECENT_MS] назад ([sinceCarMs], null = не
     * была) или выбранная машина сейчас подключена по Bluetooth ([carBtNear]): она рядом и включена, ждать её в сети
     * телефона незачем (Павел 2026-10-18: первое нажатие плитки CarLife на ГУ падало «не найдено», пока шли 15 с).
     * Также 0, если 6/6 уже поднимались в сети этой машины ([carNetProven]): ГУ раздаёт свой Wi-Fi и в сеть телефона не
     * ходит, а выбрать машину по Bluetooth получается не у всех (Павел 2026-10-19: CDM падал, 15 с на каждом старте).
     */
    fun delayMs(sinceCarMs: Long?, carBtNear: Boolean = false, carNetProven: Boolean = false): Long =
        if (carBtNear || carNetProven || (sinceCarMs != null && sinceCarMs in 0 until CAR_RECENT_MS)) 0L else CAR_NET_DELAY_MS

    /**
     * Отпускать ли сеть. Остановка ожидания, кабель и смерть сервиса - да. Начало и конец беспроводной сессии - нет: сеть
     * машины держит её TCP, а после конца сессии ожидание обычно возобновляется на той же сети.
     */
    /**
     * HOG CarLink: через сколько повторить запрос после неудачи номер [attempt] (с 0), или null - не повторять. Ошибка
     * построения запроса ("error:...") не лечится повтором; после [CAR_NET_RETRY_MAX] - подсказка, как раньше.
     */
    fun retryDelayMs(attempt: Int, reason: String): Long? =
        if (reason.startsWith("error:") || attempt >= CAR_NET_RETRY_MAX) null else CAR_NET_RETRY_MS

    /**
     * HOG CarLink: сессия началась, а запрос сети машины ещё висит ([requesting], сеть не выдана) - значит ГУ пришла по
     * другой сети (лог 2026-11-22 21:43: Wi-Fi дома, ГУ в той же сети). Запрос снимаем: иначе телефон уходит в сеть
     * машины и рвёт только что поднятую сессию (через 0,36 с), а новая поднимается лишь через 1,5 мин.
     * Сеть уже выдана (AVAILABLE) - сессия идёт по ней, её держим. USB снимает запрос сам (USB_WINS).
     */
    fun releaseOnSessionStart(wireless: Boolean, requesting: Boolean): Boolean = wireless && requesting

    /** HOG: мгновенные отказы из фона считаются отдельно и не исчерпывают [CAR_NET_RETRY_MAX]; их предел - [INSTANT_RETRY_MAX]. */
    const val INSTANT_RETRY_MAX = 30
    fun instantRetryLeft(instant: Boolean, instantDone: Int): Boolean = !instant || instantDone < INSTANT_RETRY_MAX

    /**
     * HOG: метка «Wi-Fi Direct» снимается, если машина [P2P_MISS_MAX] ожиданий подряд была рядом по Bluetooth, но
     * TARGET_INFO не прислала: одна случайная посылка не должна навсегда выключать запрос сети машины (ревью п.10).
     */
    const val P2P_MISS_MAX = 2
    fun forgetWifiDirect(missesAfterThisWait: Int): Boolean = missesAfterThisWait >= P2P_MISS_MAX

    /**
     * HOG: метка машины для журнала вместо SSID: 4 hex-знака SHA-256 имени сети. По ней видно, какую из сохранённых машин
     * пробовали, а само имя сети (может содержать имя или номер машины) в журнал не попадает (ревью п.14).
     */
    fun carTag(ssid: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(ssid.toByteArray()).take(2).joinToString("") { "%02x".format(it) }

    /** HOG: вид отказа сети машины для журнала: мгновенный отказ из фона или сеть не найдена за время запроса. */
    fun missKind(instant: Boolean): String = if (instant) "bg-refused" else "not-found"

    /**
     * HOG (ADR 0092): сказать человеку, что ГУ не подняла Wi-Fi: машина рядом (Bluetooth), а сеть не нашлась за весь
     * запрос (не мгновенный отказ из фона и не ошибка построения запроса). Лог 2026-12-15 22:55: 10 мин «not-found» молча.
     */
    fun carWifiDown(instant: Boolean, reason: String, carNear: Boolean): Boolean =
        carNear && !instant && !reason.startsWith("error:")

    fun shouldRelease(event: CarNetEvent): Boolean = when (event) {
        CarNetEvent.AUTO_OFF, CarNetEvent.STOP, CarNetEvent.USB_WINS, CarNetEvent.DESTROY -> true
        CarNetEvent.SESSION_START, CarNetEvent.SESSION_END -> false
    }
}

/** Чистая логика подсказки «переподключи Bluetooth»: без android.*, проверяется JVM-тестами. */
object BtReconnectHint {
    /**
     * Показывать ли: идёт ожидание без сессии уже [BT_HINT_MS], ГУ ни разу не подключилась к RFCOMM `carlife`, хотя
     * телефон с машиной по Bluetooth соединён (Mazda открывает carlife только в момент подключения BT), а по хотспоту
     * эта машина раньше не подключалась. Один показ на ожидание. ГУ уже прислала TARGET_INFO ([targetInfoThisWait]) -
     * carlife она открыла, переподключать Bluetooth незачем.
     */
    fun shouldShow(
        waiting: Boolean,
        sessionActive: Boolean,
        waitedMs: Long,
        acceptsThisWait: Int,
        targetInfoThisWait: Boolean,
        carBtConnected: Boolean,
        mode: CarConnMode,
        alreadyShown: Boolean,
    ): Boolean = waiting && !sessionActive && waitedMs >= BT_HINT_MS && acceptsThisWait == 0 && !targetInfoThisWait &&
        carBtConnected && mode != CarConnMode.HOTSPOT && !alreadyShown
}

/** HOG CarLink: что делать с событием присутствия CDM ([CarPresenceService]). */
enum class CarPresence { NEAR, GONE, IGNORE }

/** Чистая логика событий DevicePresenceEvent (API 36), без android.*: проверяется JVM-тестами. */
object CarPresencePolicy {
    // значения DevicePresenceEvent.EVENT_*: BLE_APPEARED 0, BLE_DISAPPEARED 1, BT_CONNECTED 2, BT_DISCONNECTED 3
    fun of(event: Int): CarPresence = when (event) {
        0, 2 -> CarPresence.NEAR
        1, 3 -> CarPresence.GONE
        else -> CarPresence.IGNORE
    }
}

/**
 * HOG (ADR 0040, сводка поездки): «ГУ перезагрузилась» - Wi-Fi машины и Bluetooth пропали почти одновременно
 * (ГУ гасит оба радио разом) **и машина вернулась** в течение [BACK_MS]. Без возвращения это обычное выключение
 * зажигания в конце поездки. По отдельности потери - обычные всплески. Чистая логика.
 */
object HuReboot {
    const val WINDOW_MS = 5_000L
    const val BACK_MS = 3 * 60_000L

    /** Машина снова здесь (ACL или сеть машины) через [nowMs] - [dropAt] после пары потерь: это перезагрузка. */
    fun returned(dropAt: Long, nowMs: Long): Boolean = dropAt != 0L && nowMs >= dropAt && nowMs - dropAt <= BACK_MS

    /** Обе потери известны (не 0), разнесены не больше [WINDOW_MS] и эта пара ещё не засчитана (позже [countedAt]). */
    fun together(btGoneAt: Long, netLostAt: Long, countedAt: Long): Boolean =
        btGoneAt != 0L && netLostAt != 0L && kotlin.math.abs(btGoneAt - netLostAt) <= WINDOW_MS &&
            maxOf(btGoneAt, netLostAt) > countedAt
}
