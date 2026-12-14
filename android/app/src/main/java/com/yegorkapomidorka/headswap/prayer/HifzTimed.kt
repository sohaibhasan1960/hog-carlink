package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.quran.Quran
import com.yegorkapomidorka.headswap.quran.QuranPages
import org.json.JSONObject

/**
 * HOG CarLink (05 R9/R10, ADR 0052): план заучивания из одного файла суры mp3quran и времени аятов (Timing API v4).
 * Чистая логика без плеера и сети: разбор и проверка времени, отрезки суры для очереди плана.
 *
 * Файл суры не меняется никогда: повтор, границы аятов и сокращение тишины - только при воспроизведении (отрезок
 * ClippingConfiguration + SilenceSkippingAudioProcessor). Время чтеца, которое не прошло проверку, - не используем:
 * весь сеанс идёт по аятам everyayah (запасной путь, например без сети для времени аятов). Тишину план с ADR 0072
 * не сокращает.
 */
object HifzTimed {
    /** Запись времени: аят (0 - басмала перед сурой), начало и конец в файле суры, мс. */
    class Timing(val ayah: Int, val startMs: Long, val endMs: Long)

    /**
     * Чтецы плана, у которых mp3quran есть с временем аятов и граница аята проверена замером (2026-12-12, суры 36, 67,
     * 112): ни одно начало аята не попало на звук (0 %). Решение менеджера после ревью G4: порог 1 % - аль-Афаси,
     * Сахль Ясин, ас-Суэйси, Наина (1.6-2.5 %) убраны. Остальные - на everyayah до проверки на слух: у них 7-37 %.
     * С ADR 0076 (решение владельца 2026-12-14: «كافة القراء») выбор не ограничен этим списком: страницу читает любой
     * из 33 чтецов сур ([HifzPrefs.reciter]); список остаётся записью замера - у этих граница страницы чистая.
     * «المعلّم» на mp3quran нет вовсе. عبدالباسط на mp3quran - 32 кбит/с 11 кГц против 192 кбит/с на everyayah: оставлен.
     */
    val VOICES: Set<QuranPages.Voice> = setOf(
        QuranPages.Voice.HUSARY, QuranPages.Voice.MINSHAWI, QuranPages.Voice.AYYUB,
        QuranPages.Voice.JIBREEL, QuranPages.Voice.TABLAWI, QuranPages.Voice.ALAQMI,
    )

    /** Запас тишины до начала аята (не раньше конца предыдущего): первая буква не срезается. */
    const val LEAD_MS = 150L

    const val API = "https://api.mp3quran.net/v4/recitations/"

    /** Чтец сур с тем же голосом (имена enum совпадают) или null - у голоса нет файла суры с временем. */
    fun reciter(voice: QuranPages.Voice): Quran.Reciter? =
        if (voice in VOICES) Quran.Reciter.values().firstOrNull { it.name == voice.name } else null

    /** Код чтения mp3quran v4 («mahmoud-husary/r1») из адреса сервера чтеца. */
    fun code(r: Quran.Reciter): String = r.server.substringAfter("/audio/").trimEnd('/')

    fun timingsUrl(r: Quran.Reciter, surah: Int): String = "$API${code(r)}/surahs/$surah/ayah-timings"

