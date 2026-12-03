package com.yegorkapomidorka.headswap.link.car

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wi-Fi точка доступа машины (ГУ раздаёт её сам): по ней телефон входит в сеть машины через WifiNetworkSpecifier, не теряя
 * интернет основной сети. Отдельный файл prefs `car_wifi`, исключён из бэкапа (res/xml/backup_rules.xml, data_extraction_rules.xml).
 * SSID и пароль не пишем никуда, кроме этого файла и экрана настроек: ни в WLog, ни в AppLog, ни в отчёт.
 *
 * HOG CarLink: помним несколько машин. Новая сеть становится текущей, прежняя уходит в запас ([others], до [MAX_OTHERS]):
 * лог 2026-11-21 - сеть второй машины затёрла сеть ID.6, и дома ID.6 15 минут не подключалась по Wi-Fi.
 */
class CarWifi(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("car_wifi", Context.MODE_PRIVATE)

    val ssid: String? get() = sp.getString("ssid", null)

    /** Пароль WPA2/WPA3; пустая строка (или null) - открытая сеть. */
    val pass: String get() = sp.getString("pass", null).orEmpty()

    val isSet: Boolean get() = !ssid.isNullOrEmpty()

    /** 6/6 уже поднимались в этой сети: ГУ подключается через свой Wi-Fi, сеть машины просим без ожидания. Сбрасывается сменой SSID. */
    val proven: Boolean get() = sp.getBoolean("proven", false)

    fun markProven() {
        sp.edit().putBoolean("proven", true).apply()
    }

    /**
     * Защита, с которой вход в сеть машины уже удался ("open"/"wpa2"/"wpa3"), или null. Android считает WPA2 и WPA3 с одним
     * SSID разными сетями и даёт им разные случайные MAC: ГУ видит новое устройство (Павел 2026-10-19: 4 дубля в Known devices).
     */
    val sec: String? get() = sp.getString("sec", null)

    fun rememberSec(label: String) {
        if (label != sec) sp.edit().putString("sec", label).apply()
    }

    fun save(ssid: String, pass: String) {
        val cur = current()
        val rest = others().filter { it.ssid != ssid }.toMutableList()
        if (cur != null && cur.ssid != ssid) rest.add(0, cur)      // прежняя машина - в запас, а не в никуда
        val ed = sp.edit().putString("ssid", ssid).putString("pass", pass)
        if (ssid != this.ssid) ed.remove("proven")
        if (ssid != this.ssid || pass != this.pass) ed.remove("sec")
        ed.putString("others", encode(rest.take(MAX_OTHERS)))
        ed.apply()
    }

    /** «Забыть машину»: текущая сеть удаляется, её место занимает следующая сохранённая (если есть). */
    fun clear() {
        val rest = others()
        sp.edit().clear().apply()
        val next = rest.firstOrNull() ?: return
        apply(next, rest.drop(1))
    }

    /** Сохранённых сетей всего (текущая + запас). */
    val count: Int get() = (if (isSet) 1 else 0) + others().size

    /**
     * Текущая сеть не видна в последнем скане, а одна из запасных видна - сделать её текущей. true - переключились.
     * [visible] - SSID из [WifiScan.nearby]; пустой список (нет разрешения или скана) ничего не меняет.
     */
    fun preferVisible(visible: Set<String>): Boolean {
        if (visible.isEmpty()) return false
        val cur = current() ?: return false
        if (cur.ssid in visible) return false
        val rest = others()
        val hit = rest.firstOrNull { it.ssid in visible } ?: return false
        apply(hit, listOf(cur) + rest.filter { it !== hit })
        return true
    }

    /** Текущая сеть не нашлась: следующая сохранённая становится текущей, текущая - в конец запаса. true - переключились. */
    fun rotate(): Boolean {
        val cur = current() ?: return false
        val rest = others()
        if (rest.isEmpty()) return false
        apply(rest.first(), rest.drop(1) + cur)
        return true
    }

    private data class Net(val ssid: String, val pass: String, val sec: String?, val proven: Boolean)

    private fun current(): Net? = ssid?.takeIf { it.isNotEmpty() }?.let { Net(it, pass, sec, proven) }

    private fun others(): List<Net> = try {
        val a = JSONArray(sp.getString("others", null) ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val s = o.optString("ssid").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Net(s, o.optString("pass"), o.optString("sec").takeIf { it.isNotEmpty() }, o.optBoolean("proven"))
        }
    } catch (e: Exception) {
        // HOG: испорченный список машин - иначе «вторая машина пропала» без следа; имена сетей не пишем (ревью п.96)
        com.yegorkapomidorka.headswap.AppLog.e("CarWifi: список сохранённых сетей не читается: ${e.javaClass.simpleName}")
        emptyList()
    }

    private fun apply(cur: Net, rest: List<Net>) {
        val ed = sp.edit().putString("ssid", cur.ssid).putString("pass", cur.pass).putBoolean("proven", cur.proven)
        if (cur.sec != null) ed.putString("sec", cur.sec) else ed.remove("sec")
        ed.putString("others", encode(rest.take(MAX_OTHERS))).apply()
    }

    private fun encode(list: List<Net>): String = JSONArray().apply {
        for (n in list) put(JSONObject().put("ssid", n.ssid).put("pass", n.pass).put("sec", n.sec ?: "").put("proven", n.proven))
    }.toString()

    companion object {
        const val MAX_OTHERS = 3
    }
}
