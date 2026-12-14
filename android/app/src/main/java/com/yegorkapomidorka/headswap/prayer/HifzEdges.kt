package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import com.yegorkapomidorka.headswap.AppLog
import org.json.JSONObject

/**
 * HOG (ADR 0077): поправки краёв страницы для каждого чтеца сур - замер на ПК 2026-12-14 по времени аятов mp3quran и
 * самому звуку (`assets/quran/page_edges.json`). Страница -> [начать раньше на мс, кончить раньше на мс]; только где
 * граница по времени аятов попадала на голос. Звука в файле нет - только числа.
 */
object HifzEdges {
    private const val ASSET = "quran/page_edges.json"
    @Volatile private var all: JSONObject? = null

    /** Поправки чтеца [reciter] (имя enum Quran.Reciter); нет данных - пусто. */
    fun of(ctx: Context, reciter: String): Map<Int, IntArray> {
        val root = all ?: try {
            JSONObject(ctx.assets.open(ASSET).bufferedReader().use { it.readText() }).also { all = it }
        } catch (e: Exception) {
            AppLog.i("حفظ: края страниц не прочитаны: ${e.javaClass.simpleName}", true)
            return emptyMap()
        }
        return parse(root.optJSONObject(reciter) ?: return emptyMap())
    }

    /** {"559":[140,0], ...} -> страница -> [начало, конец]. */
    fun parse(o: JSONObject): Map<Int, IntArray> {
        val out = HashMap<Int, IntArray>()
        for (k in o.keys()) {
            val a = o.getJSONArray(k)
            out[k.toInt()] = intArrayOf(a.getInt(0), a.getInt(1))
        }
        return out
    }
}
