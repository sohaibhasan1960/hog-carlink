package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor

/**
 * HOG CarLink: звук плана заучивания (аят за аятом, отдельные файлы everyayah).
 *
 * Паузы между аятами - в самих записях: у «الحصري المعلّم» после аята 3-4 с тишины (время повторить за чтецом),
 * у ряда чтецов 1-2 с в начале файла. Свой SilenceSkippingAudioProcessor: тишина короче [MIN_SILENCE_US] (1.5 с) остаётся
 * как есть (паузы самого чтения у Хусари и Минщави - до 1 с, замерено), длиннее - ужимается до [KEEP_SILENCE_US].
 * У «المعلّم» ужимаются и его паузы внутри аята (1.7-2.2 с, на повтор). Включается skipSilenceEnabled
 * (было HifzPrefs.trimPauses). С ADR 0072 не включается никогда: сокращение задевало и паузы чтения внутри аята, а план
 * звучит слитным отрезком файла суры. Процессор оставлен в цепочке выключенным.
 *
 * Буфер впрок больше стандартного: файлы короткие (5-20 с), сеть в машине рвётся - пусть заранее лежат
 * следующие аяты, а не один-два.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object HifzAudio {
    const val MIN_SILENCE_US = 1_500_000L
    const val KEEP_SILENCE_US = 800_000L

    fun renderers(ctx: Context): DefaultRenderersFactory = object : DefaultRenderersFactory(ctx) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(
                    arrayOf(),
                    // доля 0.2 от лишней тишины, но не больше KEEP; громкость в ужатой тишине - 10 %; порог - как у Media3
                    SilenceSkippingAudioProcessor(MIN_SILENCE_US, 0.2f, KEEP_SILENCE_US, 10, 1024),
                    SonicAudioProcessor(),
                ))
                .build()
    }

    /** Сокращать тишину; план с ADR 0072 всегда передаёт false. */
    fun trim(e: androidx.media3.exoplayer.ExoPlayer, on: Boolean) {
        e.skipSilenceEnabled = on
    }

    /** Впрок 1-3 мин вместо 50 с; старт после 2.5 с, как у стандартного. */
    fun loadControl(): LoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(60_000, 180_000, 2_500, 5_000)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
}
