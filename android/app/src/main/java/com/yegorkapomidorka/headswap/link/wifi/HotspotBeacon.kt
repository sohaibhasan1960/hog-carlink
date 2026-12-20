package com.yegorkapomidorka.headswap.link.wifi

import android.net.Network
import android.os.SystemClock
import com.yegorkapomidorka.headswap.link.diag.WLog
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** IPv4-интерфейс локальной сети, куда шлём маяк: хотспот телефона (ветка B) или сеть ГУ, куда вошёл телефон (C′). */
class LanIface(val name: String, val ip: Inet4Address, val prefix: Int, val broadcast: Inet4Address) {
    /** Адрес в подсети интерфейса (по нему же принимаются сокеты ГУ). */
    fun contains(a: InetAddress): Boolean {
        if (a !is Inet4Address) return false
        val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
        return (toInt(a) and mask) == (toInt(ip) and mask)
    }

    /** Узлы подсети без своего адреса, сети и broadcast; только для /24 и уже (иначе слишком много). */
    fun hosts(): List<Inet4Address> {
        if (prefix < 24 || prefix > 30) return emptyList()
        val mask = -1 shl (32 - prefix)
        val net = toInt(ip) and mask
        val n = 1 shl (32 - prefix)
        val me = toInt(ip)
        return (1 until n - 1).map { net + it }.filter { it != me }.map { fromInt(it) }
    }

    override fun toString() = "$name ${ip.hostAddress}/$prefix"

    companion object {
        fun toInt(a: Inet4Address): Int = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }

        fun fromInt(v: Int): Inet4Address = InetAddress.getByAddress(
            byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()),
        ) as Inet4Address

        /**
         * Подходит ли интерфейс для маяка. Мобильные данные (rmnet, ccmni), loopback, туннели и dummy нет;
         * p2p нет (это ветка A, как в «mix»-режиме Baidu). Остальные IPv4 с broadcast-адресом да.
         */
        fun eligibleName(name: String): Boolean =
            EXCLUDED_PREFIXES.none { name.startsWith(it) }

        /** Хотспот (а не STA): свип unicast-маяками только по ним, в домашнюю сеть через wlan0 не сыплем. */
        fun sweepName(name: String): Boolean = name != "wlan0"

        private val EXCLUDED_PREFIXES = listOf("rmnet", "ccmni", "lo", "dummy", "tun", "ppp", "p2p", "ip6tnl", "sit", "v4-", "clat")

        /** Текущие подходящие интерфейсы. */
        fun scan(): List<LanIface> {
            val out = ArrayList<LanIface>()
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                try {
                    if (!ni.isUp || ni.isLoopback || !eligibleName(ni.name)) continue
                } catch (_: SocketException) {
                    continue
                }
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address as? Inet4Address ?: continue
                    val b = ia.broadcast as? Inet4Address ?: continue
                    out += LanIface(ni.name, a, ia.networkPrefixLength.toInt(), b)
                }
            }
            return out
        }
    }
}

/** Байты ветки B: маяк телефона и ответ на опрос ГУ. */
object BeaconCodec {
    const val BEACON_PORT = 7999
    const val PROBE_PORT = 8999

    /** Что шлёт Baidu MD 8.6.7 (ConnectManager.sendHotspotUdp): ГУ берёт только адрес отправителя. */
    val BEACON: ByteArray = "CarlifeHost".toByteArray(Charsets.US_ASCII)

    /** Ответ FT/CL2AA на опрос 8999 (расширение под отдельные ГУ, в официальном MD слушателя нет). */
    val READY: ByteArray = """{"carlifehost":"carlife","status":"ready"}""".toByteArray(Charsets.US_ASCII)

    /** Опрос ГУ: датаграмма со строкой carlifehost (регистр важен, как у FT). */
    fun isProbe(data: ByteArray, len: Int): Boolean = String(data, 0, len, Charsets.ISO_8859_1).contains("carlifehost")
}

/**
 * HOG: темп маяка: после [SLOW_AFTER_MS] без подключения ГУ - в [FACTOR] раз реже.
 * Обзор 12-12 (01 R7): раньше время считалось от начала круга ожидания, а круг (10 мин) не длиннее порога - замедление
 * не наступало никогда. Теперь от начала ожидания машины (waitSince сервиса), а порог - бюджет удержания процессора
 * ([WaitWake.BUDGET_MS]): пока процессор держим ради маяка, маяк полный; бюджет кончился - реже.
 */
