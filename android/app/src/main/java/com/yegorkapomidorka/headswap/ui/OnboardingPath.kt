package com.yegorkapomidorka.headswap.ui

import com.yegorkapomidorka.headswap.aa.BridgeMode

/**
 * Какие шаги онбординга идут для выбранного режима и в каком порядке. Без Android: проверяется тестами.
 * HOG CarLink (обзор 12-12, ADR 0045): путь = голова режима + «как подключается машина» (03 R4) + шаги этого способа
 * (+ «Локальная сеть» на Android 17+, 03 R5) + проверка пробуждения в режиме установки (01 R5 / 03 R6) + «Проверить
 * подключение» на пути Android Auto (03 R1).
 */
object OnboardingPath {
    /** Android Auto: шаги до вопроса о подключении. */
    val AA_HEAD = listOf(
        StepId.AA_DEV, StepId.AA_UNKNOWN, StepId.AUTOSTART, StepId.NOTIF, StepId.BACKGROUND,
        StepId.MIC, StepId.BLUETOOTH, StepId.LOCATION,
    )

    /**
     * Свой лаунчер: режим разработчика и активация, дальше общие шаги без сервера ГУ Android Auto. Уведомления до
     * активации: код сопряжения вводится в уведомлении, иначе запрос разрешения всплывает посреди шага активации.
     */
    val LAUNCHER_HEAD = listOf(
        StepId.DEVMODE, StepId.NOTIF, StepId.ACTIVATE, StepId.BACKGROUND,
        StepId.MIC, StepId.BLUETOOTH, StepId.LOCATION,
    )

    /** Путь Android Auto по умолчанию (сеть машины, без Android 17, без режима установки). */
    val AA: List<StepId> get() = body(BridgeMode.ANDROID_AUTO, ConnKind.DEFAULT, sdk = 0, install = false)

    val LAUNCHER: List<StepId> get() = body(BridgeMode.DESKTOP, ConnKind.DEFAULT, sdk = 0, install = false)

    /** Шаги, которые бывают только на пути лаунчера. */
    private val LAUNCHER_ONLY = setOf(StepId.DEVMODE, StepId.ACTIVATE)

    /** С этого API нужен ACCESS_LOCAL_NETWORK (Android 17). */
    const val LOCAL_NET_SDK = 37

    /** Шаги способа подключения после вопроса о нём. */
    fun connSteps(conn: ConnKind, sdk: Int): List<StepId> {
        val lan = if (conn.wireless && sdk >= LOCAL_NET_SDK) listOf(StepId.LOCAL_NET) else emptyList()
        return when (conn) {
            ConnKind.CAR_WIFI -> lan + listOf(StepId.CAR_WIFI, StepId.CAR_PICK)
            ConnKind.HOTSPOT, ConnKind.WIFI_DIRECT -> lan + listOf(StepId.CAR_PICK)
            ConnKind.CABLE -> listOf(StepId.FIRST)
        }
    }

    /** Путь без выбора режима. */
    fun body(mode: BridgeMode, conn: ConnKind, sdk: Int, install: Boolean): List<StepId> {
        val head = if (mode == BridgeMode.DESKTOP) LAUNCHER_HEAD else AA_HEAD
        val wake = if (install && conn.wireless) listOf(StepId.WAKE) else emptyList()
        // «Проверить подключение» - полным рукопожатием с сервером ГУ Android Auto (ADR 0003): у лаунчера его нет
        val tryStep = if (mode == BridgeMode.DESKTOP) emptyList() else listOf(StepId.TRY)
        return head + StepId.CONN + connSteps(conn, sdk) + wake + tryStep
    }

    /** Путь целиком; выбор режима первым, если режим «Свой лаунчер» вообще доступен (Android 13+). */
    fun full(
        mode: BridgeMode,
        desktopSupported: Boolean,
        conn: ConnKind = ConnKind.DEFAULT,
        sdk: Int = 0,
        install: Boolean = false,
    ): List<StepId> = (if (desktopSupported) listOf(StepId.MODE) else emptyList()) + body(mode, conn, sdk, install)

    /** Отладка (--es step devmode|activate): шаг лаунчера открывается и при сохранённом Android Auto, сами настройки не трогаем. */
    fun modeFor(stored: BridgeMode, startAt: StepId?): BridgeMode =
        if (startAt in LAUNCHER_ONLY) BridgeMode.DESKTOP else stored

    /**
     * Очередь показа: при первом прохождении выполненные шаги пропускаются (режим разработчика уже включён, активация уже есть,
     * выбор режима уже сделан), при повторном показываются все. [keep] остаётся в очереди, даже если выполнен.
     */
    fun queue(
        mode: BridgeMode,
        desktopSupported: Boolean,
        showAll: Boolean,
        isDone: (StepId) -> Boolean,
        keep: StepId? = null,
        conn: ConnKind = ConnKind.DEFAULT,
        sdk: Int = 0,
        install: Boolean = false,
    ): List<StepId> =
        full(mode, desktopSupported, conn, sdk, install).filter { showAll || it == keep || !isDone(it) }

    /** «Шаг n из N» для шага [id] в списке [ids]; нет в списке - первый. */
    fun progress(ids: List<StepId>, id: StepId): Pair<Int, Int> = (ids.indexOf(id) + 1).coerceAtLeast(1) to ids.size
}
