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
