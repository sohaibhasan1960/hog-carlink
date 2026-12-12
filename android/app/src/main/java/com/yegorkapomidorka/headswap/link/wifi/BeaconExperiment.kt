package com.yegorkapomidorka.headswap.link.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import java.net.Inet4Address
import java.net.InetAddress

/**
 * HOG CarLink (обзор 12-12, 01 R6, ADR 0046): опыт «маяк ещё и прямо на адрес ГУ». В сети машины маяк идёт только
 * широковещательно (свип выключен при привязке к её сети), а часть ГУ broadcast не ловит (FT, CL2AA). 2026-12-11:
 * 233 с полного маяка без ответа ГУ (probes=0) до 6/6. Опыт - лишний пакет раз в круг маяка на шлюз сети машины
 * (адрес ГУ: в ней ГУ - точка доступа). По умолчанию выключен: поведение не меняется, пока 5 поездок с ним и 5 без не
 * сравнят по WL (beacon-direct, probes, время «маяк -> 6/6»). Переключатель - в «Беспровод» (Настройки).
 */
object BeaconExperiment {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("hog_beacon", Context.MODE_PRIVATE)

    fun directed(ctx: Context): Boolean = sp(ctx).getBoolean("directed", false)

    fun setDirected(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("directed", on).apply()

    /** Шлюзы IPv4 сети машины (из её маршрутов); пусто - не нашли, опыт тогда ничего не шлёт. */
    fun gateways(ctx: Context, net: Network): List<InetAddress> = try {
        val lp = ctx.getSystemService(ConnectivityManager::class.java).getLinkProperties(net)
        targets(lp?.routes.orEmpty().mapNotNull { r -> r.gateway?.takeIf { r.hasGateway() } })
    } catch (_: Exception) {
        emptyList()
    }

    /** Только IPv4, без 0.0.0.0, без повторов: чистая логика под тест. */
    fun targets(gateways: List<InetAddress>): List<InetAddress> =
        gateways.filterIsInstance<Inet4Address>().filter { !it.isAnyLocalAddress }.distinct()
}
