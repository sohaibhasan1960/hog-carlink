package com.yegorkapomidorka.headswap.tesla

import com.yegorkapomidorka.headswap.link.wifi.HotspotDetect
import java.security.MessageDigest

/**
 * HOG CarLink: правила доступа к странице Tesla без Android-типов (проверяются тестом), ADR 0069.
 *
 * - Сервер слушает только адрес точки доступа телефона: Tesla подключается к ней, а в домашнем или чужом Wi-Fi
 *   страницы не видно никому.
 * - Ключ нужен на каждый путь, не только на команды; сравнение за постоянное время.
 * - Host должен быть адресом самого телефона (защита от DNS rebinding из чужой страницы в браузере машины).
 */
internal object TeslaGate {
    /** Маршрут запроса после проверок. */
    enum class Route { INDEX, FONT, STATE, PAGE, PAGE_HIDDEN, CMD, FORBIDDEN, NOT_FOUND }

    /**
     * IPv4 точки доступа: интерфейсы, похожие на хотспот ([HotspotDetect.apIface]); ap/swlan первыми.
     * [ifaces] - (имя, IPv4-адреса) поднятых интерфейсов; [sta] - интерфейсы, где телефон сам клиент Wi-Fi.
     */
    fun hotspotAddresses(ifaces: List<Pair<String, List<String>>>, sta: Set<String>?): List<String> =
        ifaces.filter { (name, _) -> HotspotDetect.apIface(name, sta) }
            .sortedBy { (name, _) -> if (HotspotDetect.apName(name)) 0 else 1 }
            .flatMap { it.second }
            .filter { it.isNotEmpty() && !it.startsWith("127.") }
            .distinct()

    /** Соединение принято на адресе, который сейчас принадлежит точке доступа. */
    fun acceptsLocal(localIp: String?, hotspot: Collection<String>): Boolean = localIp != null && localIp in hotspot

    /** Ключ из запроса совпадает с ключом телефона; пустой не совпадает никогда. */
    fun keyMatches(given: String?, key: String): Boolean {
        if (given.isNullOrEmpty() || key.isEmpty()) return false
        return MessageDigest.isEqual(given.toByteArray(Charsets.UTF_8), key.toByteArray(Charsets.UTF_8))
    }

    /** Host: «адрес[:порт]», адрес - тот, на котором соединение принято (адрес телефона в точке доступа). */
    fun hostMatches(host: String?, localIp: String, port: Int): Boolean {
        val h = host?.trim()?.lowercase() ?: return false
        return h == localIp || h == "$localIp:$port"
    }

    /**
     * Куда отправить запрос: сначала Host и ключ (для всех путей), потом путь. Мусхаф выключен «на ходу»
     * ([mushafAllowed] = QuranPrefs.mushafDriving) - текст страниц не отдаём, остаются индикатор и звук.
     */
    fun route(path: String, host: String?, key: String?, phoneKey: String, localIp: String, port: Int, mushafAllowed: Boolean): Route {
        if (!hostMatches(host, localIp, port) || !keyMatches(key, phoneKey)) return Route.FORBIDDEN
        return when (path) {
            "/", "/index.html" -> Route.INDEX
            "/font.ttf" -> Route.FONT
            "/state" -> Route.STATE
            "/page" -> if (mushafAllowed) Route.PAGE else Route.PAGE_HIDDEN
            "/cmd" -> Route.CMD
            else -> Route.NOT_FOUND
        }
    }

    /** Нужен новый ключ: его нет, он короткий или выдан версией, показывавшей его в уведомлении ([version] < [current]). */
    fun keyNeedsRotation(key: String?, version: Int, minLen: Int, current: Int): Boolean =
        key == null || key.length < minLen || version < current
}
