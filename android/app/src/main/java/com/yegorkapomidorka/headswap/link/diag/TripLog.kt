package com.yegorkapomidorka.headswap.link.diag

/**
 * HOG CarLink: ملخّص الرحلة из строк [WLog] (то же, что пишется в журнал, поэтому одинаково работает вживую и на
 * старых журналах). Рейс начинается с «машина рядом» / автостарта, кончается автовыключением (или тишиной
 * [IDLE_END_MS]). В сводке только время, длительности и вид причины обрыва: без сетей, мест и адресов.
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
    ) {
        val durationMs get() = endMs - startMs
        val longestGapMs: Long? get() = drops.mapNotNull { it.gapMs }.maxOrNull()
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

    val active: Boolean @Synchronized get() = start != 0L

    /** Строка журнала (с «WL » или без префикса времени). Возвращает рейс, если он на этой строке закончился. */
    @Synchronized
    fun feed(line: String, nowMs: Long): Trip? {
        val ev = parse(line) ?: return idle(nowMs)
        val ended = idle(nowMs)
        if (ended != null) return ended.also { apply(ev, nowMs) }
        return apply(ev, nowMs)
    }

    /** Тишина дольше [IDLE_END_MS] при открытом рейсе: закрыть его на последнем событии. */
    @Synchronized
    fun idle(nowMs: Long): Trip? =
        if (active && sessionAt == null && nowMs - last > IDLE_END_MS) close(last) else null

    private fun apply(ev: Ev, now: Long): Trip? {
        when {
            ev.phase == "trigger" && (ev.event == "car-near" || ev.event == "auto-start") -> if (!active) begin(now)
            ev.phase == "link" && ev.event == "session" -> {
                if (!active) begin(now)
                sessions++
                sessionAt = now
                if (firstLink == null) firstLink = now - start
                pendingDrop?.let { drops += it.copy(gapMs = now - it.atMs) }
                pendingDrop = null
            }
            ev.phase == "hs" && ev.event == "first-video" -> if (active) video = true
            ev.phase == "link" && ev.event == "session-end" -> if (active) {
                sessionAt?.let { connected += now - it }
                sessionAt = null
                pendingDrop?.let { drops += it }
                pendingDrop = Drop(now, null, cause(ev.kv["why"].orEmpty()))
            }
            // auto-off session=true: Bluetooth машины мигнул, а Wi-Fi-сессия идёт и не останавливается - рейс не кончился
            ev.phase == "trigger" && ev.event == "auto-off" && ev.kv["session"] != "true" -> if (active) {
                last = now
                return close(now)
            }
            else -> return null
        }
        last = now
        return null
    }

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
    }

    private fun close(end: Long): Trip {
        sessionAt?.let { connected += end - it }
        // обрыв в конце рейса (машину заглушили) - не обрыв, а конец
        val t = Trip(start, end, firstLink, sessions, connected, video, drops.toList())
        start = 0L
        sessionAt = null
        pendingDrop = null
        drops.clear()
        return t
    }

    private class Ev(val phase: String, val event: String, val kv: Map<String, String>)

    companion object {
        /** Без событий дольше этого (и без сессии) - рейс окончен, даже если автовыключения не было. */
        const val IDLE_END_MS = 30 * 60_000L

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