    /** Ответ Timing API v4: {"data":{"surah":N,"ayahs":[[аят, начало, конец], ...]}}. Не разобрался - null. */
    fun parse(json: String): List<Timing>? = try {
        val a = JSONObject(json).getJSONObject("data").getJSONArray("ayahs")
        (0 until a.length()).map { i ->
            val x = a.getJSONArray(i)
            Timing(x.getInt(0), x.getLong(1), x.getLong(2))
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Время суры годится, только если это басмала 0 (может не быть) и затем аяты 1..N подряд без пропусков и повторов
     * (N - число аятов суры), каждое начало не раньше конца предыдущего. Чтец, повторивший аяты в записи (аль-Аджми,
     * сура 67: 9-12 дважды), или другой счёт аятов - мимо: такую суру играет everyayah.
     */
    fun valid(t: List<Timing>, surah: Int): Boolean {
        if (surah !in 1..Quran.SURAHS || t.isEmpty()) return false
        val body = if (t[0].ayah == 0) t.drop(1) else t
        if (body.size != QuranPages.ayahCount(surah)) return false
        if (body.withIndex().any { (i, x) -> x.ayah != i + 1 }) return false
        for (i in t.indices) {
            if (t[i].startMs < 0 || t[i].endMs < t[i].startMs) return false
            if (i > 0 && t[i].startMs < t[i - 1].endMs) return false
        }
        return true
    }

    /** Суры, чьё время нужно очереди: суры её аятов и аль-Фатиха, если басмалы нет в записи суры (решает [segments]). */
    fun surahsFor(queue: List<QuranPages.Item>): Set<Int> {
        val out = sortedSetOf<Int>()
        for (it in queue) if (it.ayah > 0) out += it.ayah / 1000
        if (queue.any { it.ayah == 0 }) out += 1
        return out
    }

    /**
     * Отрезки суры для очереди плана. Подряд идущие аяты одного файла (в том числе через границу страницы) - один
     * элемент плеера без стыков; повтор аята, новый повтор страницы, переход в другой файл - новый элемент.
     * Начало отрезка - за [LEAD_MS] до аята (не раньше конца предыдущей записи), конец - начало следующей записи
     * файла (не «конец» аята: он чаще попадает на хвост звука), у последней - конец файла.
     * Басмала: запись 0 суры, если есть; иначе аят 1 аль-Фатихи, как в everyayah. null - нужного времени нет.
     */
    fun segments(
        queue: List<QuranPages.Item>, timings: Map<Int, List<Timing>>, edges: ((Int) -> IntArray?)? = null, url: (Int) -> String,
    ): List<HifzMath.Seg>? {
        // для каждого элемента очереди: (сура-файл, номер записи в времени этого файла)
        val at = ArrayList<Pair<Int, Int>>(queue.size)
        for ((i, item) in queue.withIndex()) {
            val pos = if (item.ayah == 0) {
                val s = queue.drop(i + 1).firstOrNull { it.ayah > 0 }?.ayah?.div(1000) ?: return null
                val t = timings[s] ?: return null
                if (t.isNotEmpty() && t[0].ayah == 0) s to 0
                else {
                    val f = timings[1] ?: return null
                    1 to f.indexOfFirst { it.ayah == 1 }.takeIf { it >= 0 }.let { it ?: return null }
                }
            } else {
                val s = item.ayah / 1000
                val t = timings[s] ?: return null
                s to t.indexOfFirst { it.ayah == item.ayah % 1000 }.let { if (it < 0) return null else it }
            }
            at += pos
        }
        val out = ArrayList<HifzMath.Seg>()
        var i = 0
        while (i < queue.size) {
            val (s, k0) = at[i]
            var j = i
            // продолжать, пока следующий элемент очереди - следующая запись того же файла и не повтор того же элемента
            while (j + 1 < queue.size && at[j + 1].first == s && at[j + 1].second == at[j].second + 1 && queue[j + 1] != queue[j] &&
                queue[j + 1].rep == queue[j].rep) j++
            val t = timings.getValue(s)
            val prevEnd = if (k0 > 0) t[k0 - 1].endMs else 0L
            var start = maxOf(prevEnd, t[k0].startMs - LEAD_MS, 0L)
            val kLast = at[j].second
            var end = t.getOrNull(kLast + 1)?.startMs
            // ADR 0077: края страницы по замеру (HifzEdges): где начало или конец страницы попадали на голос - раньше,
            // до ближайшей тишины. Только на краях блока «страница × повтор» (начало и конец отрезка страницы)
            val pageStart = i == 0 || queue[i - 1].page != queue[i].page || queue[i - 1].rep != queue[i].rep
            val pageEnd = j + 1 == queue.size || queue[j + 1].page != queue[j].page || queue[j + 1].rep != queue[j].rep
            edges?.invoke(queue[i].page)?.let { e -> if (pageStart && queue[i].ayah > 0 && e[0] > 0) start = maxOf(0L, start - e[0]) }
            edges?.invoke(queue[j].page)?.let { e ->
                val en = end
                if (pageEnd && en != null && e[1] > 0 && en - e[1] > start) end = en - e[1]
            }
            val offsets = LongArray(j - i + 1) { n -> if (n == 0) 0L else t[k0 + n].startMs - start }
            out += HifzMath.Seg(url(s), start, end, i, offsets)
            i = j + 1
        }
        return out
    }
}
