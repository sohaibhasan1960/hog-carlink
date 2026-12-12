package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.quran.Quran
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * HOG CarLink (05 R9): время аятов mp3quran (Timing API v4), один небольшой JSON на суру. Проверенное время лежит в
 * filesDir/hifz-timings/<чтение>/<сура>.json навсегда (несколько КБ на суру): повторно сеть не нужна.
 * Только чтение GET без данных пользователя; User-Agent - имя приложения. Не с главной нити.
 */
object AyahTimings {
    private const val TIMEOUT_MS = 10_000
    const val USER_AGENT = "HOG CarLink"

    private fun file(ctx: Context, r: Quran.Reciter, surah: Int) =
        File(ctx.applicationContext.filesDir, "hifz-timings/${HifzTimed.code(r).replace('/', '_')}/$surah.json")

    /** Время суры: с диска или из сети (и на диск). Нет сети или время не прошло проверку - null. */
    fun load(ctx: Context, r: Quran.Reciter, surah: Int): List<HifzTimed.Timing>? {
        val f = file(ctx, r, surah)
        if (f.isFile) {
            HifzTimed.parse(f.readText())?.takeIf { HifzTimed.valid(it, surah) }?.let { return it }
        }
        val json = try {
            val c = URL(HifzTimed.timingsUrl(r, surah)).openConnection() as HttpURLConnection
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", USER_AGENT)
            try {
                if (c.responseCode != 200) {
                    AppLog.i("حفظ: время аятов ${HifzTimed.code(r)} сура $surah - HTTP ${c.responseCode}", true)
                    return null
                }
                c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            AppLog.i("حفظ: время аятов ${HifzTimed.code(r)} сура $surah не загружено: ${e.javaClass.simpleName}", true)
            return null
        }
        val t = HifzTimed.parse(json)
        if (t == null || !HifzTimed.valid(t, surah)) {
            AppLog.i("حفظ: время аятов ${HifzTimed.code(r)} сура $surah не прошло проверку (${t?.size ?: -1} записей) - everyayah", true)
            return null
        }
        try {
            f.parentFile?.mkdirs()
            f.writeText(json)
        } catch (_: Exception) {
        }
        return t
    }

    /** Время всех [surahs] или null, если хоть одной нет: сеанс тогда целиком по everyayah. */
    fun loadAll(ctx: Context, r: Quran.Reciter, surahs: Set<Int>): Map<Int, List<HifzTimed.Timing>>? {
        val out = HashMap<Int, List<HifzTimed.Timing>>()
        for (s in surahs) out[s] = load(ctx, r, s) ?: return null
        return out
    }
}
