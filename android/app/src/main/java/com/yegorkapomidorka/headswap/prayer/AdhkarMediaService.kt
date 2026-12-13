package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import android.content.Intent
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.quran.Quran
import com.yegorkapomidorka.headswap.quran.QuranPages
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * HOG CarLink: «Намаз и азкары» на экране машины - медиа-приложение Android Auto. Список: утренние и вечерние азкары
 * (слушать) и время намаза на сегодня (нажатие - азан). Звук играет PrayerPlayer; сессия общая ([PrayerSession]),
 * поэтому кнопка «Стоп» на экране машины работает и для азана по будильнику.
 * Для приложений не из Play в Android Auto нужно включить «Неизвестные источники» (настройки разработчика AA).
 */
class AdhkarMediaService : MediaBrowserService() {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /**
     * Индикатор намаза: строка с отсчётом во вкладке «مواقيت» обновляется раз в минуту, а название вкладки (без отсчёта,
     * только намаз и время) - лишь когда оно меняется: обновление корня перестраивает вкладки Android Auto.
     */
    private var lastTab: String? = null
    private val tick = object : Runnable {
        override fun run() {
            val tab = PrayerIndicatorText.now(this@AdhkarMediaService)?.tab
            if (tab != lastTab) {
                lastTab = tab
                notifyChildrenChanged(ROOT)
            }
            notifyChildrenChanged(TIMES)
            main.postDelayed(this, 60_000)
        }
    }

