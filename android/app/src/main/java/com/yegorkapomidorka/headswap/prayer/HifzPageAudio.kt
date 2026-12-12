package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import com.yegorkapomidorka.headswap.quran.QuranPages
import java.io.File

/**
 * HOG CarLink: страницы плана, уже собранные одним WAV на телефоне пользователя (до hog.57).
 *
 * Раньше аяты everyayah страницы декодировались, тишина по краям обрезалась и всё писалось одним WAV с границами
 * аятов. С hog.57 (05 R10, ADR 0052) новые страницы так не собираются: запись не меняется, повтор и тишина - только
 * при воспроизведении. Уже собранные страницы остаются и играют как раньше: удалять звук у пользователей - решение
 * владельца (строка 108 плана). Поэтому здесь только чтение: ничего не пишется и не удаляется.
 *
 * Лежат в cacheDir/hifz-pages/v2/<чтец>/<страница>.wav (+ .idx: начало и конец каждого файла страницы, мс).
 */
object HifzPageAudio {
    /** Версия нарезки прежней сборки (папка). */
    private const val CUT = "v2"

    /** Страница: WAV и начало/конец каждого файла страницы (порядок [QuranPages.files]), мс. */
    class Page(val wav: File, val startMs: LongArray, val endMs: LongArray)

    private fun dir(ctx: Context, voice: QuranPages.Voice) = File(ctx.cacheDir, "hifz-pages/$CUT/${voice.folder}")

    /** Уже собранная страница или null. */
    fun cached(ctx: Context, voice: QuranPages.Voice, page: Int): Page? {
        val d = dir(ctx, voice)
        val wav = File(d, "$page.wav")
        val idx = File(d, "$page.idx")
        if (!wav.isFile || !idx.isFile) return null
        return try {
            val parts = idx.readText().trim().split('\n').map { l -> l.split(' ').map { it.toLong() } }
            if (parts.size != QuranPages.files(page).size) return null
            Page(wav, LongArray(parts.size) { parts[it][0] }, LongArray(parts.size) { parts[it][1] })
        } catch (_: Exception) {
            null
        }
    }
}
