package com.yegorkapomidorka.headswap.link.diag

import org.json.JSONObject

/**
 * HOG CarLink: ملخّص الرحلة из строк [WLog] (то же, что пишется в журнал, поэтому одинаково работает вживую и на
 * старых журналах). Рейс начинается с «машина рядом» / автостарта, кончается автовыключением (если машина не вернулась
 * за [AUTO_OFF_GRACE_MS]) или тишиной [IDLE_END_MS]. В сводке только время, длительности, счётчики и вид причины
 * обрыва: без сетей, мест и адресов.
 *
 * Поля сводки - по контракту ADR 0040 (строки `WL trip …` и часть старых строк WL). Неизвестные события и ключи
 * пропускаются. Состояние открытого рейса сохраняется ([snapshot]/[restore]) - TripRecorder пишет его на диск.
 *
 * Чистый автомат без Android: [feed] со строкой WL и временем стены, на конце рейса - готовая [Trip].
 */
class TripLog {
    data class Drop(val atMs: Long, val gapMs: Long?, val cause: Cause)

    enum class Cause { NETWORK, CABLE, STOPPED, OTHER }

    data class Trip(
        val startMs: Long,
        val endMs: Long,
        /** От начала рейса до первой сессии; null - связи не было. */
        val firstLinkMs: Long?,
        val sessions: Int,
        val connectedMs: Long,
        val video: Boolean,
        val drops: List<Drop>,
        /** Числовые поля ADR 0040 (имя -> значение), только присутствующие. */
        val fields: Map<String, Long> = emptyMap(),
    ) {
        val durationMs get() = endMs - startMs
        val longestGapMs: Long? get() = drops.mapNotNull { it.gapMs }.maxOrNull()
        fun f(name: String): Long? = fields[name]
    }

    private var start = 0L
    private var last = 0L
    private var firstLink: Long? = null
    private var sessions = 0
    private var connected = 0L
    private var sessionAt: Long? = null
    private var video = false
    private val drops = ArrayList<Drop>()
    private var pendingDrop: Drop? = null
    /** auto-off без сессии: рейс закроется здесь, если машина не вернётся за [AUTO_OFF_GRACE_MS]. */
    private var closeAt = NONE
    /** Моменты фаз связи (первые в рейсе): сеть машины, сигнал (первый сокет / сессия), 6/6, видео. */
    private var tNet = NONE
    private var tSignal = NONE
    private var tSix = NONE
    private var tVideo = NONE
    private val acc = LinkedHashMap<String, Long>()

    val active: Boolean @Synchronized get() = start != 0L

    /** Рейс закрыт автовыключением и ждёт возврата машины: когда его можно закрыть окончательно (или null). */
    val pendingCloseUntil: Long? @Synchronized get() = if (active && closeAt != NONE) closeAt + AUTO_OFF_GRACE_MS else null

    /** Строка журнала (с «WL » или без префикса времени). Возвращает рейс, если он на этой строке закончился. */
    @Synchronized
    fun feed(line: String, nowMs: Long): Trip? {
        val ev = parse(line) ?: return idle(nowMs)
        val ended = idle(nowMs)
        if (ended != null) return ended.also { apply(ev, nowMs) }
        return apply(ev, nowMs)
    }

    /** Тишина дольше [IDLE_END_MS] при открытом рейсе или истёкшее ожидание после auto-off: закрыть рейс. */
    @Synchronized
    fun idle(nowMs: Long): Trip? = when {
        !active -> null
        closeAt != NONE && nowMs - closeAt > AUTO_OFF_GRACE_MS -> close(closeAt)
        sessionAt == null && nowMs - last > IDLE_END_MS -> close(last)
        else -> null
    }