    // G10 (08 R15): на Android 10-12 выбранный язык приложения (по умолчанию арабский) знает только обёрнутый контекст
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.yegorkapomidorka.headswap.AppLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        sessionToken = PrayerSession.get(this).sessionToken
        lastTab = PrayerIndicatorText.now(this)?.tab
        main.postDelayed(tick, 60_000)
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        super.onDestroy()
    }

    /** HOG (05 R5): сколько вкладок в корне разрешил Android Auto (rootHints); без подсказки - 4. */
    private var rootLimit = ROOT_TABS

    /** Подсказка Android Auto: списки, а не сетка - длинные арабские названия сур и глав в сетке обрезаются. */
    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot {
        val limit = rootHints?.getInt(ROOT_CHILDREN_LIMIT, 0) ?: 0
        val flags = rootHints?.getInt(ROOT_CHILDREN_FLAGS, -1) ?: -1
        rootLimit = RootTree.limit(limit)
        // HOG (05 R6, замер): кто и с какими подсказками открывает дерево - до любой правки «تعذّر تحميل اختياراتك»
        com.yegorkapomidorka.headswap.AppLog.i("AA дерево: onGetRoot $clientPackageName limit=$limit flags=$flags -> вкладок $rootLimit", true)
        return BrowserRoot(ROOT, Bundle().apply {
            putBoolean(CONTENT_STYLE_SUPPORTED, true)
            putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST)
            putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST)
        })
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val out = ArrayList<MediaBrowser.MediaItem>()
        when (parentId) {
            ROOT -> {
                // HOG (05 R5): в корне только вкладки для просмотра и не больше 4 (content-hierarchy): азкары утра и
                // вечера и аудиотека - внутри «الأذكار»
                val tabs = ArrayList<MediaBrowser.MediaItem>()
                if (Adhkar.enabled) tabs.add(item(ADHKAR, getString(R.string.aa_tab_adhkar), null, playable = false))
                else {
                    // HOG (ADR 0072): азкары приостановлены - вкладки «الأذكار» нет; аудиотека, если есть, своей вкладкой
                    val books = AudioBook.Library(this).books()
                    if (books.isNotEmpty()) tabs.add(item(LIBRARY, getString(R.string.ab_title), resources.getQuantityString(R.plurals.ab_books_pl, books.size, books.size), playable = false))
                }
                tabs.add(item(QURAN, getString(R.string.qr_title), QuranPrefs(this).reciter.nameAr, playable = false))
                val hp = HifzPrefs(this).page
                tabs.add(item(HIFZ, getString(R.string.hf_title), getString(R.string.hf_page_title, hp, hifzNames(hp)), playable = false))
                // HOG: как в Hocom - следующий намаз / отсчёт икамы прямо в названии вкладки
                val ind = PrayerIndicatorText.now(this)
                tabs.add(item(TIMES, ind?.tab ?: getString(R.string.pr_car_times), PrayerPrefs(this).place.ifBlank { null }, playable = false))
                out.addAll(tabs.take(rootLimit))
            }
            ADHKAR -> {
                if (Adhkar.enabled) {
                    out.add(item(PrayerPlayer.What.MORNING.name, getString(R.string.pr_morning), null, playable = true))
                    out.add(item(PrayerPlayer.What.EVENING.name, getString(R.string.pr_evening), null, playable = true))
                }
                val books = AudioBook.Library(this).books()
                // одна книга - сразу её главы, несколько - список книг
                if (books.size == 1) out.add(item(BOOK + books[0].id, AudioBook.displayName(books[0].name), resources.getQuantityString(R.plurals.ab_chapters_pl, books[0].chapters.size, books[0].chapters.size), playable = false))
                else if (books.isNotEmpty()) out.add(item(LIBRARY, getString(R.string.ab_title), resources.getQuantityString(R.plurals.ab_books_pl, books.size, books.size), playable = false))
            }
            QURAN -> {
                val q = QuranPrefs(this)
                if (q.lastSurah in 1..Quran.SURAHS) {
                    out.add(item("QURAN:${q.lastSurah}:${q.lastPosMs}", getString(R.string.qr_continue, Quran.name(q.lastSurah)), null, playable = true))
                }
                for (n in 1..Quran.SURAHS) out.add(item("QURAN:$n:0", "$n. ${Quran.name(n)}", null, playable = true))
            }
            HIFZ -> {
                // текущая страница плана, затем соседние: в машине без клавиатуры номер не набрать
                val h = HifzPrefs(this)
                val rep = if (h.repeat == 0) getString(R.string.hf_repeat_inf) else getString(R.string.hf_times, h.repeat)
                val sub = getString(R.string.hf_car_sub, rep)
                // HOG: мусхаф на экране машины (на стоянке)
                out.add(item(MUSHAF, getString(R.string.mf_car), getString(R.string.mf_car_sub), playable = true))
                // текущая страница плана сразу, затем все 604 страницы по 30 джузам (без клавиатуры - листать джуз)
                out.add(item("HIFZ:${h.page}", getString(R.string.hf_car_listen, h.page, hifzNames(h.page)), sub, playable = true))
                for (j in 1..30) {
                    val pages = (1..QuranPages.PAGES).filter { QuranPages.juzOf(it) == j }
                    out.add(item(JUZ + j, getString(R.string.hf_car_juz, j), getString(R.string.hf_car_juz_pages, pages.first(), pages.last()), playable = false))
                }
            }
            LIBRARY -> for (b in AudioBook.Library(this).books()) {
                out.add(item(BOOK + b.id, AudioBook.displayName(b.name), resources.getQuantityString(R.plurals.ab_chapters_pl, b.chapters.size, b.chapters.size), playable = false))
            }
            TIMES -> {
                val prefs = PrayerPrefs(this)
                val zone = ZoneId.systemDefault()
                val day = prefs.day(LocalDate.now(zone), zone)
                if (day == null) {
                    out.add(item(PrayerPlayer.What.TEST_ADHAN.name, getString(R.string.pr_no_place), null, playable = true))
                } else {
                    PrayerIndicatorText.now(this)?.let { ind ->
                        out.add(item(PrayerPlayer.What.TEST_ADHAN.name + ":" + ind.state.prayer.name, ind.short, ind.tip, playable = true))
                    }
                    val hm = DateTimeFormatter.ofPattern("HH:mm")
                    for (p in Prayer.values()) {
                        val t = hm.format(Instant.ofEpochMilli(day[p]).atZone(zone))
                        val sub = if (p != Prayer.SUNRISE && prefs.iqamaOn)
                            getString(R.string.pr_iqama_short, hm.format(Instant.ofEpochMilli(day[p] + prefs.iqamaMinutes(p) * 60_000L).atZone(zone))) else null
                        out.add(item(PrayerPlayer.What.TEST_ADHAN.name + ":" + p.name, "${PrayerPlayer.prayerName(this, p)}  $t", sub, playable = true))
                    }
                }
                // HOG (04 R12): мечеть рядом - карты с поиском (последним: времена важнее)
                out.add(item(PrayerMosque.MEDIA_ID, getString(R.string.pr_mosque), getString(R.string.pr_mosque_sub), playable = true))
            }
        }
        if (parentId.startsWith(JUZ)) parentId.removePrefix(JUZ).toIntOrNull()?.let { j ->
            val h = HifzPrefs(this)
            val rep = if (h.repeat == 0) getString(R.string.hf_repeat_inf) else getString(R.string.hf_times, h.repeat)
            for (pg in (1..QuranPages.PAGES).filter { QuranPages.juzOf(it) == j }) {
                out.add(item("HIFZ:$pg", getString(R.string.hf_car_listen, pg, hifzNames(pg)), getString(R.string.hf_car_sub, rep), playable = true))
            }
        }
        if (parentId.startsWith(BOOK)) AudioBook.Library(this).book(parentId.removePrefix(BOOK))?.let { b ->
            // «Продолжить» с сохранённого места, затем все главы
            if (b.lastPosMs > 0) {
                val i = b.chapterAt(b.lastPosMs)
                out.add(item("BOOK:${b.id}:-1", getString(R.string.qr_continue, b.title(i, getString(R.string.ab_chapter))), null, playable = true))
            }
            val label = getString(R.string.ab_chapter)
            for ((i, c) in b.chapters.withIndex()) {
                out.add(item("BOOK:${b.id}:${c.startMs}", b.title(i, label), b.length(i).takeIf { it > 0 }?.let { AudioBook.clock(it) }, playable = true))
            }
        }
        result.sendResult(out)
        // HOG (05 R6, замер): что и как быстро отдано; «مواقيت» обновляется раз в минуту - её только если медленно
        val ms = android.os.SystemClock.elapsedRealtime() - t0
        if (parentId != TIMES || ms > 200) com.yegorkapomidorka.headswap.AppLog.i("AA дерево: onLoadChildren $parentId -> ${out.size} за $ms мс", true)
    }

    private fun hifzNames(page: Int) = QuranPages.surahs(page).joinToString("، ") { Quran.name(it) }

    private fun item(id: String, title: String, sub: String?, playable: Boolean): MediaBrowser.MediaItem =
        MediaBrowser.MediaItem(MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(sub).build(),
            if (playable) MediaBrowser.MediaItem.FLAG_PLAYABLE else MediaBrowser.MediaItem.FLAG_BROWSABLE)

    companion object {
        // ключи androidx.media.utils.MediaConstants (без зависимости от androidx.media)
        private const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val CONTENT_STYLE_LIST = 1
        private const val ROOT = "root"
        private const val ADHKAR = "adhkar"
        /** Ключи подсказок корня androidx.media.utils.MediaConstants.BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_*. */
        private const val ROOT_CHILDREN_LIMIT = "androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_LIMIT"
        private const val ROOT_CHILDREN_FLAGS = "androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_SUPPORTED_FLAGS"
        const val ROOT_TABS = 4
        private const val TIMES = "times"
        private const val QURAN = "quran"
        private const val LIBRARY = "library"
        private const val HIFZ = "hifz"
        const val MUSHAF = "MUSHAF"
        private const val BOOK = "book:"
        private const val JUZ = "juz:"
    }
}

