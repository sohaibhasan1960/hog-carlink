package com.yegorkapomidorka.headswap.aa

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Держит AA-сессию моста: подключается к серверу ГУ, при отказе (connection refused) повторяет раз в
 * 3 с, при завершении сессии сообщает ядру и переподключается. Сервер ГУ включает и перезапускает пользователь.
 */
class AaConnector(
    private val core: AaBridgeCore,
    private val creds: AapCredentials,
    private val log: (String, Boolean) -> Unit,
    private val options: () -> AapOptions = { AapOptions() },
    private val retryMs: Long = 3000,
    private val failures: ServerFailures = AaState.serverFailures,
    private val sessionFactory: ((AaVideoSink, AapOptions, (String, Boolean) -> Unit, (String, Boolean) -> Unit) -> AapSession)? = null,
    /** HOG: смена набора сертификатов после отказов в TLS ([CertFailover]); null - не переключаем. */
    private val failover: CertFailover? = null,
    /** Загрузить другой встроенный набор; null - не загрузился, остаёмся на текущем. */
    private val credsFor: (String) -> AapCredentials? = { null },
    /** Набор сменился: сохранить выбор и показать пользователю. */
    private val onCertSwitched: (String) -> Unit = {},
) : AaLifecycle {
    @Volatile private var activeCreds = creds
    private val factory = sessionFactory ?: { sink, o, lg, end -> AapSession(activeCreds, sink, o, lg, onEnd = end) }
    @Volatile private var stopping = false
    @Volatile private var current: AapSession? = null
    private var thread: Thread? = null
    @Volatile var attempts = 0
        private set

    override fun start() {
        val t = Thread({ loop() }, "aa-connector")
        t.isDaemon = true
        thread = t
        t.start()
    }

    /** Корректно закрыть AA (ByeBye, EOF, close) и завершить нить; onDone вызывается из отдельной нити. */
    fun stop() = stop {}

    override fun stop(onDone: () -> Unit) {
        stopping = true
        current?.requestStop("мост остановлен")
        val t = thread
        Thread({
            try {
                t?.join(10_000)
            } catch (_: InterruptedException) {
            }
            onDone()
        }, "aa-connector-stop").start()
    }

    /** Подряд идущие подключения, закрытые AA до установления сессии (connect+EOF). */
    @Volatile var bareEofs = 0
        private set

    private fun bareEofBackoffMs(n: Int): Long =
        if (n <= 0) retryMs else minOf(retryMs shl minOf(n - 1, 4), BARE_EOF_BACKOFF_MAX_MS).coerceAtLeast(retryMs)

    private fun loop() {
        failures.reset()      // отказы прошлой поездки в эту не переносим
        try {
            connectLoop()
        } finally {
            failures.reset()
        }
    }

    private fun connectLoop() {
        var unavailableLogged = false
        var serverDownShown = false          // HOG: уведомление «сервер ГУ остановлен» на телефоне уже показано
        var serverDownShownAt = 0L
        // решение о звуке зависит от FEATURE_CONFIG ГУ (BT-режим): ждём его до 2.5 с перед первым подключением
        if (core.usbAudioEnabled && core.expectFeatureConfig) {
            var waited = 0
            while (!core.featureConfigSeen && waited < 2500 && !stopping) {
                Thread.sleep(50)
                waited += 50
            }
            log("BRIDGE FEATURE_CONFIG ${if (core.featureConfigSeen) "получен" else "не пришёл за $waited мс"}, звук по USB: ${core.audioViaUsb}", true)
        }
        while (!stopping) {
            // ручная проба сервера (AaServerCheck, кнопка в «Для разработчиков») не должна держать сервер 5277, когда подключаемся мы
            AaServerCheck.beforeBridgeConnect { stopping }
            if (stopping) break      // Стоп мог прийти за время ожидания: подключаться уже нельзя, сессию на handshake не оборвать штатно
            val ended = CountDownLatch(1)
            var endReason = ""
            core.onAaConnecting()
            attempts++
            val s = factory(core, options(), log) { reason, _ ->
                endReason = reason
                ended.countDown()
            }
            current = s
            core.peer = s
            s.start()
            var establishedNoted = false
            while (!ended.await(500, TimeUnit.MILLISECONDS)) {
                if (stopping) s.requestStop("мост остановлен")
                core.tick()
                // пассивная диагностика для главного экрана: сессия установилась - сервер жив, прежние отказы не в счёт
                if (s.established) {
                    if (!establishedNoted) failures.onEstablished()
                    if (serverDownShown) {
                        serverDownShown = false
                        core.onServerDown(false)
                    }
                    establishedNoted = true
                } else if (s.connected) {
                    failures.onTcpAccepted()
                }
            }
            core.peer = null
            current = null
            failover?.onResult(s.established, endReason)?.let { set ->
                val next = credsFor(set)
                if (next == null) {
                    log("BRIDGE СЕРТИФИКАТ: телефон отверг '${activeCreds.certSet}', а набор '$set' не загрузился - остаюсь", true)
                } else {
                    log("BRIDGE СЕРТИФИКАТ: автопереключение '${activeCreds.certSet}' -> '$set': телефон ${CertFailover.REJECTS} раза подряд отверг его в TLS ($endReason)", true)
                    activeCreds = next
                    onCertSwitched(set)
                }
            }
            when {
                s.established -> {
                    if (!establishedNoted) failures.onEstablished()
                    // сессия закончилась: ближайшие секунды отказ порта - норма, AA его снова поднимает
                    failures.onSessionEnded()
                }
                !s.connected && endReason.startsWith(REFUSED_REASON) -> failures.onRefused()
                s.connected && endReason.startsWith(AapSession.NO_VERSION_RESPONSE_REASON) -> failures.onNoVersionResponse()
                else -> failures.reset()
            }
            // на ГУ «Запустите сервер ГУ» только когда он правда не отвечает; короткий отказ после ByeBye - «Подключаю»
            if (failures.needsStart()) {
                core.showStatus(AaBridgeCore.TEXT_START_SERVER)
                // HOG: и на телефоне - уведомление с кнопкой в настройки AA; сервер всё ещё молчит - напомнить снова раз в
                // SERVER_NOTICE_REPEAT_MS (нажатое уведомление закрывается само, а запуск мог не удаться, ревью п.22)
                val nowMs = System.nanoTime() / 1_000_000
                if (serverNoticeDue(serverDownShown, serverDownShownAt, nowMs)) {
                    serverDownShown = true
                    serverDownShownAt = nowMs
                    core.onServerDown(true)
                }
            }
            if (!s.connected) {
                if (!unavailableLogged) {
                    log("BRIDGE сервер ГУ Android Auto недоступен (connection refused), повторяю каждые ${retryMs / 1000.0} с", true)
                    unavailableLogged = true
                }
                AaState.status = AaState.ST_REFUSED
            } else {
                unavailableLogged = false
                log("BRIDGE AA-сессия завершена (established=${s.established}, video=${s.videoStarted})", true)
                AaState.status = AaState.ST_AA_DROPPED
                core.onAaEnded(s.established)
                if (s.established) {
                    bareEofs = 0
                } else {
                    // сервер принял TCP и сразу закрыл (h224): он жив, частые повторы лишь выкидывают AA на экран. Ждём дольше.
                    bareEofs++
                }
            }
            var left = if (s.connected && !s.established) bareEofBackoffMs(bareEofs) else retryMs
            var sinceTick = 0L
            while (left > 0 && !stopping) {
                Thread.sleep(minOf(left, 100))
                left -= 100
                // HOG: обслуживание ядра и без сессии AA (сервер ГУ молчит): выход мусхафа по скорости, отключение
                // GPS и статистика иначе замирали на всё время ожидания сервера (ревью 2026-12-03, п.18)
                sinceTick += 100
                if (sinceTick >= 500) {
                    sinceTick = 0
                    core.tick()
                }
            }
        }
    }

    companion object {
        /** Потолок паузы между подключениями после голых EOF: 3, 6, 12, 24, 30 с. */
        const val BARE_EOF_BACKOFF_MAX_MS = 30_000L

        /** Причина конца сессии при ECONNREFUSED (другие сбои connect - таймаут, EPERM - отказом сервера не считаем). */
        private const val REFUSED_REASON = AapSession.UNAVAILABLE_REASON + "ConnectException"
        /** HOG: повтор уведомления «сервер ГУ остановлен», пока сервер молчит (ревью п.22). */
        const val SERVER_NOTICE_REPEAT_MS = 3 * 60_000L

        /** HOG: пора ли (снова) показать «сервер ГУ остановлен»: ещё не показано или прошло [SERVER_NOTICE_REPEAT_MS] (ревью п.28). */
        fun serverNoticeDue(shown: Boolean, shownAtMs: Long, nowMs: Long): Boolean =
            !shown || nowMs - shownAtMs >= SERVER_NOTICE_REPEAT_MS
    }
}
