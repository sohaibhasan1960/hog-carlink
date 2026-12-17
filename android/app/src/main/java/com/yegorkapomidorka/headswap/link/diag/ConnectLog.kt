package com.yegorkapomidorka.headswap.link.diag

/**
 * HOG CarLink (ADR 0093): до какого этапа дошла попытка связи с машиной. Чистый автомат без Android: те же строки WL,
 * что и [TripLog]; попытка кончается вместе с рейсом ([finish]). Наружу - только этапы, коды событий WL и данные ГУ из
 * HU_INFO / VIDEO_ENCODER_INIT этой попытки; ни сетей, ни адресов, ни свободного текста.
 */
class ConnectLog {
    enum class Stage(val key: String) { BT("bt"), WIFI("wifi"), CONNECT("connect"), HANDSHAKE("handshake"), VIDEO("video"), ACTIVATION("activation") }

    data class Attempt(
        /** Первый недостигнутый этап (для неудачи) или [Stage.VIDEO] (было видео). */
        val stage: Stage,
        val video: Boolean,
        /** Последнее событие-ошибка WL как «фаза.событие», или "". */
        val error: String,
        /** Вид конца последней сессии: network|cable|other|"". */
        val endClass: String,
        val attempts: Int,
        val durationMs: Long,
        val transport: String,
        val huMaker: String,
        val huModel: String,
        val carlife: String,
        val huSize: String,
        /** Пользователь сам остановил (Стоп): не отказ. */
        val stopped: Boolean,
        /** Была настоящая попытка (автостарт, сеть, сессия), а не только «машина рядом». */
        val tried: Boolean,
        /** Об этой попытке уже ушёл ранний отчёт ([earlyFailure]): второй отказ по концу рейса не нужен. */
        val early: Boolean = false,
    ) {
        /** Отказ, о котором стоит сообщать (ADR 0093 п.3). Стоп после неудачных попыток - всё равно отказ (сдался). */
        val isFailure: Boolean
            get() = !video && (!stopped || attempts > 1 || error.isNotEmpty()) &&
                (stage == Stage.ACTIVATION || tried || durationMs >= QUIET_NEAR_MS)
    }

    private var start = 0L
    private var reached = -1          // индекс последнего достигнутого этапа в ORDER
    private var noAccount = false
    private var deskNotActivated = false
    private var video = false
    private var error = ""
    private var endClass = ""
    private var sessions = 0
    private var earlyFails = 0
    private var transport = ""
    private var huMaker = ""
    private var huModel = ""
    private var carlife = ""
    private var huSize = ""
    private var stopped = false
    private var tried = false
    private var earlySent = false

    val active: Boolean @Synchronized get() = start != 0L

    @Synchronized
    fun feed(line: String, nowMs: Long) {
        val ev = parse(line) ?: return
        val p = ev.phase
        val e = ev.event
        val k = ev.kv
        // границы - как у TripLog (рейс открывают те же строки), иначе попытка переживёт свой рейс
        val begins = p == "trigger" && (e == "car-near" || e == "auto-start") ||
            p == "link" && e == "session"
        if (begins && !active) begin(nowMs)
        if (!active) return
        when {
            p == "trigger" && e == "car-near" -> reach(Stage.BT)
            p == "trigger" && e == "acl-connected" -> reach(Stage.BT)
            p == "trigger" && (e == "auto-start" || e == "manual-mark") -> { reach(Stage.BT); tried = true }
            p == "trigger" && e == "no-account" -> noAccount = true
            p == "link" && e == "desktop-not-activated" -> { deskNotActivated = true; tried = true }
            p == "net" && e == "car-available" || p == "p2p" && e == "joined" || p == "trip" && e == "stage" && k["name"] == "net" -> {
                reach(Stage.WIFI); tried = true; if (transport.isEmpty()) transport = "wifi"
            }
            p == "tcp" && e == "accept" -> { reach(Stage.CONNECT); tried = true; transport = "wifi" }
            p == "link" && e == "session" -> {
                reach(Stage.CONNECT); tried = true; sessions++
                transport = if (k["transport"].orEmpty().startsWith("usb")) "usb" else "wifi"
            }
            p == "tcp" && e == "ready" || p == "hs" && (e == "HU_PROTOCOL_VERSION" || e == "HU_INFO") -> {
                reach(Stage.HANDSHAKE)
                if (e == "HU_INFO") {
                    huMaker = clean(k["manufacturer"], 60)
                    huModel = clean(k["model"], 60)
                    carlife = clean(k["carlife"], 30)
                }
            }
            p == "hs" && e == "VIDEO_ENCODER_INIT" -> k["size"]?.takeIf { SIZE.matches(it) }?.let { huSize = it }
            p == "hs" && e == "first-video" -> { reach(Stage.VIDEO); video = true }
            p == "link" && e == "session-end" -> {
                val c = TripLog.cause(k["why"].orEmpty())
                if (c == TripLog.Cause.STOPPED) stopped = true
                endClass = when (c) {
                    TripLog.Cause.NETWORK -> "network"
                    TripLog.Cause.CABLE -> "cable"
                    TripLog.Cause.OTHER -> "other"
                    TripLog.Cause.STOPPED -> ""
                }
            }
            p == "link" && e == "rearm" && k["after"] == "early-fail" -> earlyFails++
        }
        if (isError(p, e)) error = "$p.$e".lowercase().filter { it in ERR_CHARS }.take(60)
    }

