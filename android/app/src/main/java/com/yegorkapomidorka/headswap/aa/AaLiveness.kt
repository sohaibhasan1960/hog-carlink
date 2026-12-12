package com.yegorkapomidorka.headswap.aa

/**
 * HOG CarLink: решение сторожа зависания AA ([AapSession.liveness]), чистое, под тесты.
 * Сначала закрытие (телефон ответил хоть на один Ping и молчит дольше [livenessMs]), иначе свой Ping раз в
 * [pingIntervalMs]. Телефон, ни разу не ответивший на Ping, не закрываем никогда: он может законно молчать
 * на статичном экране.
 */
object AaLiveness {
    enum class Act { NONE, PING, STOP }

    fun decide(sincePingMs: Long, sinceRxMs: Long, answered: Boolean, pingIntervalMs: Long, livenessMs: Long): Act = when {
        livenessMs <= 0 -> Act.NONE
        answered && sinceRxMs > livenessMs -> Act.STOP
        sincePingMs >= pingIntervalMs -> Act.PING
        else -> Act.NONE
    }
}

/**
 * HOG CarLink (обзор 12-12, 02 R1 + 01 R11): сначала измерить сторож. Не менять, пока не будет хотя бы одного записанного
 * срабатывания. В WL: `video aa-liveness-stop` при закрытии сессии сторожем, затем `video aa-liveness-next ok=… afterMs=…`
 * по следующей сессии моста (видео пошло - ok=true; закрылась до видео - ok=false). Только сессии моста (livenessMs > 0),
 * пробы сервера не считаются. Время снаружи - под тесты.
 */
object AaLivenessStats {
    @Volatile var clock: () -> Long = { System.nanoTime() / 1_000_000 }
    @Volatile private var firedAt = 0L
    @Volatile var fired = 0
        private set

    fun onStop(silentMs: Long, livenessMs: Long) {
        fired++
        firedAt = clock()
        com.yegorkapomidorka.headswap.link.diag.WLog.ev(com.yegorkapomidorka.headswap.link.diag.WLog.VIDEO, "aa-liveness-stop",
            "silentMs" to silentMs, "limitMs" to livenessMs, "n" to fired)
    }

    /** Видео следующей сессии пошло. */
    fun onVideoStarted() = next(true, null)

    /** Следующая сессия закрылась до видео. */
    fun onEndedBeforeVideo(reason: String) = next(false, reason)

    private fun next(ok: Boolean, reason: String?) {
        val at = firedAt
        if (at == 0L) return
        firedAt = 0L
        com.yegorkapomidorka.headswap.link.diag.WLog.ev(com.yegorkapomidorka.headswap.link.diag.WLog.VIDEO, "aa-liveness-next",
            "ok" to ok, "afterMs" to clock() - at, "why" to reason)
    }

    /** Тесты. */
    fun reset() { firedAt = 0L; fired = 0 }
}