object BeaconPace {
    const val SLOW_AFTER_MS = WaitWake.BUDGET_MS
    const val FACTOR = 3
    fun slow(runningMs: Long): Boolean = runningMs >= SLOW_AFTER_MS
    /** От начала ожидания [sinceMs], а не от начала круга. */
    fun slowAt(nowMs: Long, sinceMs: Long): Boolean = slow(nowMs - sinceMs)
    fun intervalMs(base: Long, slow: Boolean): Long = if (slow) base * FACTOR else base
    fun sweepMs(base: Long, slow: Boolean): Long = if (slow) base * FACTOR else base
}

/**
 * Ветка B: телефон раздаёт хотспот, ГУ в нём клиент. Раз в 2 с маяк «CarlifeHost» на UDP 7999 в broadcast каждого
 * подходящего интерфейса, раз в 12 с unicast каждому адресу подсети хотспота (часть ГУ broadcast не ловит: FT, CL2AA);
 * ответчик на UDP 8999. Работает, пока ГУ не подключила 6 сокетов (stop()). Всё в WL-лог, без содержимого пакетов ГУ.
 */
class HotspotBeacon(
    private val ifaces: () -> List<LanIface> = { LanIface.scan() },
    private val intervalMs: Long = 2_000,
    private val sweepMs: Long = 12_000,
    private val beaconPort: Int = BeaconCodec.BEACON_PORT,
    private val probePort: Int = BeaconCodec.PROBE_PORT,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    /** Набор сетей изменился (включили/выключили хотспот): для статуса на экране. */
    private val onIfaces: (List<LanIface>) -> Unit = {},
    /**
     * Сеть машины, в которую вошёл телефон (WifiNetworkSpecifier): сокеты маяка и ответчика привязываются к ней, чтобы
     * пакеты не ушли в основную сеть. Свип unicast при этом выключен: сеть машины может быть на wlan1, а не на хотспотном
     * интерфейсе. Список [ifaces] вызывающий сужает до интерфейса этой сети сам. null - как раньше.
     */
    private val bindNetwork: Network? = null,
    /** HOG (01 R7): начало ожидания машины для [BeaconPace]; null - начало этого маяка (как раньше). */
    private val paceSince: (() -> Long)? = null,
    /** HOG (01 R6, опыт [BeaconExperiment]): кому ещё слать маяк напрямую каждый круг (шлюз сети машины); пусто - как раньше. */
    private val directTo: () -> List<InetAddress> = { emptyList() },
    /**
     * HOG (2026-12-18): хотспот самого телефона, пока телефон в сети машины ([bindNetwork]). Туда маяк идёт отдельным
     * непривязанным сокетом (привязанный к сети машины туда не достаёт), со свипом. Иначе ГУ, сидящая в хотспоте, телефон
     * не находит: 46 и 26 мин ожидания, tcp.timeout. Пусто - как раньше.
     */
    private val hosted: () -> List<LanIface> = { emptyList() },
) {
    private val running = AtomicBoolean(false)
    private var sender: Thread? = null
    private var responder: Thread? = null
    @Volatile private var probeSocket: DatagramSocket? = null
    @Volatile private var known: Set<String>? = null   // null: ещё не смотрели, первый опрос всегда сообщает
    /** Имена интерфейсов из [hosted] в последнем опросе: им - непривязанный сокет. */
    @Volatile private var hostedNames: Set<String> = emptySet()

    @Volatile var sent = 0L
        private set
    @Volatile var failed = 0L
        private set
    @Volatile var probes = 0L
        private set
    /** HOG (01 R6): маяков, отправленных напрямую ([directTo]). */
    @Volatile var directSent = 0L
        private set

    /** Ответчик 8999 открыт и привязан (для тестов: ждать защёлкой, а не часами). */
    internal val probeBound = CountDownLatch(1)

    /** Фактический порт ответчика (в тестах 0 = любой). -1, пока не открыт. */
    val probePortBound: Int get() = probeSocket?.localPort ?: -1

    /** Подсети, куда сейчас идёт маяк: по ним Tcp6Listener пускает ГУ. */
    @Volatile var current: List<LanIface> = emptyList()
        private set

    /** Адрес из подсети [hosted] (хотспот телефона, не сеть машины). */
    fun isHosted(a: InetAddress): Boolean {
        val h = hostedNames
        val cur = current
        // общая /24 с сетью машины (часто 192.168.43.x): не знаем, откуда ГУ - считаем, что из сети машины (ревью)
        return cur.any { it.name in h && it.contains(a) } && cur.none { it.name !in h && it.contains(a) }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        sender = Thread({ sendLoop() }, "wl-beacon").apply { isDaemon = true; start() }
        responder = Thread({ probeLoop() }, "wl-probe-8999").apply { isDaemon = true; start() }
    }

    fun stop(why: String) {
        if (!running.compareAndSet(true, false)) return
        probeSocket?.close()
        sender?.interrupt()
        responder?.interrupt()
        WLog.ev("udp", "beacon-stop", "why" to why, "sent" to sent, "failed" to failed, "probes" to probes, "direct" to directSent)
    }

    /** Дождаться конца обеих нитей после [stop] (тесты: проверять состояние только после остановки). */
    internal fun join(timeoutMs: Long): Boolean {
        sender?.join(timeoutMs)
        responder?.join(timeoutMs)
        return sender?.isAlive != true && responder?.isAlive != true
    }

    private fun refresh(): List<LanIface> {
        val base = try {
            ifaces()
        } catch (e: Exception) {
            WLog.ev("net", "iface-fail", "err" to e.javaClass.simpleName)
            current.filter { it.name !in hostedNames }
        }
        val extra = try {
            hosted().filter { h -> base.none { it.name == h.name } }
        } catch (e: Exception) {
            WLog.ev("net", "hosted-fail", "err" to e.javaClass.simpleName)
            emptyList()
        }
        hostedNames = extra.map { it.name }.toSet()
        val list = base + extra
        val keys = list.map { it.toString() }.toSet()
        if (keys != known) {
            val was = known.orEmpty()
            for (k in keys - was) WLog.ev("net", "iface-up", "iface" to k)
            for (k in was - keys) WLog.ev("net", "iface-down", "iface" to k)
            if (keys.isEmpty()) WLog.ev("net", "no-lan", "hint" to "хотспот выключен или нет подходящего интерфейса")
            known = keys
            try {
                onIfaces(list)
            } catch (e: Exception) {
                WLog.ev("udp", "ifaces-cb-fail", "err" to e.javaClass.simpleName)      // HOG: ревью п.96
            }
        }
        current = list
        return list
    }

    private fun sendLoop() {
        val firstOk = HashSet<String>()
        val firstErr = HashSet<String>()
        val firstSweep = HashSet<String>()
        var lastSweep = Long.MIN_VALUE / 2
        var lastSummary = clock()
        val started = clock()
        var slowLogged = false
        val firstDirect = HashSet<String>()
        try {
            var plain: DatagramSocket? = null      // для [hosted]: открываем, только когда он не пуст
            try { openSender().use { s ->
                s.broadcast = true
                while (running.get()) {
                    val now = clock()
                    val list = refresh()
                    // HOG: долго никто не отвечает (сидим в машине без CarLife, ГУ выключена) - маяк реже: радио и
                    // процессор не будятся каждые 2 с часами (ревью 2026-12-03, п.12)
                    val since = paceSince?.invoke()?.takeIf { it > 0L } ?: started
                    val slow = BeaconPace.slowAt(now, since)
                    if (slow && !slowLogged) {
                        slowLogged = true
                        WLog.ev("udp", "beacon-slow", "afterMs" to now - since, "roundMs" to now - started)
                    }
                    val sweepDue = now - lastSweep >= BeaconPace.sweepMs(sweepMs, slow)
                    if (sweepDue) lastSweep = now
                    val hostedNow = hostedNames
                    for (i in list) {
                        val viaPlain = i.name in hostedNow
                        // свип в сети машины выключен (см. [bindNetwork]); в хотспот телефона - как раньше
                        val sweep = sweepDue && (bindNetwork == null || viaPlain)
                        val out = if (!viaPlain) s else plain ?: try {
                            DatagramSocket().also { it.broadcast = true; plain = it }
                        } catch (e: Exception) {
                            // свой сокет не открылся - пропускаем только хотспот, маяк в сеть машины идёт дальше (ревью)
                            failed++
                            if (firstErr.add(i.name)) WLog.ev("udp", "beacon-fail", "iface" to i.toString(), "err" to "${e.javaClass.simpleName}: ${e.message}")
                            null
                        }
                        if (out == null) continue
                        val targets = ArrayList<InetAddress>()
                        targets += i.broadcast
                        if (sweep && LanIface.sweepName(i.name)) targets += i.hosts()
                        for (t in targets) {
                            if (!running.get()) return   // ГУ уже подключилась: свип не досылаем
                            try {
                                out.send(DatagramPacket(BeaconCodec.BEACON, BeaconCodec.BEACON.size, t, beaconPort))
                                sent++
                                if (firstOk.add(i.name)) WLog.ev("udp", "beacon-first", "iface" to i.toString(), "to" to t.hostAddress, "hosted" to viaPlain)
                            } catch (e: Exception) {
                                failed++
                                if (firstErr.add(i.name)) WLog.ev("udp", "beacon-fail", "iface" to i.toString(), "err" to "${e.javaClass.simpleName}: ${e.message}")
                            }
                        }
                        if (sweep && LanIface.sweepName(i.name) && i.hosts().isNotEmpty() && firstSweep.add(i.name)) {
                            WLog.ev("udp", "sweep", "iface" to i.name, "hosts" to i.hosts().size)
                        }
                    }
                    sendDirect(s, firstDirect)
                    if (now - lastSummary >= SUMMARY_MS) {
                        lastSummary = now
                        WLog.ev("udp", "beacon", "sent" to sent, "failed" to failed, "probes" to probes, "direct" to directSent, "ifaces" to list.joinToString(",") { it.name })
                    }
                    Thread.sleep(BeaconPace.intervalMs(intervalMs, slow))
                }
            } } finally {
                plain?.close()
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            WLog.ev("udp", "beacon-dead", "err" to "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** HOG (01 R6): маяк напрямую на адреса [directTo], рядом с широковещательным (тот не меняется). */
    // Адрес шлюза в журнал не пишем (обзор G2, ي1): только что отправка была и чем кончилась.
    private fun sendDirect(s: DatagramSocket, first: MutableSet<String>) {
        val targets = try {
            directTo()
        } catch (_: Exception) {
            emptyList()
        }
        for (t in targets) {
            if (!running.get()) return
            try {
                s.send(DatagramPacket(BeaconCodec.BEACON, BeaconCodec.BEACON.size, t, beaconPort))
                if (first.add("direct-ok")) WLog.ev("udp", "beacon-direct", "res" to "ok", "targets" to targets.size)
                directSent++      // после строки: тест, увидевший счётчик, видит и строку
            } catch (e: Exception) {
                if (first.add("direct-err:" + e.javaClass.simpleName)) WLog.ev("udp", "beacon-direct-fail", "err" to e.javaClass.simpleName)
                failed++
            }
        }
    }

    /** Сокет маяка; при [bindNetwork] привязан к сети машины до первой отправки. */
    private fun openSender(): DatagramSocket {
        val net = bindNetwork ?: return DatagramSocket()
        val s = DatagramSocket(null)
        bindToNetwork(s, net, "beacon")
        s.bind(InetSocketAddress(0))
        return s
    }

    /** Привязка сокета к сети машины; сбой не фатален (пакеты пойдут по маршруту системы), но попадает в лог. */
    private fun bindToNetwork(s: DatagramSocket, net: Network, what: String) {
        try {
            net.bindSocket(s)
        } catch (e: Exception) {
            WLog.ev("udp", "bind-net-fail", "sock" to what, "err" to e.javaClass.simpleName)
        }
    }

    private fun probeLoop() {
        try {
            val s = DatagramSocket(null)
            probeSocket = s
            if (bindNetwork != null) bindToNetwork(s, bindNetwork, "probe")
            s.reuseAddress = true
            s.bind(InetSocketAddress(probePort))
            probeBound.countDown()
            WLog.ev("udp", "probe-listen", "port" to s.localPort)
            val buf = ByteArray(1500)
            s.use {
                while (running.get()) {
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(p)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val hit = BeaconCodec.isProbe(p.data, p.length)
                    probes++
                    var res = "skip"
                    if (hit) {
                        res = try {
                            // ответчик привязан к сети машины: ГУ из хотспота телефона отвечаем непривязанным сокетом (ревью)
                            if (bindNetwork != null && isHosted(p.address)) DatagramSocket().use {
                                it.send(DatagramPacket(BeaconCodec.READY, BeaconCodec.READY.size, p.socketAddress))
                            } else s.send(DatagramPacket(BeaconCodec.READY, BeaconCodec.READY.size, p.socketAddress))
                            "replied"
                        } catch (e: Exception) {
                            e.javaClass.simpleName
                        }
                    }
                    if (probes <= 5 || probes % 50 == 0L) {
                        WLog.ev("udp", "probe", "from" to p.address.hostAddress, "len" to p.length, "carlifehost" to hit, "res" to res, "n" to probes)
                    }
                }
            }
        } catch (e: Exception) {
            if (running.get()) WLog.ev("udp", "probe-fail", "port" to probePort, "err" to "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    companion object {
        private const val SUMMARY_MS = 30_000L
    }
}