    private fun apply(ev: Ev, now: Long): Trip? {
        val returned = ev.phase == "trigger" && (ev.event == "car-near" || ev.event == "auto-start" || ev.event == "acl-connected") ||
            ev.phase == "link" && ev.event == "session"
        if (returned && closeAt != NONE) closeAt = NONE          // машина вернулась за минуту: рейс продолжается (01 R1)
        when {
            ev.phase == "trigger" && (ev.event == "car-near" || ev.event == "auto-start") -> if (!active) begin(now)
            ev.phase == "link" && ev.event == "session" -> {
                if (!active) begin(now)
                sessions++
                sessionAt = now
                if (firstLink == null) firstLink = now - start
                if (tSignal == NONE) tSignal = now          // USB: сессия и есть первый сигнал
                acc["qualified"] = 1
                pendingDrop?.let { drops += it.copy(gapMs = now - it.atMs) }
                pendingDrop = null
            }
            ev.phase == "hs" && ev.event == "first-video" -> if (active) {
                video = true
                if (tVideo == NONE) tVideo = now
            }
            ev.phase == "link" && ev.event == "session-end" -> if (active) {
                sessionAt?.let { connected += now - it }
                sessionAt = null
                pendingDrop?.let { drops += it }
                pendingDrop = Drop(now, null, cause(ev.kv["why"].orEmpty()))
            }
            // auto-off session=true: Bluetooth машины мигнул, а Wi-Fi-сессия идёт и не останавливается - рейс не кончился
            ev.phase == "trigger" && ev.event == "auto-off" && ev.kv["session"] != "true" -> if (active) {
                last = now
                closeAt = now
                return null
            }
            !active -> return null
            else -> if (!field(ev, now)) return null
        }
        last = now
        return null
    }

    /** Поля сводки из строк, которые не меняют границ рейса. false - строка не наша. */
    private fun field(ev: Ev, now: Long): Boolean {
        val k = ev.kv
        when (ev.phase) {
            "net" -> if (ev.event == "car-available" && tNet == NONE) tNet = now else return false
            "p2p" -> if (ev.event == "joined" && tNet == NONE) tNet = now else return false
            "tcp" -> when (ev.event) {
                "accept" -> if (tSignal == NONE) tSignal = now
                "ready" -> {
                    if (tSix == NONE) tSix = now
                    acc["qualified"] = 1
                }
                else -> return false
            }
            "link" -> if (ev.event == "wait-wake-off") inc("heldMs", num(k["heldMs"])) else return false
            "trigger" -> if (ev.event == "fgs-fail") inc("fgsFails", 1) else return false
            "trip" -> trip(ev.event, k, now)
            else -> return false
        }
        return true
    }