/** HOG (05 R5): правило корня дерева - не больше 4 вкладок и не больше, чем разрешил Android Auto (0 - без подсказки). */
object RootTree {
    fun limit(hint: Int): Int = if (hint <= 0) AdhkarMediaService.ROOT_TABS else minOf(hint, AdhkarMediaService.ROOT_TABS)
}

/** Одна медиа-сессия на процесс: её видит Android Auto (AdhkarMediaService) и ею управляет PrayerPlayer. */
object PrayerSession {
    @Volatile private var session: MediaSession? = null

    @Synchronized
    fun get(ctx: Context): MediaSession {
        session?.let { return it }
        val app = ctx.applicationContext
        val s = MediaSession(app, "hog-prayer")
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) {
                if (mediaId == AdhkarMediaService.MUSHAF) {
                    val why = com.yegorkapomidorka.headswap.quran.CarMushaf.open(0) ?: return
                    val msg = app.getString(when (why) {
                        "moving" -> R.string.mf_car_moving
                        "nospeed" -> R.string.mf_car_nospeed
                        "transcode" -> R.string.mf_car_transcode
                        "passthrough" -> R.string.mf_car_passthrough   // 06 R13б (G1)
                        else -> R.string.mf_car_off
                    })
                    s.setPlaybackState(android.media.session.PlaybackState.Builder()
                        .setState(android.media.session.PlaybackState.STATE_ERROR, 0, 0f).setErrorMessage(msg).build())
                    return
                }
                if (mediaId == PrayerMosque.MEDIA_ID) return PrayerMosque.open(app, s)   // HOG (04 R12), вкладка «مواقيت»
                if (mediaId.startsWith("HIFZ:")) {
                    PrayerPlayer.hifz(app, mediaId.substringAfter(':').toIntOrNull() ?: HifzPrefs(app).page)
                    return
                }
                if (mediaId.startsWith("BOOK:")) {
                    val p = mediaId.split(':')
                    PrayerPlayer.book(app, p.getOrNull(1) ?: return, p.getOrNull(2)?.toLongOrNull() ?: -1)
                    return
                }
                if (mediaId.startsWith("QURAN:")) {
                    val p = mediaId.split(':')
                    PrayerPlayer.quran(app, p.getOrNull(1)?.toIntOrNull() ?: 1, p.getOrNull(2)?.toLongOrNull() ?: 0)
                    return
                }
                val what = PrayerPlayer.What.values().firstOrNull { it.name == mediaId.substringBefore(':') } ?: return
                val prayer = mediaId.substringAfter(':', "").let { n -> Prayer.values().firstOrNull { it.name == n } }
                PrayerPlayer.start(app, what, prayer)
            }

