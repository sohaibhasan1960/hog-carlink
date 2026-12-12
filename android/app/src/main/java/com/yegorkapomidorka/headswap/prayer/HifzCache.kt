package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.yegorkapomidorka.headswap.AppLog
import java.io.File

/**
 * HOG CarLink: кэш звука плана заучивания. Страница повторяется много раз - качаем её один раз, повторы и следующее
 * прослушивание идут из кэша (и без сети).
 *
 * Два кэша, у каждого своя папка (один SimpleCache на папку - иначе Media3 не даёт):
 * - аяты everyayah - как раньше, cacheDir/hifz-audio, 300 МБ (у пользователей уже лежат, не трогаем);
 * - файлы сур mp3quran (05 R9/R13) - filesDir/hifz-surah, [SURAH_MAX_BYTES]: cacheDir система чистит, а страницы
 *   текущего и следующего ворда должны пережить ночь. Файл кладётся как есть, без изменений.
 * Запросы - только с User-Agent имени приложения, без идентификатора устройства (05 R16).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object HifzCache {
    private const val MAX_BYTES = 300L * 1024 * 1024
    const val SURAH_MAX_BYTES = 500L * 1024 * 1024
    /** Заранее качается только небольшой файл следующей суры: длинные суры (аль-Бакара ~100 МБ) идут потоком. */
    private const val PREFETCH_MAX_BYTES = 40L * 1024 * 1024
    @Volatile private var cache: SimpleCache? = null
    @Volatile private var surahCache: SimpleCache? = null
    @Volatile private var db: StandaloneDatabaseProvider? = null

    @Synchronized
    private fun db(ctx: Context): StandaloneDatabaseProvider = db ?: StandaloneDatabaseProvider(ctx.applicationContext).also { db = it }

    @Synchronized
    private fun cache(ctx: Context, surah: Boolean): SimpleCache = if (surah) {
        surahCache ?: SimpleCache(File(ctx.applicationContext.filesDir, "hifz-surah"), LeastRecentlyUsedCacheEvictor(SURAH_MAX_BYTES), db(ctx))
            .also { surahCache = it }
    } else {
        cache ?: SimpleCache(File(ctx.applicationContext.cacheDir, "hifz-audio"), LeastRecentlyUsedCacheEvictor(MAX_BYTES), db(ctx))
            .also { cache = it }
    }

    /** [surah] - файлы сур mp3quran (filesDir), иначе аяты everyayah (прежний кэш). */
    fun dataSource(ctx: Context, surah: Boolean = false): DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache(ctx, surah))
        .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory().setUserAgent(AyahTimings.USER_AGENT).setAllowCrossProtocolRedirects(true))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /** Заранее в кэш, по одному и без повторов (следующие страницы плана); слишком большие файлы - пропустить. */
    private val background = SerialOnce(java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "hifz-prefetch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    })

    fun prefetch(ctx: Context, urls: List<String>, surah: Boolean) {
        val app = ctx.applicationContext
        for (u in urls) background.submit(u) { fetch(app, u, surah) }
    }

    private fun fetch(ctx: Context, url: String, surah: Boolean) {
        val ds = dataSource(ctx, surah).createDataSource()
        try {
            val len = ds.open(DataSpec(Uri.parse(url)))
            if (len != androidx.media3.common.C.LENGTH_UNSET.toLong() && len > PREFETCH_MAX_BYTES) return
            val b = ByteArray(16 * 1024)
            while (ds.read(b, 0, b.size) >= 0) { }
        } catch (e: Exception) {
            AppLog.i("حفظ: заранее не скачано: ${e.javaClass.simpleName}", true)
        } finally {
            try { ds.close() } catch (_: Exception) { }
        }
    }
}