    /** Строки `WL trip …` (ADR 0040). */
    private fun trip(event: String, k: Map<String, String>, now: Long) {
        when (event) {
            "stage" -> if (k["name"] == "net" && tNet == NONE) tNet = now
            "hu-reboot" -> inc("huReboots", 1)
            "proc-death" -> inc("procDeaths", 1)
            "hu" -> k["channel"]?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.length <= 12 }?.let { acc["channel"] = it.toLong() }
            "ready" -> for (n in listOf("batOpt", "bgRestricted", "bucket", "cdm")) k[n]?.toLongOrNull()?.let { acc["ready.$n"] = it }
            "video" -> {
                inc("video.inFrames", num(k["inFrames"]))
                inc("video.outFrames", num(k["outFrames"]))
                inc("video.idrWaitMs", num(k["idrWaitMs"]))
                inc("video.winMs", num(k["winMs"]))
                max("video.freezeMaxMs", num(k["freezeMaxMs"]))
            }
            "video-mode" -> inc("video.switches", 1)
            "throttle" -> {
                val cause = k["cause"]?.takeIf { it == "thermal" || it == "call" || it == "load" } ?: "other"
                inc("throttle.${cause}Ms", num(k["ms"]))
                if (k["level"] == "CRITICAL") inc("throttle.critical", 1)
            }
            "adhan" -> when (k["ev"]) {
                "start" -> inc("adhan.started", 1)
                "aa-start" -> inc("adhan.aaStart", 1)
                "blocked" -> inc("adhan.blocked", 1)
                "done" -> inc("adhan.done", 1)
                "cut" -> {
                    inc("adhan.cut", 1)
                    if (k["loss"] == "permanent") inc("adhan.lossPermanent", 1)
                }
            }
            "hifz" -> if (k["ev"] == "page-done") inc("hifz.pages", 1)
            // 10 R1 (в): последний режим моста в рейсе; 1 - свой лаунчер (desktop), 0 - Android Auto
            "bridge" -> when (k["mode"]) { "desktop" -> acc["bridge.desktop"] = 1; "aa" -> acc["bridge.desktop"] = 0 }
            "mushaf" -> when (k["ev"]) {
                "open" -> {
                    inc("mushaf.open", 1)
                    if (k["auto"] == "1") inc("mushaf.openAuto", 1)
                }
                "refuse" -> inc("mushaf.refuse", 1)
                "peek" -> inc("mushaf.peek", 1)
                "return" -> inc("mushaf.return.${k["src"]?.takeIf { it == "car" || it == "gps" } ?: "none"}", 1)
                "close" -> inc("mushaf.close.${k["why"]?.takeIf { it in CLOSE_WHY } ?: "other"}", 1)
            }
            "mushaf-min" -> {
                inc("mushaf.splitMs", num(k["splitMs"]))
                inc("mushaf.fullMs", num(k["fullMs"]))
                inc("mushaf.peekMs", num(k["peekMs"]))
                inc("mushaf.nospeedMs", num(k["nospeedMs"]))
                max("mushaf.gpsAgeMaxMs", num(k["gpsAgeMaxMs"]))
                inc("mushaf.fastInSplit", num(k["fastInSplit"]))
            }
            // summary и неизвестные события - не поля
        }
    }

    private fun num(v: String?): Long = v?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
    private fun inc(name: String, by: Long) { acc[name] = (acc[name] ?: 0L) + by }
    private fun max(name: String, v: Long) { acc[name] = maxOf(acc[name] ?: 0L, v) }

    private fun begin(now: Long) {
        start = now
        last = now
        firstLink = null
        sessions = 0
        connected = 0
        sessionAt = null
        video = false
        drops.clear()
        pendingDrop = null
        closeAt = NONE
        tNet = NONE; tSignal = NONE; tSix = NONE; tVideo = NONE
        acc.clear()
    }

    private fun close(end: Long): Trip {
        sessionAt?.let { connected += end - it }
        val f = LinkedHashMap<String, Long>()
        // фазы связи (01 R1): от начала рейса (ACL / машина рядом) до сети, сигнала, 6/6 и видео
        phase(f, "conn.aclToNetMs", start, tNet)
        phase(f, "conn.netToSignalMs", tNet, tSignal)
        phase(f, "conn.signalToSixMs", tSignal, tSix)
        phase(f, "conn.sixToVideoMs", tSix, tVideo)
        if (tNet == NONE) phase(f, "conn.aclToSignalMs", start, tSignal)
        f.putAll(acc.toSortedMap())
        if ("qualified" !in f) f["qualified"] = 0
        // обрыв в конце рейса (машину заглушили) - не обрыв, а конец
        val t = Trip(start, end, firstLink, sessions, connected, video, drops.toList(), f)
        start = 0L
        sessionAt = null
        pendingDrop = null
        closeAt = NONE
        drops.clear()
        acc.clear()
        return t
    }

    private fun phase(f: MutableMap<String, Long>, name: String, from: Long, to: Long) {
        if (from != NONE && to != NONE && to >= from) f[name] = to - from
    }

    // ---------------- диск (ADR 0040: раз в минуту, рейс переживает смерть процесса) ----------------

    /** Состояние открытого рейса (только числа) или null - рейса нет. */
    @Synchronized
    fun snapshot(): JSONObject? {
        if (!active) return null
        val o = JSONObject()
        o.put("v", 1)
        o.put("start", start); o.put("last", last); o.put("sessions", sessions); o.put("connected", connected)
        o.put("video", video); o.put("closeAt", closeAt)
        firstLink?.let { o.put("firstLink", it) }
        sessionAt?.let { o.put("sessionAt", it) }
        o.put("tNet", tNet); o.put("tSignal", tSignal); o.put("tSix", tSix); o.put("tVideo", tVideo)
        val d = org.json.JSONArray()
        for (x in drops) d.put(JSONObject().put("at", x.atMs).put("gap", x.gapMs ?: -1).put("cause", x.cause.name))
        o.put("drops", d)
        pendingDrop?.let { o.put("pendingDrop", JSONObject().put("at", it.atMs).put("cause", it.cause.name)) }
        val a = JSONObject()
        for ((k, v) in acc) a.put(k, v)
        o.put("acc", a)
        return o
    }

    /**
     * Восстановить открытый рейс после смерти процесса. Сессия, шедшая в момент смерти, считается закончившейся в
     * момент последнего сохранения [savedAt] (что было после - неизвестно). false - снимок не подошёл.
     */
    @Synchronized
    fun restore(o: JSONObject, savedAt: Long): Boolean = try {
        begin(o.getLong("start"))
        last = o.getLong("last")
        sessions = o.getInt("sessions")
        connected = o.getLong("connected")
        video = o.getBoolean("video")
        closeAt = o.optLong("closeAt", NONE)
        firstLink = if (o.has("firstLink")) o.getLong("firstLink") else null
        if (o.has("sessionAt")) connected += maxOf(0L, savedAt - o.getLong("sessionAt"))
        tNet = o.optLong("tNet", NONE); tSignal = o.optLong("tSignal", NONE)
        tSix = o.optLong("tSix", NONE); tVideo = o.optLong("tVideo", NONE)
        val d = o.optJSONArray("drops")
        if (d != null) for (i in 0 until d.length()) {
            val x = d.getJSONObject(i)
            drops += Drop(x.getLong("at"), x.getLong("gap").takeIf { it >= 0 }, Cause.valueOf(x.getString("cause")))
        }
        o.optJSONObject("pendingDrop")?.let { pendingDrop = Drop(it.getLong("at"), null, Cause.valueOf(it.getString("cause"))) }
        val a = o.optJSONObject("acc")
        if (a != null) for (k in a.keys()) acc[k] = a.getLong(k)
        true
    } catch (e: Exception) {
        start = 0L
        false
    }

    /**
     * После смерти процесса (решение менеджера по ревью G1, п. 1): рейс продолжается, только если снимок свежий
     * (последнее сохранение моложе [RESTORE_MAX_MS]) и не после автовыключения. Иначе рейс закрывается сам по себе
     * (на auto-off или на последнем событии) и возвращается - без proc-death. null - рейс продолжен (или снимок плохой).
     */
    @Synchronized
    fun restoreOrClose(o: JSONObject, savedAt: Long, nowMs: Long): Trip? {
        if (!restore(o, savedAt)) return null
        return when {
            closeAt != NONE -> close(closeAt)
            nowMs - savedAt > RESTORE_MAX_MS -> close(maxOf(last, minOf(savedAt, nowMs)))
            else -> null
        }
    }

    private class Ev(val phase: String, val event: String, val kv: Map<String, String>)

    companion object {
        /** Без событий дольше этого (и без сессии) - рейс окончен, даже если автовыключения не было. */
        const val IDLE_END_MS = 30 * 60_000L
        /** После auto-off рейс ждёт столько возврата машины (01 R1: мигание Bluetooth не делит поездку). */
        const val AUTO_OFF_GRACE_MS = 60_000L
        /** Снимок старше этого (от последнего сохранения) - рейс не продолжается после перезапуска процесса. */
        const val RESTORE_MAX_MS = 10 * 60_000L
        private const val NONE = Long.MIN_VALUE / 4
        private val CLOSE_WHY = setOf("button", "moving", "peek", "drop", "stale")

        /** Сводка одной строкой `WL trip summary` (ADR 0040): только числа. */
        fun summaryKv(t: Trip): List<Pair<String, Any?>> {
            val out = ArrayList<Pair<String, Any?>>()
            out += "durS" to t.durationMs / 1000
            out += "firstLinkS" to (t.firstLinkMs?.let { it / 1000 } ?: -1)
            out += "sessions" to t.sessions
            out += "drops" to t.drops.size
            out += "connectedS" to t.connectedMs / 1000
            out += "video" to if (t.video) 1 else 0
            // ключи без точек: разбор k=v в журнале (\w+) точку не берёт; фазы - по имени ADR 0040 (aclToNetMs …)
            for ((k, v) in t.fields) out += k.removePrefix("conn.").replace('.', '_') to v
            return out
        }

        /** Вторичный индикатор качества видео (02 §9.ج): ожидание IDR < 1% связи, freeze < 3 с, вых/вх >= 0.9, без CRITICAL. */
        fun goodVideo(t: Trip): Boolean? {
            val inF = t.f("video.inFrames") ?: return null
            if (inF <= 0 || t.connectedMs <= 0) return null
            val out = t.f("video.outFrames") ?: 0
            return (t.f("video.idrWaitMs") ?: 0) * 100 < t.connectedMs &&
                (t.f("video.freezeMaxMs") ?: 0) < 3_000 && out * 10 >= inF * 9 && (t.f("throttle.critical") ?: 0) == 0L
        }

        private val CLOCK = Regex("""^(\d\d):(\d\d):(\d\d)\.(\d{3}) """)

        /**
         * Прогон старого журнала (строки «ЧЧ:ММ:СС.ммм …»): все рейсы в нём. Переход через полночь учитывается.
         * Основа для проверки логики связи на записанных поездках (улучшение №2).
         */
        fun replay(lines: Sequence<String>): List<Trip> {
            val log = TripLog()
            val out = ArrayList<Trip>()
            var dayOffset = 0L
            var prev = -1L
            var now = 0L
            for (l in lines) {
                val m = CLOCK.find(l) ?: continue
                val (h, mi, s, ms) = m.destructured
                val t = ((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + ms.toLong()
                if (prev >= 0 && t < prev - 3_600_000L) dayOffset += 86_400_000L
                prev = t
                now = t + dayOffset
                log.feed(l, now)?.let { out += it }
            }
            log.idle(now + IDLE_END_MS + 1)?.let { out += it }
            return out
        }

        private val KV = Regex("""(\w+)=("([^"]*)"|\S+)""")

        private fun parse(line: String): Ev? {
            val i = line.indexOf("WL ")
            if (i < 0) return null
            val parts = line.substring(i + 3).split(' ', limit = 3)
            if (parts.size < 2) return null
            val kv = HashMap<String, String>()
            if (parts.size == 3) for (m in KV.findAll(parts[2])) kv[m.groupValues[1]] = m.groupValues[3].ifEmpty { m.groupValues[2] }
            return Ev(parts[0], parts[1], kv)
        }

        /** Вид причины конца сессии по тексту (журнал на русском, транспорт на английском). */
        fun cause(why: String): Cause {
            val w = why.lowercase()
            return when {
                "usb" in w || "кабел" in w || "отключ" in w -> Cause.CABLE
                "стоп" in w || "stop" in w || "останов" in w -> Cause.STOPPED
                "abort" in w || "reset" in w || "timeout" in w || "ошибка чтения" in w || "eof" in w ||
                    "broken pipe" in w || "тишин" in w || "heartbeat" in w -> Cause.NETWORK
                else -> Cause.OTHER
            }
        }
    }
}
