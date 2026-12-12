package com.yegorkapomidorka.headswap.aa

import java.util.concurrent.atomic.AtomicLong

/**
 * HOG CarLink 02 R9: инъекция видеосбоев для стенда (как «Video fault injection» Open Headunit). Значения задаёт только
 * `VideoFaultControl` из src/debug/java (сборки debug и smoke, файл `video_faults.txt`); в release заглушка его не
 * трогает, и всё здесь - ноль, крючки ничего не делают.
 * - [dropEvery] = N: каждый N-й не-IDR кадр AA теряется на входе декодера (транскодер: как переполнение [FeedQueue],
 *   мост получает onNeedAaKeyFrame и считает потерю; проброс: [RefDecoder] теряет опорную картинку до IDR от AA).
 * - [decoderDelayMs]: задержка перед каждым кадром в декодер (медленный декодер: очереди копятся, затем переполнение).
 */
object VideoFaults {
    @Volatile var dropEvery = 0
        private set
    @Volatile var decoderDelayMs = 0
        private set
    private val seen = AtomicLong()

    val active: Boolean get() = dropEvery > 0 || decoderDelayMs > 0

    fun set(drop: Int, delayMs: Int) {
        dropEvery = drop.coerceIn(0, 100_000)
        decoderDelayMs = delayMs.coerceIn(0, 2_000)
        seen.set(0)
    }

    /** Потерять ли этот кадр. IDR не теряется никогда: им сбой и лечится. */
    fun dropFrame(idr: Boolean): Boolean {
        val n = dropEvery
        if (n <= 0 || idr) return false
        return seen.incrementAndGet() % n == 0L
    }

    /** Задержка медленного декодера; на нити кормления декодера, не под монитором моста. */
    fun delayDecoder() {
        val d = decoderDelayMs
        if (d <= 0) return
        try {
            Thread.sleep(d.toLong())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Разбор `drop=N delay=MS` (пробелы, переводы строк или запятые; пусто/нет файла = выключено). */
    fun parse(text: String?): Pair<Int, Int> {
        if (text == null) return 0 to 0
        var drop = 0
        var delay = 0
        for (tok in text.split(Regex("""[\s,;]+"""))) {
            val kv = tok.split('=', limit = 2)
            if (kv.size != 2) continue
            val v = kv[1].trim().toIntOrNull() ?: continue
            when (kv[0].trim().lowercase()) {
                "drop" -> drop = v
                "delay" -> delay = v
            }
        }
        return drop.coerceIn(0, 100_000) to delay.coerceIn(0, 2_000)
    }
}