            override fun onPlay() {
                // сура на паузе - продолжить её
                if (PrayerPlayer.controllable) return PrayerPlayer.control(app, PrayerPlayer.ACTION_Q_RESUME)
                // HOG (05 R1): после полной остановки - последний долгий звук с места (план, сура, книга); только звук,
                // мусхаф сам на экран не выходит. Ничего не было - азкары по времени суток
                val q = QuranPrefs(app)
                val book = q.lastBook.takeIf { it.isNotEmpty() }?.let { AudioBook.Library(app).book(it) }
                val what = PrayerResume.onPlayAfterStop(q.lastLong, q.lastSurah, book != null)
                com.yegorkapomidorka.headswap.AppLog.i("onPlay после остановки: ${what ?: "азкары"} (последний ${q.lastLong.ifEmpty { "-" }})", true)
                when (what) {
                    PrayerPlayer.What.HIFZ -> PrayerPlayer.hifz(app, HifzPrefs(app).page, showOnCar = false)
                    PrayerPlayer.What.QURAN -> PrayerPlayer.quran(app, q.lastSurah, q.lastPosMs, showOnCar = false)
                    PrayerPlayer.What.BOOK -> PrayerPlayer.book(app, book!!.id, -1)
                    else -> {
                        val morning = java.time.LocalTime.now().hour < 12
                        PrayerPlayer.start(app, if (morning) PrayerPlayer.What.MORNING else PrayerPlayer.What.EVENING)
                    }
                }
            }