    /** Рейс окончен: итог попытки (или null - попытки не было). Состояние сбрасывается. */
    @Synchronized
    fun finish(endMs: Long): Attempt? {
        if (!active) return null
        val a = build(endMs).copy(early = earlySent)
        start = 0L
        return a
    }

    /**
     * ГУ дошла до телефона, а телефон её не пустил (tcp reject why=subnet, 2026-12-17): ждать конца рейса нельзя -
     * человек выключит машину или убьёт приложение, и отчёт не уйдёт. Итог попытки на сейчас, один раз за попытку;
     * null - попытки нет, уже отправлено или было видео. Состояние не сбрасывается.
     */
    @Synchronized
    fun earlyFailure(line: String, nowMs: Long): Attempt? {
        if (start == 0L || earlySent || video) return null
        val ev = parse(line) ?: return null
        if (ev.phase != "tcp" || ev.event != "reject" || ev.kv["why"] != "subnet") return null
        val a = build(nowMs).copy(early = true)
        if (!a.isFailure) return null       // «просто рядом» - не отказ; флаг не ставим, иначе конец рейса промолчит
        earlySent = true
        return a
    }

    private fun build(endMs: Long): Attempt {
        val stage = when {
            video -> Stage.VIDEO
            deskNotActivated && reached < ORDER.indexOf(Stage.HANDSHAKE) -> Stage.ACTIVATION
            noAccount && reached <= ORDER.indexOf(Stage.BT) -> Stage.ACTIVATION
            else -> ORDER.getOrElse(reached + 1) { Stage.VIDEO }
        }
        return Attempt(
            stage, video, error, endClass, maxOf(1, sessions + earlyFails), maxOf(0L, endMs - start), transport,
            huMaker, huModel, carlife, huSize, stopped, tried,
        )
    }

    private fun begin(now: Long) {
        start = now
        reached = -1
        noAccount = false; deskNotActivated = false; video = false; stopped = false; tried = false; earlySent = false
        error = ""; endClass = ""; transport = ""
        sessions = 0; earlyFails = 0
        huMaker = ""; huModel = ""; carlife = ""; huSize = ""
    }

    private fun reach(s: Stage) {
        val i = ORDER.indexOf(s)
        if (i > reached) reached = i
    }

    private class Ev(val phase: String, val event: String, val kv: Map<String, String>)

    companion object {
        /** Машина просто рядом (у дома) без попытки сети - не отказ, если короче этого. */
        const val QUIET_NEAR_MS = 2 * 60_000L
        private val ORDER = listOf(Stage.BT, Stage.WIFI, Stage.CONNECT, Stage.HANDSHAKE, Stage.VIDEO)
        private val SIZE = Regex("""[0-9]{2,5}x[0-9]{2,5}""")
        private val KV = Regex("""(\w+)=("([^"]*)"|\S+)""")
        private val ERR_CHARS = ('a'..'z').toSet() + ('0'..'9').toSet() + setOf('.', '-')

        /** События WL, которые считаются ошибкой связи (код уходит владельцу как «фаза.событие»). */
        private val ERRORS = mapOf(
            "tcp" to setOf("timeout", "reject", "bind-fail", "data-closed"),
            "p2p" to setOf("timeout", "no-ip", "ssid-config-fail", "rejoin-give-up", "lost", "channel-lost"),
            "net" to setOf("iface-fail", "car-unavailable"),
            "link" to setOf("rx-silence", "car-net-miss", "wait-wake-fail", "desktop-not-activated"),
            "trigger" to setOf("car-wifi-down", "pair-fail", "fgs-fail", "no-account", "sticky-fail"),
        )

        fun isError(phase: String, event: String): Boolean = ERRORS[phase]?.contains(event) == true

        /**
         * Имя/модель/версия ГУ: печатные символы, без того, что похоже на адрес, номер или серийник
         * (MAC, IP, длинные цифры), не длиннее [max].
         */
        fun clean(v: String?, max: Int): String {
            if (v == null || v == "-" || v == "\"\"") return ""
            var s = v.filter { it.code in 0x20..0x7E || Character.isLetterOrDigit(it) }.trim()
            s = s.replace(Regex("""([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}"""), "")
                .replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "")
                .replace(Regex("""\d{7,}"""), "")
                .replace(Regex("""\s+"""), " ").trim()
            return s.take(max)
        }

        private fun parse(line: String): Ev? {
            val i = line.indexOf("WL ")
            if (i < 0) return null
            val parts = line.substring(i + 3).split(' ', limit = 3)
            if (parts.size < 2) return null
            val kv = HashMap<String, String>()
            if (parts.size == 3) for (m in KV.findAll(parts[2])) kv[m.groupValues[1]] = m.groupValues[3].ifEmpty { m.groupValues[2] }
            return Ev(parts[0], parts[1], kv)
        }
    }
}