            /** Голосом в машине: «включи азкары вечера в HOG CarLink». */
            override fun onPlayFromSearch(query: String?, extras: Bundle?) {
                // «شغّل أذكار النوم»: файл из аудиотеки по имени важнее встроенных азкаров
                AudioBook.Library(app).books().let { books -> AudioBook.match(books.map { it.name }, query)?.let { return PrayerPlayer.book(app, books[it].id) } }
                // «خطة الحفظ» / «الصفحة 23»: план заучивания (номер из запроса или текущая страница плана)
                hifzPage(query)?.let { return PrayerPlayer.hifz(app, if (it == 0) HifzPrefs(app).page else it) }
                // «أذان الفجر» - азан, а не сура аль-Фаджр: ключевые слова азана/азкаров важнее названий сур
                val kw = keyword(query)
                val surah = if (kw == null) surahFor(query) else null
                when {
                    kw != null -> PrayerPlayer.start(app, kw)
                    surah != null -> PrayerPlayer.quran(app, surah)
                    else -> PrayerPlayer.start(app, whatFor(query))
                }
            }

            override fun onStop() = stopPlayer(app)

            // Коран, книга и азкары записью: настоящая пауза (позиция и полоса прокрутки остаются); азан и синтез речи - стоп
            override fun onPause() = if (PrayerPlayer.controllable) PrayerPlayer.control(app, PrayerPlayer.ACTION_Q_PAUSE) else stopPlayer(app)

            override fun onSeekTo(pos: Long) {
                if (PrayerPlayer.controllable) PrayerPlayer.control(app, PrayerPlayer.ACTION_Q_SEEK, pos)
            }

            override fun onSkipToNext() {
                if (PrayerPlayer.controllable) PrayerPlayer.control(app, PrayerPlayer.ACTION_Q_NEXT)
            }

            override fun onSkipToPrevious() {
                if (PrayerPlayer.controllable) PrayerPlayer.control(app, PrayerPlayer.ACTION_Q_PREV)
            }

            override fun onCustomAction(action: String, extras: Bundle?) {
                if (action == CA_SPEED && PrayerPlayer.quranActive) PrayerPlayer.control(app, PrayerPlayer.ACTION_Q_SPEED)
            }
        })
        stopped(s)
        session = s
        return s
    }

    private fun stopPlayer(ctx: Context) {
        try {
            ctx.startService(Intent(ctx, PrayerPlayer::class.java).setAction(PrayerPlayer.ACTION_STOP))
        } catch (_: Exception) {
        }
    }

    /** Голосом: «خطة الحفظ», «الحفظ» -> 0 (текущая страница плана); «الصفحة 23», «صفحة ٢٣» -> 23. Иначе null. */
    fun hifzPage(query: String?): Int? {
        val q = query?.lowercase() ?: return null
        val digits = q.map { ch -> if (ch in '٠'..'٩') '0' + (ch - '٠') else ch }.joinToString("")
        val n = Regex("\\d{1,3}").find(digits)?.value?.toIntOrNull()
        val page = listOf("صفحة", "صفحه", "page", "страниц").any { it in q }
        val plan = listOf("حفظ", "memoriz", "заучив").any { it in q }
        return when {
            page && n != null && n in 1..QuranPages.PAGES -> n
            plan -> 0
            else -> null
        }
    }

    /** Что включить по голосовому запросу: азан, утренние или вечерние азкары; без уточнения - по времени суток. */
    fun whatFor(query: String?): PrayerPlayer.What = keyword(query)
        ?: if (java.time.LocalTime.now().hour < 12) PrayerPlayer.What.MORNING else PrayerPlayer.What.EVENING

    /** Явная просьба: азан, азкары вечера или утра; иначе null. */
    fun keyword(query: String?): PrayerPlayer.What? {
        val q = query?.lowercase() ?: return null
        return when {
            listOf("أذان", "اذان", "adhan", "azan", "азан").any { it in q } -> PrayerPlayer.What.TEST_ADHAN
            listOf("مساء", "evening", "вечер").any { it in q } -> PrayerPlayer.What.EVENING
            listOf("صباح", "morning", "утр").any { it in q } -> PrayerPlayer.What.MORNING
            else -> null
        }
    }

    /**
     * «سورة الكهف» / «الكهف» / «كهف» в голосовом запросе -> номер суры. Сравнение целыми словами (иначе «ق» найдётся
     * внутри любого слова), без огласовок и с одинаковыми алифами/та-марбута; длинные названия первыми.
     */
    fun surahFor(query: String?): Int? {
        fun norm(x: String) = x.replace(Regex("[\u064B-\u0652\u0670\u0640]"), "")
            .replace('ة', 'ه').replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي')
        val words = norm(query ?: return null).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        fun same(q: String, n: String) = q == n || (n.startsWith("ال") && n.length > 3 && q == n.removePrefix("ال"))
        return Quran.NAMES.withIndex().sortedByDescending { it.value.length }.firstOrNull { (_, name) ->
            val nw = norm(name).split(' ')
            (0..words.size - nw.size).any { s -> nw.indices.all { k -> same(words[s + k], nw[k]) } }
        }?.index?.plus(1)
    }

    fun playing(ctx: Context, title: String, text: String) {
        val s = get(ctx)
        quranMetaKey = ""
        s.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, text.take(120))
            .build())
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
            .setState(PlaybackState.STATE_PLAYING, 0, 1f)
            .build())
        s.isActive = true
    }

    const val CA_SPEED = "hog.quran.speed"
    private var quranMetaKey = ""

    /**
     * Сура: длительность и точная позиция со скоростью - Android Auto рисует полосу прокрутки и сам ведёт её между
     * обновлениями; перемотка, пауза, следующая/предыдущая сура и кнопка скорости (×1 -> ×1.5 -> ×2).
     */
    fun quran(ctx: Context, title: String, sub: String, state: Int, posMs: Long, durMs: Long, speed: Float) {
        val s = get(ctx)
        val key = "$title|$sub|$durMs"
        if (key != quranMetaKey) {
            quranMetaKey = key
            s.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, sub)
                .apply { if (durMs > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, durMs) }
                .build())
        }
        val label = ctx.getString(R.string.qr_speed_btn, Quran.speedLabel(speed))
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH)
            .addCustomAction(PlaybackState.CustomAction.Builder(CA_SPEED, label, R.drawable.ic_speed).build())
            .setState(state, posMs, if (state == PlaybackState.STATE_PLAYING) speed else 0f)
            .build())
        s.isActive = true
    }

    /** Азкары записью: полоса прокрутки текущего зикра, пауза, следующий/предыдущий зикр (без кнопки скорости). */
    fun adhkar(ctx: Context, title: String, text: String, state: Int, posMs: Long, durMs: Long) {
        val s = get(ctx)
        val key = "adhkar|$title|$text|$durMs"
        if (key != quranMetaKey) {
            quranMetaKey = key
            s.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, text.take(120))
                .apply { if (durMs > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, durMs) }
                .build())
        }
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH)
            .setState(state, posMs, if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            .build())
        s.isActive = true
    }

    fun stopped(s: MediaSession) {
        quranMetaKey = ""
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH)
            .setState(PlaybackState.STATE_STOPPED, 0, 0f)
            .build())
        // неактивна, пока молчит: кнопка «Играть» на руле достаётся музыкальному приложению
        s.isActive = false
    }

    fun stopped(ctx: Context) = stopped(get(ctx))
}
