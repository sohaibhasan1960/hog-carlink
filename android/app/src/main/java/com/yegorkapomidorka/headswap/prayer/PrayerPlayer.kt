package com.yegorkapomidorka.headswap.prayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.quran.QuranPages
import java.util.Locale

/**
 * HOG CarLink: звук азана, икамы и азкаров. Foreground-сервис mediaPlayback: звук идёт как медиа телефона, поэтому во
 * время Android Auto он уходит в машину (канал MEDIA моста); короткие фразы (икама, зикр) - как подсказка навигации,
 * музыка приглушается. Медиа-сессия общая с AdhkarMediaService (PrayerSession): на экране машины видно, что звучит, и работает «Стоп».
 * Азкары читает синтез речи (арабский голос телефона); нет голоса - текст остаётся в уведомлении.
 */
class PrayerPlayer : Service() {
    enum class What { ADHAN, IQAMA, MORNING, EVENING, DHIKR, TEST_ADHAN, QURAN, BOOK, HIFZ }

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    /** Аудиотека играет через ExoPlayer: точная перемотка в Ogg Opus (у MediaPlayer - до границы страницы, секунды). */
    private var exo: androidx.media3.exoplayer.ExoPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: List<Pair<String, String>>? = null   // (текст для экрана, текст для речи)
    private var focus: AudioFocusRequest? = null
    private var current: What? = null
    private var title = ""
    private var spoken = 0
    private var total = 0
    private var shortSpeech = false
    /** Играющая сура (QURAN); позиция сохраняется каждые 10 с и при остановке - «Продолжить». */
    private var quranSurah = 0
    private var quranPrepared = false
    private var quranPaused = false
        set(v) {
            field = v
            quranPausedNow = v
        }
    /** Пауза из-за временной потери фокуса (звонок): по возврату фокуса чтение продолжается само. */
    private var pausedByFocus = false
    /** Аудиокнига (BOOK): файл с главами; глава и позиция - по положению в файле. */
    private var book: AudioBook.Book? = null
    private var bookChapter = -1
    private var bookTicks = 0
    private val savePos = object : Runnable {
        override fun run() {
            if (current == What.BOOK) {
                // раз в секунду: смена главы сразу видна в машине; позиция сохраняется раз в 10 с
                if (++bookTicks % 10 == 0) saveQuranPos()
                if (book?.chapterAt(quranPos()) != bookChapter) quranState()
                main.postDelayed(this, 1_000)
                return
            }
            saveQuranPos()
            quranState()
            main.postDelayed(this, 10_000)
        }
    }

    /** Коран или аудиокнига: пауза, перемотка, скорость и «вперёд/назад» вместо стопа. */
    private val longForm get() = current == What.QURAN || current == What.BOOK || current == What.HIFZ

    // G10 (08 R15): на Android 10-12 выбранный язык приложения (по умолчанию арабский) знает только обёрнутый контекст
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.yegorkapomidorka.headswap.AppLocale.wrap(base))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("кнопка Стоп", resume = false)
            return START_NOT_STICKY
        }
        if (intent?.action in QURAN_ACTIONS) {
            // азкары записью: те же кнопки машины (пауза, полоса прокрутки, следующий/предыдущий зикр)
            if (adhkarActive && !longForm) {
                adhkarControl(intent!!)
                return START_NOT_STICKY
            }
            if (!longForm || (player == null && exo == null)) {
                // сервис поднят только ради команды, а суры нет - не висеть
                if (current == null) stopSelf()
                return START_NOT_STICKY
            }
            when (intent!!.action) {
                ACTION_Q_PAUSE -> pauseQuran(false)
                ACTION_Q_RESUME -> resumeQuran()
                // у книги полоса прокрутки в машине - внутри главы
                ACTION_Q_SEEK -> seekQuran(intent.getLongExtra(EXTRA_POS, 0L) + bookChapterStart())
                ACTION_Q_SPEED -> setQuranSpeed(com.yegorkapomidorka.headswap.quran.Quran.nextSpeed(QuranPrefs(this).speed))
                ACTION_Q_SPEED_SET -> setQuranSpeed(QuranPrefs(this).speed)
                ACTION_Q_NEXT -> if (current == What.HIFZ) hifzNext()
                    else if (current == What.BOOK) book?.let { b -> AudioBook.nextStart(b.chapters, quranPos())?.let { seekQuran(it) } }
                    else com.yegorkapomidorka.headswap.quran.Quran.next(quranSurah)?.let { switchSurah(it, 0) }
                ACTION_Q_PREV -> if (current == What.HIFZ) hifzBack()
                    else if (current == What.BOOK) book?.let { b -> seekQuran(AudioBook.backTarget(b.chapters, quranPos())) }
                    else com.yegorkapomidorka.headswap.quran.Quran.backTarget(quranSurah, quranPos())?.let { (s, p) ->
                        if (s == quranSurah) seekQuran(p) else switchSurah(s, p)
                    }
            }
            return START_NOT_STICKY
        }
        val what = intent?.getStringExtra(EXTRA_WHAT)?.let { w -> What.values().firstOrNull { it.name == w } }
        if (what == null) {
            startForeground(NOTIF_ID, notification(getString(R.string.pr_title), ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val prayer = intent.getStringExtra(EXTRA_PRAYER)?.let { p -> Prayer.values().firstOrNull { it.name == p } }
        val text = intent.getStringExtra(EXTRA_TEXT)
        val surah = intent.getIntExtra(EXTRA_SURAH, 0)
        // HOG (ADR 0072): азкары приостановлены - кнопка «Слушать» старого уведомления их не включает.
        // Сервис поднят через startForegroundService: подтвердить foreground, иначе Android 14+ уронит процесс
        if (Adhkar.parked(what, prayer)) {
            AppLog.i("намаз: $what - азкары приостановлены (ADR 0072)")
            if (current != null) {
                startForeground(NOTIF_ID, notification(title, ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notification(getString(R.string.pr_title), ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        // азан важнее: короткий зикр во время азана/азкаров не перебивает
        if (current != null && what == What.DHIKR) {
            // вызвали startForegroundService: подтвердить foreground (повтор безвреден), иначе Android 14+ уронит процесс
            startForeground(NOTIF_ID, notification(title, ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            return START_NOT_STICKY
        }
        // HOG: азан, икама, азкары поверх суры/плана/книги - запомнить место и продолжить после них (ревью п.32)
        val captured = if (PrayerResume.interrupts(what, current)) captureResume() else null
        resumeAfter = PrayerResume.remember(what, captured, resumeAfter)
        if (captured != null) AppLog.i("намаз: $what прервал ${captured.kind} - продолжу после", true)
        stopSound()
        current = what
        busy = true
        if (what == What.BOOK) book = AudioBook.Library(this).book(intent.getStringExtra(EXTRA_BOOK) ?: "")
        title = if (what == What.QURAN) quranTitle(surah) else titleFor(what, prayer)
        startForeground(NOTIF_ID, notification(title, text ?: ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        startSession()
        AppLog.i("намаз: звук $what ${prayer ?: ""}")
        when (what) {
            What.ADHAN, What.TEST_ADHAN -> playAdhan()
            What.IQAMA -> iqamaWhenQuiet(++iqamaGen, 0L)
            What.DHIKR -> playShortDhikr(text ?: "")
            What.QURAN -> {
                streamRetries = 0
                playQuran(surah, intent.getLongExtra(EXTRA_POS, 0L), showOnCar = intent.getBooleanExtra(EXTRA_SHOW, true))
            }
            What.BOOK -> playBook(intent.getLongExtra(EXTRA_POS, -1L))
            What.HIFZ -> playHifz(intent.getIntExtra(EXTRA_PAGE, HifzPrefs(this).page), showOnCar = intent.getBooleanExtra(EXTRA_SHOW, true),
                plan = intent.getBooleanExtra(EXTRA_PLAN, true))
            What.MORNING, What.EVENING -> {
                // своя запись азкаров (файл с телефона) вместо синтеза речи
                val file = PrayerPrefs(this).adhkarUri(what == What.MORNING)
                if (file.isNotBlank()) {
                    playFile(file)
                    return START_NOT_STICKY
                }
                // HOG: запись не выбрана, но в аудиокнигах есть «азкары утра и вечера» (живой голос) - играть её
                morningEveningBook()?.let { b ->
                    AppLog.i("намаз: азкары ${what.name} - аудиокнига «${b.name}»")
                    playFile(b.uri)
                    return START_NOT_STICKY
                }
                val all = try {
                    Adhkar.parse(resources.openRawResource(R.raw.adhkar_ar).use { it.readBytes().toString(Charsets.UTF_8) })
                } catch (e: Exception) {
                    AppLog.e("намаз: азкары не прочитаны", e)
                    emptyList()
                }
                val list = if (what == What.MORNING) Adhkar.morning(all) else Adhkar.evening(all)
                val full = PrayerPrefs(this).fullRepeat
                // живой голос (записи «Крепости мусульманина»); синтез речи - по выбору или без интернета
                if (PrayerPrefs(this).adhkarHuman) {
                    playHuman(list, full)
                    return START_NOT_STICKY
                }
                speak(list.flatMap { item -> Adhkar.utterances(item, full).map { item.text to it } }, short = false)
            }
        }
        return START_NOT_STICKY
    }

    /** Поколение ожидания икамы: новое событие или стоп отменяют отложенную икаму. */
    private var iqamaGen = 0

    /**
     * HOG: икама не перебивает чужой звук (азан из другого приложения идёт 3-4 минуты, а икама Магриба бывает через
     * 2 минуты): пока играет другое приложение, ждём, не дольше [IQAMA_WAIT_MS], потом читаем.
     */
    private fun iqamaWhenQuiet(gen: Int, waited: Long) {
        if (gen != iqamaGen || current != What.IQAMA) return
        val busy = try {
            getSystemService(AudioManager::class.java).activePlaybackConfigurations.any { c ->
                c.audioAttributes.usage in setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_UNKNOWN)
            }
        } catch (_: Exception) {
            false
        }
        if (busy && waited < IQAMA_WAIT_MS) {
            if (waited == 0L) AppLog.i("намаз: икама ждёт - играет другой звук (азан?)", true)
            main.postDelayed({ iqamaWhenQuiet(gen, waited + IQAMA_STEP_MS) }, IQAMA_STEP_MS)
            return
        }
        if (waited > 0) AppLog.i("намаз: икама после ожидания ${waited / 1000} с${if (busy) " (звук не закончился)" else ""}", true)
        speak(listOf(title to Adhkar.IQAMA), short = true)
    }

    /** Аудиокнига «азкары утра и вечера» (одна запись на оба), если человек её добавил. */
    private fun morningEveningBook(): AudioBook.Book? = try {
        AudioBook.Library(this).books().firstOrNull { b ->
            val n = b.name.replace(Regex("[\u064B-\u0652\u0670\u0640]"), "")
            "صباح" in n && "مساء" in n
        }
    } catch (_: Exception) {
        null
    }

    private fun titleFor(w: What, p: Prayer?): String = when (w) {
        What.ADHAN, What.TEST_ADHAN -> getString(R.string.pr_adhan_of, prayerName(this, p ?: Prayer.DHUHR))
        What.IQAMA -> getString(R.string.pr_iqama_of, prayerName(this, p ?: Prayer.DHUHR))
        What.MORNING -> getString(R.string.pr_morning)
        What.EVENING -> getString(R.string.pr_evening)
        // HOG (04 R6): напоминание перед азаном идёт путём короткого зикра, но называется своим именем
        What.DHIKR -> if (p != null) getString(R.string.pr_pre_adhan_of, prayerName(this, p)) else getString(R.string.pr_dhikr)
        What.QURAN -> quranTitle(quranSurah)
        What.BOOK -> book?.let { AudioBook.displayName(it.name) } ?: getString(R.string.ab_title)
        What.HIFZ -> getString(R.string.hf_title)
    }

    private fun quranTitle(surah: Int): String =
        getString(R.string.qr_now, com.yegorkapomidorka.headswap.quran.Quran.name(surah.coerceIn(1, 114)), QuranPrefs(this).reciter.let { r ->
            if (resources.configuration.locales[0].language == "ar") r.nameAr else r.nameEn
        })

    // ---------------- Коран (поток) ----------------

    /** [showOnCar] - новый запуск суры (не следующая по порядку): мусхаф сам выходит на экран машины. */
    /** HOG: повторов потока суры подряд (сброс - новая сура по команде или дочитанная). */
    private var streamRetries = 0

    private fun playQuran(surah0: Int, startMs: Long, showOnCar: Boolean = false) {
        val surah = surah0.coerceIn(1, com.yegorkapomidorka.headswap.quran.Quran.SURAHS)
        quranSurah = surah
        surahNow = surah
        hifzNowPage = 0
        startProgress()
        quranPrepared = false
        quranPaused = false
        pausedByFocus = false
        quranActive = true
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        val prefs = QuranPrefs(this)
        prefs.lastSurah = surah
        prefs.lastKind = "QURAN"
        prefs.lastLong = "QURAN"
        val url = prefs.reciter.url(surah)
        val mp = MediaPlayer()
        player = mp
        quranState(startMs)
        try {
            mp.setAudioAttributes(attrs(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH))
            mp.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK)
            // HOG (05 R16): User-Agent - только имя приложения, как у плана заучивания
            mp.setDataSource(this, Uri.parse(url), mapOf("User-Agent" to AyahTimings.USER_AGENT))
            mp.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                quranPrepared = true
                if (startMs > 0) it.seekTo(startMs, MediaPlayer.SEEK_CLOSEST)
                // HOG: пауза (кнопка или звонок) пришла, пока сура загружалась - не начинать поверх (ревью п.40)
                if (!quranPaused) it.start() else AppLog.i("Коран: загружена на паузе", true)
                applySpeed(it)
                main.removeCallbacks(savePos)
                main.postDelayed(savePos, 10_000)
                notify(title, "")
                quranState()
            }
            mp.setOnSeekCompleteListener { if (player === it) quranState() }
            mp.setOnCompletionListener {
                streamRetries = 0
                prefs.lastPosMs = 0
                val next = com.yegorkapomidorka.headswap.quran.Quran.next(surah)
                if (next != null && prefs.continuous) {
                    // следующая сура тем же сервисом: foreground уже есть, фокус запросится заново
                    switchSurah(next, 0)
                } else {
                    finish("сура дочитана")
                }
            }
            mp.setOnErrorListener { failed, w, x ->
                AppLog.i("Коран: ошибка потока $w/$x ($url)")
                // HOG: туннель или слабый сигнал - не конец чтения: до 2 повторов с того же места (ревью 2026-12-03, п.36)
                val retryIn = PrayerResume.streamRetryMs(streamRetries)
                if (retryIn != null && current == What.QURAN) {
                    streamRetries++
                    val pos = if (quranPrepared) quranPos() else startMs
                    AppLog.i("Коран: повтор потока ${streamRetries} через ${retryIn / 1000} с с ${pos / 1000} с", true)
                    notify(title, getString(R.string.qr_loading))
                    main.postDelayed({ if (player === failed && current == What.QURAN) switchSurah(surah, pos) }, retryIn)
                    return@setOnErrorListener true
                }
                finish("ошибка потока")
                notify(title, getString(R.string.qr_net_error), ongoing = false)
                true
            }
            notify(title, getString(R.string.qr_loading))
            mp.prepareAsync()
            // HOG: сура заиграла - её страницы на экране машины, страница за чтецом (по доле прослушанного)
            if (showOnCar) com.yegorkapomidorka.headswap.quran.CarMushaf.showFor(QuranPages.pageOf(surah, 1))
            AppLog.i("Коран: сура $surah, ${prefs.reciter}, с ${startMs / 1000} с", true)
        } catch (e: Exception) {
            AppLog.e("Коран: поток не запустился", e)
            finish("поток не запустился")
        }
    }

    /** Другая сура тем же сервисом (следующая по окончании, «вперёд»/«назад» в машине). */
    private fun switchSurah(surah: Int, posMs: Long) {
        main.removeCallbacks(savePos)
        saveQuranPos()
        player?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            it.release()
        }
        player = null
        title = quranTitle(surah)
        playQuran(surah, posMs)
    }

    private fun quranPos(): Long = try {
        if (!quranPrepared) 0L else exo?.currentPosition ?: player?.currentPosition?.toLong() ?: 0L
    } catch (_: Exception) {
        0L
    }

    /** Состояние суры для машины и шторки: буферизация, игра или пауза, позиция, длительность, скорость. */
    private fun quranState(posOverride: Long? = null) {
        if (current == What.BOOK) return bookState(posOverride)
        if (current == What.HIFZ) return hifzState(posOverride)
        if (current != What.QURAN) return
        val mp = player
        val state = when {
            !quranPrepared -> android.media.session.PlaybackState.STATE_BUFFERING
            quranPaused -> android.media.session.PlaybackState.STATE_PAUSED
            else -> android.media.session.PlaybackState.STATE_PLAYING
        }
        val dur = try {
            if (quranPrepared) mp?.duration?.toLong()?.takeIf { it > 0 } ?: 0L else 0L
        } catch (_: Exception) {
            0L
        }
        val r = QuranPrefs(this).reciter
        val sub = if (resources.configuration.locales[0].language == "ar") r.nameAr else r.nameEn
        PrayerSession.quran(this, com.yegorkapomidorka.headswap.quran.Quran.name(quranSurah), sub, state,
            posOverride ?: quranPos(), dur, QuranPrefs(this).speed)
    }

    private fun applySpeed(mp: MediaPlayer) {
        val sp = QuranPrefs(this).speed
        try {
            // после start(): на паузе смена скорости запустила бы звук
            if (mp.isPlaying) mp.playbackParams = mp.playbackParams.setSpeed(sp)
        } catch (e: Exception) {
            AppLog.i("Коран: скорость $sp не применилась: ${e.message}")
        }
    }

    private fun pauseQuran(byFocus: Boolean) {
        if (player == null && exo == null) return
        if (quranPaused) return
        if (!quranPrepared) {
            // HOG: ещё грузится - запомнить паузу: MediaPlayer не стартует в onPrepared, ExoPlayer - playWhenReady=false.
            // Раньше пауза терялась, и сура начиналась поверх звонка (ревью 2026-12-03, п.40)
            quranPaused = true
            pausedByFocus = byFocus
            exo?.playWhenReady = false
            notify(title, getString(R.string.qr_paused))
            AppLog.i("Коран: пауза во время загрузки", true)
            return
        }
        try {
            exo?.pause() ?: player?.pause()
        } catch (e: Exception) {
            AppLog.i("Коран: пауза не удалась: ${e.javaClass.simpleName} ${e.message}", true)
        }
        quranPaused = true
        pausedByFocus = byFocus
        saveQuranPos(force = true)
        main.removeCallbacks(savePos)
        notify(title, getString(R.string.qr_paused))
        quranState()
    }

    private fun resumeQuran() {
        if (player == null && exo == null) return
        if (!quranPaused) return
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) return
        quranPaused = false
        pausedByFocus = false
        try {
            val e = exo
            // MediaPlayer ещё не готов - стартует сам в onPrepared (quranPaused уже false)
            if (e != null) e.play() else player?.let { if (quranPrepared) { it.start(); applySpeed(it) } }
        } catch (x: Exception) {
            AppLog.i("Коран: продолжение не удалось: ${x.javaClass.simpleName} ${x.message}", true)
        }
        main.removeCallbacks(savePos)
        main.postDelayed(savePos, if (current == What.BOOK) 1_000 else 10_000)
        notify(title, "")
        quranState()
    }

    private fun seekQuran(posMs: Long) {
        if (player == null && exo == null) return
        if (!quranPrepared) return
        try {
            exo?.seekTo(posMs.coerceAtLeast(0)) ?: player?.seekTo(posMs.coerceAtLeast(0), MediaPlayer.SEEK_CLOSEST)
        } catch (e: Exception) {
            AppLog.i("Коран: перемотка не удалась: ${e.javaClass.simpleName} ${e.message}", true)
        }
        quranState(posMs)
    }

    private fun setQuranSpeed(v: Float) {
        QuranPrefs(this).speed = v
        val mp = player
        exo?.setPlaybackSpeed(v)
        // HOG (ADR 0072): тишину записи плана не сокращаем никогда - смена скорости её не включает
        if (current == What.HIFZ) exo?.let { HifzAudio.trim(it, false) }
        if (mp != null && quranPrepared && !quranPaused) applySpeed(mp)
        AppLog.i("Коран: скорость ${com.yegorkapomidorka.headswap.quran.Quran.speedLabel(v)}")
        quranState()
    }

    private fun saveQuranPos(force: Boolean = false) {
        if (current == What.BOOK) {
            val b = book ?: return
            val e = exo ?: return
            try {
                if (quranPrepared && (force || e.isPlaying)) AudioBook.Library(this).setPos(b.id, e.currentPosition)
            } catch (_: Exception) {
            }
            return
        }
        if (force) {
            if (current == What.QURAN && quranPrepared) QuranPrefs(this).lastPosMs = quranPos()
            return
        }
        val mp = player ?: return
        if (current != What.QURAN) return
        try {
            // только пока играет: после конца суры позиция уже сброшена в 0
            if (mp.isPlaying) QuranPrefs(this).lastPosMs = mp.currentPosition.toLong()
        } catch (_: Exception) {
        }
    }

    // ---------------- заучивание по страницам (план حفظ) ----------------

    private var hifzQueue: List<QuranPages.Item> = emptyList()
    /**
     * HOG: элементы плеера плана ([HifzMath.Seg]): отрезок суры mp3quran с временем аятов (05 R9/R10), WAV страницы из
     * старого кэша (уже собранные страницы продолжают играть) или файл аята everyayah. Аят для подсветки и
     * «следующей / предыдущей» - по позиции внутри элемента.
     */
    private var hifzSegs: List<HifzMath.Seg> = emptyList()
    /** Поколение запуска плана: загрузка времени аятов в фоне не запускает звук, если план уже сменился или остановлен. */
    private var hifzGen = 0
    /** HOG (05 R4): повторов потока плана после ошибки сети подряд. */
    private var hifzRetries = 0
    private val hifzTick = object : Runnable {
        override fun run() {
            if (exo == null || current != What.HIFZ || hifzSegs.none { it.offsets.size > 1 }) return
            if (hifzIndex() != hifzShown) hifzState()
            main.postDelayed(this, 250)
        }
    }

    /** Индекс в очереди плана того, что звучит сейчас. */
    private fun hifzIndex(): Int {
        val e = exo ?: return 0
        val q = hifzQueue
        if (q.isEmpty() || hifzSegs.isEmpty()) return 0
        return HifzMath.indexAt(hifzSegs, e.currentMediaItemIndex, e.currentPosition).coerceIn(0, q.size - 1)
    }
    private var hifzPage = 1
    private var hifzShown = -1
    /** HOG: звучит план (страница и прогресс пишутся в [HifzPrefs]) или только прослушивание листнутой страницы. */
    private var hifzPlan = true
    /** HOG: страница, до которой прогресс плана уже записан (сохраняется после каждой дослушанной страницы). */
    private var hifzSavedPage = 0
    /** HOG: что продолжить после азана, икамы или азкаров ([PrayerResume]). */
    private var resumeAfter: PrayerResume.Target? = null

    /**
     * Страница плана, которая звучит сейчас (а не первая страница ворда) - для «следующая/предыдущая» и продолжения.
     * Во время повторения (05 R12) - страница плана, а не повторяемая: листание и азан не сдвигают план назад.
     */
    private fun hifzPageNow(): Int = hifzQueue.getOrNull(hifzIndex())?.takeIf { it.rep > 0 }?.page ?: hifzPage

    /**
     * [showOnCar] - новый запуск плана (не листание): мусхаф сам выходит на экран машины.
     * [manual] - страницу выбрали «следующая/предыдущая»: сохранённое место не применяется (ревью G4 §2.1).
     */
    private fun playHifz(page0: Int, showOnCar: Boolean = false, plan: Boolean = hifzPlan, manual: Boolean = false) {
        val qp = QuranPrefs(this)
        qp.lastKind = "HIFZ"
        qp.lastLong = "HIFZ"
        surahNow = 0
        startProgress()
        val prefs = HifzPrefs(this)
        val page = page0.coerceIn(1, QuranPages.PAGES)
        hifzPage = page
        hifzPlan = plan
        hifzLoop = 1
        hifzSavedPage = page
        hifzRetries = 0
        val gen = ++hifzGen
        // HOG: прослушивание листнутой страницы (мусхаф в машине) план не двигает (ревью 2026-12-03, п.35)
        if (plan) prefs.page = page
        quranPrepared = false
        quranPaused = false
        pausedByFocus = false
        quranActive = true
        hifzShown = -1
        hifzSegs = emptyList()
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        // ADR 0076: любой из 33 чтецов сур; everyayah - только запасной путь
        val voice = prefs.fallbackVoice
        val repeat = prefs.repeat
        // HOG (05 R12): повторение предыдущих страниц по разу перед новой страницей плана (только план)
        val review = if (plan) HifzMath.reviewPages(page, prefs.reviewPages, repeat) else emptyList()
        val queue = QuranPages.reviewQueue(review) + QuranPages.queue(page, prefs.pagesPerSession, repeat, prefs.ayahRepeat)
        hifzQueue = queue
        // HOG (05 R2): продолжить с сохранённого повтора и аята этой страницы, а не с первого повтора
        // явное листание всегда сильнее сохранённого места (иначе «предыдущая» при ворде из 2+ страниц возвращала бы
        // на сохранённую страницу и не доходила до предыдущей)
        if (manual) prefs.clearResume()
        val startIndex = HifzMath.startIndex(queue, plan && !manual, prefs.resumePage, prefs.resumeRep, prefs.resumeAyah)
        notify(title, getString(R.string.qr_loading))
        // HOG (ADR 0072, решение владельца 2026-12-13): страница звучит одной слитной записью - отрезок файла суры
        // mp3quran от первого аята страницы до начала следующей, без пауз между аятами, без сокращения тишины и без
        // склейки. Старые WAV страниц (до hog.57, края аятов обрезаны и склеены) больше не играют; файлы не удаляются.
        // Время аятов качается в фоне (секунды), дальше лежит на телефоне.
        val reciter: com.yegorkapomidorka.headswap.quran.Quran.Reciter? = prefs.reciter
        if (reciter != null) {
            val app = applicationContext
            hifzLoader.execute {
                val t = AyahTimings.loadAll(app, reciter, HifzTimed.surahsFor(queue))
                val edges = HifzEdges.of(app, reciter.name)
                val segs = t?.let { HifzTimed.segments(queue, it, edges::get) { s -> reciter.url(s) } }
                main.post {
                    if (gen != hifzGen || current != What.HIFZ) return@post
                    if (segs != null) startHifz(gen, page, queue, segs, startIndex, "mp3quran ${HifzTimed.code(reciter)}", showOnCar)
                    else startHifz(gen, page, queue, fileSegs(queue, voice), startIndex, "everyayah (нет времени аятов)", showOnCar)
                }
            }
            return
        }
        // запасной путь (не должно случиться: чтец всегда есть): по аятам
        startHifz(gen, page, queue, fileSegs(queue, voice), startIndex, "everyayah (чтец без файла суры)", showOnCar)
    }

    /** Фоновая загрузка времени аятов: по одной, не с главной нити. */
    private val hifzLoader = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "hifz-timings").apply { isDaemon = true } }

    /** Файл аята everyayah на элемент очереди. */
    private fun fileSegs(queue: List<QuranPages.Item>, voice: QuranPages.Voice): List<HifzMath.Seg> =
        queue.mapIndexed { i, it -> HifzMath.Seg(voice.url(it.file), null, null, i, longArrayOf(0L)) }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startHifz(gen: Int, page: Int, queue: List<QuranPages.Item>, segs: List<HifzMath.Seg>, startIndex: Int, source: String, showOnCar: Boolean) {
        if (gen != hifzGen) return
        val prefs = HifzPrefs(this)
        val voice = prefs.fallbackVoice
        val repeat = prefs.repeat
        val timed = source.startsWith("mp3quran")
        try {
            // file:// - старый WAV; http - через кэш: сура mp3quran в filesDir (05 R13), аяты everyayah - в прежнем кэше
            val sources = androidx.media3.datasource.DefaultDataSource.Factory(this, HifzCache.dataSource(this, surah = timed))
            val e = androidx.media3.exoplayer.ExoPlayer.Builder(this, HifzAudio.renderers(this))
                .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(sources))
                .setLoadControl(HifzAudio.loadControl())
                .build()
            exo = e
            hifzSegs = segs
            HifzAudio.trim(e, false)
            e.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
            e.setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
            e.addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (exo !== e) return
                    when (state) {
                        // посреди плана: следующий кусок не скачан - это и есть «пауза без причины»
                        androidx.media3.common.Player.STATE_BUFFERING -> if (quranPrepared) {
                            AppLog.i("حفظ: жду сеть на элементе ${e.currentMediaItemIndex + 1} из ${segs.size}", true)
                        }
                        androidx.media3.common.Player.STATE_READY -> if (!quranPrepared) {
                            quranPrepared = true
                            main.removeCallbacks(savePos)
                            main.postDelayed(savePos, 10_000)
                            hifzState()
                        }
                        androidx.media3.common.Player.STATE_ENDED -> {
                            // ورد дослушан: план идёт дальше со следующей страницы (страницы повторения не считаются)
                            val pages = queue.filter { it.rep > 0 }.map { it.page }.distinct()
                            // ADR 0076: «تكرار الصفحة» - та же страница с начала. Не REPEAT_MODE_ALL: на телефоне 2026-12-14
                            // ExoPlayer с ним вставал в буферизацию в конце отрезка, который кончается концом файла суры
                            if (HifzPrefs(this@PrayerPlayer).repeatPage) {
                                hifzContinue(hifzPage, hifzPlan, hifzLoop + 1)
                                return
                            }
                            if (!hifzPlan) {
                                // ADR 0076: «قراءة مستمرة» идёт дальше сама, со следующей страницы
                                val nextPage = pages.last() + 1
                                if (nextPage <= QuranPages.PAGES) hifzContinue(nextPage, plan = false)
                                else finish("حفظ: страница дослушана (без плана)")
                                return
                            }
                            val p = HifzPrefs(this@PrayerPlayer)
                            // страницы до текущей уже засчитаны по ходу (hifzState): досчитываем только хвост
                            val added = PrayerResume.pagesDone(hifzSavedPage, pages.last() + 1)
                            val donePages = (hifzSavedPage..pages.last()).toList().takeLast(added)
                            p.done = p.done + added
                            // HOG: дослушана последняя страница - хатм: план с первой страницы на повторение, а не
                            // бесконечная 604 с растущим счётчиком (ревью 2026-12-03, п.47)
                            val khatm = PrayerResume.khatm(pages.last())
                            p.page = PrayerResume.nextPlanPage(pages.last())
                            p.clearResume()
                            hifzSavedPage = p.page
                            AppLog.i("حفظ: страницы ${pages.first()}-${pages.last()} дослушаны, дальше ${p.page}${if (khatm) " (хатм)" else ""}", true)
                            // сводка поездки (ADR 0040): по строке на дослушанную страницу плана
                            for (pg in donePages) tripPageDone(pg)
                            // ADR 0076: «قراءة مستمرة» - без остановки дальше, до хатма
                            if (!khatm) {
                                hifzContinue(p.page, plan = true)
                                return
                            }
                            finish("حفظ: ورد дослушан")
                            notify(getString(R.string.hf_title),
                                if (khatm) getString(R.string.hf_khatm)
                                else getString(R.string.hf_done, pages.first(), pages.last(), p.page), ongoing = false)
                        }
                    }
                }

                override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) {
                    if (exo !== e) return
                    // HOG (05 R4): звук пошёл дальше - повторы после ошибки снова доступны
                    hifzRetries = 0
                    if (quranPrepared) hifzState()
                }

                override fun onPositionDiscontinuity(old: androidx.media3.common.Player.PositionInfo, new: androidx.media3.common.Player.PositionInfo, reason: Int) {
                    if (exo === e && quranPrepared) hifzState()
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    if (exo !== e) return
                    AppLog.i("حفظ: ошибка ${error.errorCodeName}: ${error.message}", true)
                    // HOG (05 R4): туннель или слабый сигнал - как у суры: до 2 повторов с того же места (prepare()
                    // после ошибки продолжает с позиции, где она случилась)
                    val retryIn = PrayerResume.streamRetryMs(hifzRetries)
                    if (retryIn != null && current == What.HIFZ) {
                        hifzRetries++
                        AppLog.i("حفظ: повтор потока $hifzRetries через ${retryIn / 1000} с", true)
                        notify(title, getString(R.string.qr_loading))
                        main.postDelayed({ if (exo === e && current == What.HIFZ) e.prepare() }, retryIn)
                        return
                    }
                    finish("حفظ: ошибка потока")
                    notify(getString(R.string.hf_title), getString(R.string.qr_net_error), ongoing = false)
                }
            })
            val items = segs.map { sg ->
                androidx.media3.common.MediaItem.Builder().setUri(sg.uri).apply {
                    if (sg.clipStartMs != null || sg.clipEndMs != null) setClippingConfiguration(
                        androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(sg.clipStartMs ?: 0L)
                            .setEndPositionMs(sg.clipEndMs ?: androidx.media3.common.C.TIME_END_OF_SOURCE).build())
                }.build()
            }
            val (m, pos) = HifzMath.locate(segs, startIndex)
            e.setMediaItems(items, m, pos)
            main.removeCallbacks(hifzTick)
            if (segs.any { it.offsets.size > 1 }) main.postDelayed(hifzTick, 250)
            // ADR 0076: круг страницы делает hifzContinue по STATE_ENDED, не плеер
            e.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
            e.setPlaybackSpeed(QuranPrefs(this).speed)
            e.playWhenReady = !quranPaused
            e.prepare()
            hifzState(pos)
            // HOG: следующие страницы плана - заранее в кэш (файлы аятов или небольшой файл следующей суры)
            val last = queue.last().page
            val next = ((last + 1)..(last + PREFETCH_PAGES)).filter { it <= QuranPages.PAGES }
            val reciter = if (timed) prefs.reciter else null
            val urls = if (reciter != null) next.flatMap { QuranPages.surahs(it) }.distinct()
                .filter { s -> queue.none { it.ayah / 1000 == s } }.map { reciter.url(it) }
            else next.flatMap { QuranPages.files(it) }.distinct().map { voice.url(it) }
            HifzCache.prefetch(this, urls, surah = timed)
            // HOG: план заиграл - мусхаф сам на экран машины (мост жив, стоянка или режим пассажира); «خروج» его убирает
            if (showOnCar) com.yegorkapomidorka.headswap.quran.CarMushaf.showFor(page)
            AppLog.i("حفظ: страница $page, страниц ${prefs.pagesPerSession}, повторов $repeat, ${if (timed) prefs.reciter.name else voice.folder}, $source, " +
                "элементов ${segs.size} на ${queue.size} аятов, с ${startIndex + 1}${if (queue.any { it.rep == 0 }) ", повторение ${queue.count { it.rep == 0 }}" else ""}, " +
                "тишина как в записи", true)
        } catch (e: Exception) {
            AppLog.e("حفظ: поток не запустился", e)
            finish("حفظ: поток не запустился")
        }
    }

    /** Сводка поездки (ADR 0040, строка G4): страница плана дослушана. */
    private fun tripPageDone(page: Int) =
        com.yegorkapomidorka.headswap.link.diag.WLog.ev("trip", "hifz", "ev" to "page-done", "page" to page)

    /** ADR 0076: «قراءة مستمرة» - очередь дослушана, следующая очередь с [page] тем же сервисом (после колбэка плеера). */
    private fun hifzContinue(page: Int, plan: Boolean, loop: Int = 1) = main.post {
        if (current != What.HIFZ) return@post
        main.removeCallbacks(savePos)
        exo?.release()
        exo = null
        // manual: с начала страницы, а не с сохранённого места (оно - конец только что дослушанной)
        playHifz(page, plan = plan, manual = true)
        hifzLoop = loop
    }

    /** Какой раз звучит страница в «تكرار الصفحة» (для уведомления). */
    private var hifzLoop = 1

    /** Другая страница тем же сервисом («следующая/предыдущая» в машине); план запоминает её. */
    private fun hifzSwitch(page: Int) {
        if (page !in 1..QuranPages.PAGES) return
        main.removeCallbacks(savePos)
        exo?.release()
        exo = null
        playHifz(page, manual = true)
    }

    /** «Вперёд»: во время повторения - сразу к новой странице плана, иначе следующая страница. */
    private fun hifzNext() {
        val e = exo
        val i = hifzIndex()
        if (e != null && hifzQueue.getOrNull(i)?.rep == 0) {
            val first = hifzQueue.indexOfFirst { it.rep > 0 }
            if (first >= 0) {
                val (m, pos) = HifzMath.locate(hifzSegs, first)
                e.seekTo(m, pos)
                hifzState(pos)
                return
            }
        }
        hifzSwitch(hifzPageNow() + 1)
    }

    /** «Назад»: дальше 3 с от начала текущего повтора страницы - в его начало, иначе предыдущая страница. */
    private fun hifzBack() {
        val e = exo ?: return
        val i = hifzIndex()
        val first = QuranPages.blockStart(hifzQueue, i)
        val (m0, p0) = HifzMath.locate(hifzSegs, first)
        val farIn = e.currentMediaItemIndex != m0 || e.currentPosition - p0 > 3_000
        if (i > first || farIn) {
            e.seekTo(m0, p0)
            hifzState(p0)
        } else {
            hifzSwitch(hifzPageNow() - 1)
        }
    }

    /** Машина и шторка: «صفحة N · السورة», ниже повтор и аят; полоса прокрутки - текущий аят. */
    private fun hifzState(posOverride: Long? = null) {
        val e = exo ?: return
        val q = hifzQueue
        if (q.isEmpty()) return
        val i = hifzIndex()
        val item = q[i]
        // HOG: страница дослушана (очередь перешла к следующей) - записать прогресс сразу, а не только в конце ворда:
        // поездка короче ворда больше не откатывает план к первой странице (ревью 2026-12-03, п.33)
        if (hifzPlan && item.rep > 0 && item.page > hifzSavedPage) {
            val p = HifzPrefs(this)
            val added = PrayerResume.pagesDone(hifzSavedPage, item.page)
            p.done = p.done + added
            p.page = item.page
            AppLog.i("حفظ: страница $hifzSavedPage дослушана, план на ${item.page}", true)
            for (pg in hifzSavedPage until item.page) tripPageDone(pg)
            hifzSavedPage = item.page
        }
        // страница, аят и следующий - одной публикацией: кадр машины не увидит их вперемешку
        now = now.copy(page = item.page, ayah = item.ayah, next = q.getOrNull(i + 1)?.ayah ?: -1)
        val state = when {
            !quranPrepared -> android.media.session.PlaybackState.STATE_BUFFERING
            quranPaused -> android.media.session.PlaybackState.STATE_PAUSED
            else -> android.media.session.PlaybackState.STATE_PLAYING
        }
        val repeat = HifzPrefs(this).repeat
        val names = QuranPages.surahs(item.page).joinToString("، ") { com.yegorkapomidorka.headswap.quran.Quran.name(it) }
        val head = getString(R.string.hf_page_title, item.page, names)
        val rep = when {
            item.rep == 0 -> getString(R.string.hf_review_now)
            repeat == 0 -> getString(R.string.hf_rep_inf, hifzLoop)
            else -> getString(R.string.hf_rep, item.rep, repeat)
        }
        val ayah0 = if (item.ayah == 0) getString(R.string.hf_basmala) else getString(R.string.hf_ayah, item.ayah % 1000)
        // ADR 0076: при «قراءة مستمرة» повтор один - строка «1 из 1» лишняя, только аят
        val line = if (repeat == 1 && item.rep > 0) ayah0 else "$rep · $ayah0"
        if (i != hifzShown) {
            hifzShown = i
            notify(head, line)
            // HOG (05 R2): место плана - страница, повтор и аят; следующий запуск этой страницы продолжит отсюда
            if (hifzPlan && item.rep > 0) HifzPrefs(this).saveResume(item.page, item.rep, item.ayah)
        }
        val dur = if (quranPrepared) e.duration.takeIf { it > 0 } ?: 0L else 0L
        PrayerSession.quran(this, head, line, state, posOverride ?: quranPos(), dur, QuranPrefs(this).speed)
    }

    // ---------------- аудиокнига (файл с главами) ----------------

    private fun bookChapterStart(): Long {
        val b = book ?: return 0L
        return if (current == What.BOOK && bookChapter >= 0) b.start(bookChapter) else 0L
    }

    private fun playBook(pos0: Long) {
        val b = book
        if (b == null) {
            finish("книги нет")
            return
        }
        quranPrepared = false
        quranPaused = false
        pausedByFocus = false
        quranActive = true
        bookChapter = -1
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        // HOG (05 R1): кнопка «Играть» после остановки продолжит эту книгу
        QuranPrefs(this).let { it.lastLong = "BOOK"; it.lastBook = b.id }
        // дослушанная до конца - сначала
        val startMs = (if (pos0 >= 0) pos0 else b.lastPosMs).let { if (b.durationMs > 0 && it >= b.durationMs - 1_000) 0L else it }
        bookState(startMs)
        try {
            val e = androidx.media3.exoplayer.ExoPlayer.Builder(this).build()
            exo = e
            // фокус звука ведём сами (как у Корана): пауза при звонке и продолжение после
            e.setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
            e.setWakeMode(androidx.media3.common.C.WAKE_MODE_LOCAL)
            e.addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (exo !== e) return
                    when (state) {
                        androidx.media3.common.Player.STATE_READY -> if (!quranPrepared) {
                            quranPrepared = true
                            // длительность при добавлении не узнали - взять у плеера (иначе у последней главы 0:00)
                            if (b.durationMs <= 0 && e.duration > 0) {
                                AudioBook.Library(this@PrayerPlayer).setDuration(b.id, e.duration)
                                book = AudioBook.Library(this@PrayerPlayer).book(b.id) ?: book
                            }
                            main.removeCallbacks(savePos)
                            main.postDelayed(savePos, 1_000)
                            bookState()
                        }
                        androidx.media3.common.Player.STATE_ENDED -> {
                            AudioBook.Library(this@PrayerPlayer).setPos(b.id, 0)
                            finish("книга дослушана")
                        }
                    }
                }

                override fun onPositionDiscontinuity(old: androidx.media3.common.Player.PositionInfo, new: androidx.media3.common.Player.PositionInfo, reason: Int) {
                    if (exo === e && quranPrepared) bookState()
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    if (exo !== e) return
                    // файл удалён или разрешение отозвано
                    AppLog.i("книга: ошибка файла ${error.errorCodeName}: ${error.message}")
                    finish("ошибка файла книги")
                    notify(title, getString(R.string.pr_file_failed), ongoing = false)
                }
            })
            e.setMediaItem(androidx.media3.common.MediaItem.fromUri(b.uri), startMs)
            e.setPlaybackSpeed(QuranPrefs(this).speed)
            e.playWhenReady = true
            e.prepare()
            AppLog.i("книга: глав ${b.chapters.size}, с ${startMs / 1000} с")
        } catch (e: Exception) {
            AppLog.e("книга: файл не открылся", e)
            finish("файл книги не открылся")
            notify(title, getString(R.string.pr_file_failed), ongoing = false)
        }
    }

    /** Глава для машины: имя главы, полоса прокрутки и длительность - внутри главы, а не всего файла. */
    private fun bookState(posOverride: Long? = null) {
        val b = book ?: return
        val abs = posOverride ?: quranPos()
        val i = b.chapterAt(abs)
        val state = when {
            !quranPrepared -> android.media.session.PlaybackState.STATE_BUFFERING
            quranPaused -> android.media.session.PlaybackState.STATE_PAUSED
            else -> android.media.session.PlaybackState.STATE_PLAYING
        }
        val dur = b.length(i)
        val chTitle = b.title(i, getString(R.string.ab_chapter))
        if (i != bookChapter) {
            bookChapter = i
            notify(title, chTitle)
        }
        PrayerSession.quran(this, chTitle, "$title · ${i + 1}/${b.chapters.size}", state, (abs - b.start(i)).coerceAtLeast(0), dur, QuranPrefs(this).speed)
    }

    /** Своя запись (азкары утра/вечера) с телефона. */
    private fun playFile(uri: String) {
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attrs(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH))
            mp.setDataSource(this, Uri.parse(uri))
            mp.setOnCompletionListener { finish("запись доиграла") }
            mp.setOnErrorListener { _, w, x -> AppLog.i("намаз: ошибка записи $w/$x"); finish("ошибка записи"); true }
            // HOG: асинхронно, как азан (п.91 ревью): запись азкаров может лежать у другого приложения
            mp.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                it.start()
                adhkarStarted(title, "")
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AppLog.e("намаз: своя запись не открылась", e)
            finish("своя запись не открылась")
            notify(title, getString(R.string.pr_file_failed), ongoing = false)
        }
    }

    // ---------------- азан ----------------

    private fun playAdhan() {
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC)) {
            // идёт звонок: азан не играем поверх разговора, остаётся уведомление
            finish("фокус звука не дан (звонок?)")
            notify(title, getString(R.string.pr_adhan_now), ongoing = false)
            return
        }
        val prefs = PrayerPrefs(this)
        // HOG (04 R11): вне машины азан идёт каналом медиа; громкость медиа на нуле - азана не услышат. Предупредить
        val am = getSystemService(AudioManager::class.java)
        val inCar = PrayerAlarms.inCar(this)
        if (PrayerAlarmHealth.mutedOutside(inCar, prefs.soundAlways, am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1)) {
            AppLog.i("намаз: вне машины громкость медиа 0 - азан не будет слышен")
            notify(title, getString(R.string.pr_adhan_muted), ongoing = false)
        }
        val what = current
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attrs(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC))
            val custom = prefs.adhanUri
            if (custom.isNotBlank()) {
                try {
                    mp.setDataSource(this, Uri.parse(custom))
                } catch (e: Exception) {
                    AppLog.i("намаз: свой файл азана не открылся (${e.message}), встроенная запись")
                    mp.reset()
                    mp.setAudioAttributes(attrs(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC))
                    rawSource(mp)
                }
            } else {
                rawSource(mp)
            }
            mp.setOnCompletionListener {
                PrayerAudioProbe.end(what, "done", System.currentTimeMillis() - focusAt)
                PrayerAudioProbe.trip("done", what)
                finish("азан доиграл")
            }
            mp.setOnErrorListener { _, w, x ->
                AppLog.i("намаз: ошибка плеера $w/$x")
                PrayerAudioProbe.end(what, "error", System.currentTimeMillis() - focusAt)
                PrayerAudioProbe.trip("cut", what)
                finish("ошибка плеера")
                true
            }
            // HOG: асинхронно - свой файл азана может быть content:// другого приложения (облако), синхронный prepare()
            // держал главную нить в момент намаза, риск ANR (ревью 2026-12-03, п.91)
            mp.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                // быстрее без смены тона (растяжение времени)
                val speed = prefs.adhanSpeed
                if (speed != 1f) {
                    try {
                        it.playbackParams = it.playbackParams.setSpeed(speed)
                    } catch (e: Exception) {
                        AppLog.i("намаз: скорость азана не задана: ${e.message}")
                    }
                }
                it.start()
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AppLog.e("намаз: азан не запустился", e)
            finish("азан не запустился")
        }
    }

    private fun rawSource(mp: MediaPlayer) {
        val res = if (PrayerPrefs(this).adhanBuiltin == PrayerPrefs.ADHAN_FAST) R.raw.adhan_fast else R.raw.adhan_default
        resources.openRawResourceFd(res).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
    }

    // ---------------- азкары живым голосом ----------------

    private var humanQueue: List<Pair<Adhkar.Item, Int>> = emptyList()
    private var humanIndex = 0
    private var humanRep = 0
    /** Поколение очереди: после остановки запоздалые колбэки скачивания не играют. */
    private var humanGen = 0

    /**
     * Короткий зикр-напоминание: запись живым голосом (Adhkar.SHORT_AUDIO), если включён «живой голос»;
     * поверх музыки с приглушением, как синтез. Нет записи и сети - синтез речи.
     */
    private fun playShortDhikr(text: String) {
        val url = Adhkar.SHORT_AUDIO[text]
        if (!PrayerPrefs(this).adhkarHuman || url == null) {
            speak(listOf(text to text), short = true)
            return
        }
        val gen = ++humanGen
        val app = applicationContext
        Thread({
            val f = AdhkarAudio.fetch(app, url)
            main.post {
                if (gen != humanGen) return@post
                if (f == null) {
                    AppLog.i("зикр: нет записи, синтез речи")
                    speak(listOf(text to text), short = true)
                } else {
                    playShortFile(gen, f, text)
                }
            }
        }, "dhikr-audio").start()
    }

    private fun playShortFile(gen: Int, file: java.io.File, text: String) {
        val usage = AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, usage, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        notify(title, text)
        PrayerSession.playing(this, title, text)
        player?.release()
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attrs(usage, AudioAttributes.CONTENT_TYPE_SPEECH))
            mp.setDataSource(file.path)
            mp.setOnCompletionListener { if (gen == humanGen) finish("зикр прочитан") }
            mp.setOnErrorListener { _, w, x ->
                AppLog.i("зикр: ошибка записи $w/$x")
                file.delete()
                if (gen == humanGen) finish("ошибка записи зикра")
                true
            }
            // HOG (04 §7.1): асинхронно, как азан - главная нить не ждёт разбора файла
            mp.setOnPreparedListener {
                if (player !== it || gen != humanGen) return@setOnPreparedListener
                it.start()
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AppLog.e("зикр: запись не открылась", e)
            file.delete()
            finish("запись зикра не открылась")
        }
    }

    private fun playHuman(list: List<Adhkar.Item>, full: Boolean) {
        if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        humanQueue = list.filter { it.audio.isNotBlank() }.map { it to Adhkar.plays(it, full) }
        humanIndex = 0
        humanRep = 0
        total = humanQueue.size
        humanNext(++humanGen)
    }

    private fun humanNext(gen: Int) {
        if (gen != humanGen) return
        if (humanIndex >= humanQueue.size) {
            finish("азкары прочитаны")
            return
        }
        val (item, _) = humanQueue[humanIndex]
        val app = applicationContext
        Thread({
            val f = AdhkarAudio.fetch(app, item.audio)
            // следующую запись - заранее, пока играет эта
            humanQueue.getOrNull(humanIndex + 1)?.let { AdhkarAudio.fetch(app, it.first.audio) }
            main.post { if (gen == humanGen) humanPlay(gen, f) }
        }, "adhkar-audio").start()
    }

    private fun humanPlay(gen: Int, file: java.io.File?) {
        val (item, plays) = humanQueue[humanIndex]
        if (file == null) {
            // нет интернета и записи в кэше: остаток - голосом телефона
            AppLog.i("азкары: нет записи, дальше синтез речи с №${humanIndex + 1}")
            notify(title, getString(R.string.pr_human_offline))
            val rest = humanQueue.drop(humanIndex).map { it.first }
            val full = PrayerPrefs(this).fullRepeat
            humanQueue = emptyList()
            // дальше синтез речи: кнопки машины снова «стоп», а не пауза мёртвого плеера
            adhkarActive = false
            adhkarPaused = false
            player?.release()
            player = null
            speak(rest.flatMap { i -> Adhkar.utterances(i, full).map { i.text to it } }, short = false)
            return
        }
        val progress = " (${humanIndex + 1}/${humanQueue.size})"
        notify(title + progress, item.text)
        PrayerSession.playing(this, title + progress, item.text)
        player?.release()
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attrs(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH))
            mp.setDataSource(file.path)
            mp.setOnCompletionListener {
                if (gen != humanGen) return@setOnCompletionListener
                humanRep++
                if (humanRep < plays) {
                    it.seekTo(0)
                    it.start()
                    adhkarState(0)
                } else {
                    humanRep = 0
                    humanIndex++
                    humanNext(gen)
                }
            }
            mp.setOnErrorListener { _, w, x ->
                AppLog.i("азкары: ошибка записи $w/$x, пропускаю")
                file.delete()
                humanRep = 0
                humanIndex++
                humanNext(gen)
                true
            }
            // HOG (04 §7.1): асинхронно - главная нить не ждёт разбора файла; старт и экран машины - по готовности
            mp.setOnPreparedListener {
                if (player !== it || gen != humanGen) return@setOnPreparedListener
                it.start()
                adhkarStarted(title + progress, item.text)
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AppLog.e("азкары: запись не играет", e)
            file.delete()
            humanIndex++
            humanNext(gen)
        }
    }

    // ---------------- азкары записью: управление из машины ----------------

    private var adhkarPaused = false
    private var adhkarTitle = ""
    private var adhkarText = ""

    private fun adhkarStarted(t: String, text: String) {
        adhkarActive = true
        adhkarPaused = false
        adhkarTitle = t
        adhkarText = text
        adhkarState(0)
    }

    /** Полоса прокрутки - внутри текущей записи; Android Auto сам ведёт её между обновлениями. */
    private fun adhkarState(posOverride: Long? = null) {
        val mp = player ?: return
        val pos = posOverride ?: try { mp.currentPosition.toLong() } catch (_: Exception) { 0L }
        val dur = try { mp.duration.toLong().coerceAtLeast(0L) } catch (_: Exception) { 0L }
        val st = if (adhkarPaused) android.media.session.PlaybackState.STATE_PAUSED else android.media.session.PlaybackState.STATE_PLAYING
        PrayerSession.adhkar(this, adhkarTitle, adhkarText, st, pos, dur)
    }

    private fun adhkarControl(i: Intent) {
        val mp = player ?: return
        when (i.action) {
            ACTION_Q_PAUSE -> {
                if (adhkarPaused) return
                try { mp.pause() } catch (e: Exception) { AppLog.i("азкары: пауза не удалась: ${e.message}", true) }
                adhkarPaused = true
                notify(adhkarTitle, getString(R.string.qr_paused))
            }
            ACTION_Q_RESUME -> {
                if (!adhkarPaused) return
                if (!requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) return
                try { mp.start() } catch (e: Exception) { AppLog.i("азкары: продолжение не удалось: ${e.message}", true) }
                adhkarPaused = false
                notify(adhkarTitle, adhkarText)
            }
            ACTION_Q_SEEK -> {
                val p = i.getLongExtra(EXTRA_POS, 0L).coerceAtLeast(0L)
                try { mp.seekTo(p, MediaPlayer.SEEK_CLOSEST) } catch (e: Exception) { AppLog.i("азкары: перемотка не удалась: ${e.message}", true) }
                return adhkarState(p)
            }
            ACTION_Q_NEXT -> {
                if (humanIndex + 1 < humanQueue.size) humanJump(humanIndex + 1)
                return
            }
            ACTION_Q_PREV -> {
                // как у Корана: дальше 3 с от начала - в начало зикра, иначе предыдущий
                val pos = try { mp.currentPosition } catch (_: Exception) { 0 }
                if (humanQueue.isEmpty() || humanIndex == 0 || pos > 3_000) {
                    try { mp.seekTo(0) } catch (_: Exception) { }
                    return adhkarState(0)
                }
                humanJump(humanIndex - 1)
                return
            }
            else -> return
        }
        adhkarState()
    }

    private fun humanJump(index: Int) {
        val gen = ++humanGen      // колбэки прежней записи больше не срабатывают
        player?.let {
            try { it.stop() } catch (_: Exception) { }
            it.release()
        }
        player = null
        if (adhkarPaused && !requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_SPEECH)) return
        adhkarPaused = false
        humanIndex = index
        humanRep = 0
        humanNext(gen)
    }

    // ---------------- речь ----------------

    private fun speak(lines: List<Pair<String, String>>, short: Boolean) {
        shortSpeech = short
        total = lines.size
        spoken = 0
        if (lines.isEmpty()) {
            finish("нечего читать")
            return
        }
        val usage = if (short) AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE else AudioAttributes.USAGE_MEDIA
        if (!requestFocus(if (short) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                usage, AudioAttributes.CONTENT_TYPE_SPEECH)) {
            finish("фокус звука не дан (звонок?)")
            return
        }
        if (ttsReady) say(lines) else {
            pendingSpeech = lines
            if (tts == null) tts = TextToSpeech(applicationContext, { status -> main.post { onTtsInit(status) } }, preferredEngine())
        }
    }

    private fun preferredEngine(): String? = try {
        packageManager.getPackageInfo(GOOGLE_TTS, 0)
        GOOGLE_TTS
    } catch (_: Exception) {
        null
    }

    private fun onTtsInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            AppLog.i("намаз: синтез речи не запустился ($status)")
            missingVoice()
            return
        }
        val r = t.setLanguage(Locale("ar"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            AppLog.i("намаз: нет арабского голоса (движок ${t.defaultEngine}, код $r)")
            missingVoice()
            return
        }
        // голос из настроек; не выбран - мужской (голос телефона по умолчанию у Google - женский)
        try {
            val want = PrayerPrefs(this).ttsVoice
            val voices = t.voices.orEmpty()
            val v = voices.firstOrNull { it.name == want } ?: TtsVoices.preferredMale(voices.map { it.name })?.let { n -> voices.first { it.name == n } }
            if (v != null) t.voice = v
            AppLog.i("намаз: голос ${v?.name ?: "по умолчанию"}")
        } catch (e: Exception) {
            AppLog.i("намаз: голос не выбран: ${e.message}")
        }
        ttsReady = true
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                main.post { onUtterance(id) }
            }

            override fun onDone(id: String) {
                // HOG (ADR 0040): икама дочитана - в сводку поездки
                if (id == LAST) main.post { PrayerAudioProbe.trip("done", current); finish("чтение закончено") }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String) {
                main.post { finish("ошибка синтеза речи") }
            }
        })
        pendingSpeech?.let { say(it) }
        pendingSpeech = null
    }

    private val shown = HashMap<String, String>()

    private fun say(lines: List<Pair<String, String>>) {
        val t = tts ?: return
        val usage = if (shortSpeech) AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE else AudioAttributes.USAGE_MEDIA
        t.setAudioAttributes(attrs(usage, AudioAttributes.CONTENT_TYPE_SPEECH))
        t.setSpeechRate(if (shortSpeech) 0.95f else 0.9f)
        shown.clear()
        lines.forEachIndexed { i, (screen, speech) ->
            val id = if (i == lines.lastIndex) LAST else "u$i"
            shown[id] = screen
            t.speak(speech, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), id)
            if (i < lines.lastIndex) t.playSilentUtterance(if (shortSpeech) 200 else 700, TextToSpeech.QUEUE_ADD, "s$i")
        }
    }

    private fun onUtterance(id: String) {
        val text = shown[id] ?: return
        spoken++
        val progress = if (total > 1) " ($spoken/$total)" else ""
        notify(title + progress, text)
        PrayerSession.playing(this, title + progress, text)
    }

    /** Нет арабского голоса: текст в уведомлении, флаг для экрана (кнопка установки голоса). */
    private fun missingVoice() {
        voiceMissing = true
        val text = pendingSpeech?.firstOrNull()?.first ?: ""
        pendingSpeech = null
        stopSound()
        current = null
        // HOG: иначе «занят» оставался до смерти процесса и блокировал автопродолжение Корана (ревью п.37)
        busy = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        notify(title, getString(R.string.pr_no_voice) + "\n\n" + text, ongoing = false)
        stopSelf()
        resumeAfter?.let { r -> resumeAfter = null; resumeTarget(r) }
    }

    // ---------------- общее ----------------

    private fun attrs(usage: Int, content: Int) = AudioAttributes.Builder().setUsage(usage).setContentType(content).build()

    private fun requestFocus(gain: Int, usage: Int, content: Int): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        focus?.let { am.abandonAudioFocusRequest(it) }
        val req = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attrs(usage, content))
            .setOnAudioFocusChangeListener { change ->
                // долгая потеря (звонок, другой плеер по просьбе водителя) - замолкаем
                // потеря (другой плеер по просьбе водителя) или временная (звонок) - замолкаем
                // Коран при звонке - пауза и продолжение после него
                main.post {
                    // HOG (04 R2, измерение): каждая потеря фокуса - строка WL prayer focus-loss; поведение ниже не меняется
                    if (PrayerAudioProbe.isLoss(change)) {
                        PrayerAudioProbe.focusLoss(change, current, System.currentTimeMillis() - focusAt, PrayerAlarms.inCar(this))
                        // сводка поездки (ADR 0040): азан и икама при LOSS/LOSS_TRANSIENT обрываются (ниже - finish)
                        PrayerAudioProbe.tripLoss(change)?.let { PrayerAudioProbe.trip("cut", current, it) }
                    }
                    // HOG: подсказка навигации (CAN_DUCK). Для речи (CONTENT_TYPE_SPEECH) Android сам не приглушает, а
                    // отдаёт решение приложению - раньше чтение шло на полной громкости поверх «поверните направо»
                    // (ревью 2026-12-03, п.38). Приглушаем и возвращаем громкость на GAIN.
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        duck(true)
                        return@post
                    }
                    if (change == AudioManager.AUDIOFOCUS_GAIN) duck(false)
                    when {
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && longForm -> pauseQuran(true)
                        change == AudioManager.AUDIOFOCUS_GAIN && longForm && pausedByFocus -> resumeQuran()
                        // HOG: азкары записью - как Коран: звонок или голосовое сообщение ставят на паузу, а не обрывают
                        // (ревью 2026-12-03, п.39: 20 с голосового сообщения отменяли утренние азкары)
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && adhkarActive && player != null -> pauseAdhkarByFocus()
                        change == AudioManager.AUDIOFOCUS_GAIN && adhkarActive && adhkarPaused && pausedByFocus -> resumeAdhkarByFocus()
                        change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ->
                            finish("фокус звука потерян ($change)", resume = false)
                    }
                }
            }
            .build()
        focus = req
        val granted = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        focusAt = System.currentTimeMillis()
        // HOG (04 R2/R5, измерение): канал и фокус каждого звука - сверка с «AA audio START ch…» в том же логе
        PrayerAudioProbe.start(current, usage, gain, granted, PrayerAlarms.inCar(this))
        PrayerAudioProbe.trip(if (granted) "start" else "blocked", current)
        return granted
    }

    /** Когда получен фокус текущего звука: сколько он звучал к потере фокуса (04 R2). */
    private var focusAt = 0L

    /** HOG: временная потеря фокуса во время азкаров записью - пауза с возвратом на GAIN (фокус остаётся за нами). */
    private fun pauseAdhkarByFocus() {
        if (adhkarPaused) return
        try { player?.pause() } catch (e: Exception) { AppLog.i("азкары: пауза не удалась: ${e.message}", true) }
        adhkarPaused = true
        pausedByFocus = true
        notify(adhkarTitle, getString(R.string.qr_paused))
        adhkarState()
        AppLog.i("азкары: пауза на время звонка/сообщения", true)
    }

    private fun resumeAdhkarByFocus() {
        try { player?.start() } catch (e: Exception) { AppLog.i("азкары: продолжение не удалось: ${e.message}", true) }
        adhkarPaused = false
        pausedByFocus = false
        notify(adhkarTitle, adhkarText)
        adhkarState()
        AppLog.i("азкары: продолжаю после звонка/сообщения", true)
    }

    /** HOG: приглушить звучащее на время подсказки навигации ([DUCK_VOLUME]) или вернуть полную громкость. */
    private var ducked = false
    private fun duck(on: Boolean) {
        if (on == ducked) return
        ducked = on
        val v = if (on) DUCK_VOLUME else 1f
        try {
            player?.setVolume(v, v)
            exo?.volume = v
        } catch (_: Exception) {
        }
        AppLog.i("намаз: ${if (on) "приглушил под подсказку навигации" else "громкость обратно"}", false)
    }

    private fun startSession() = PrayerSession.playing(this, title, "")

    private fun stopSound() {
        saveQuranPos()
        main.removeCallbacks(savePos)
        ducked = false      // новый звук начинается на полной громкости
        player?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            it.release()
        }
        player = null
        exo?.release()
        exo = null
        // план: загрузка времени аятов в фоне больше не запустит звук; отрезки прежнего плана не читать
        hifzGen++
        hifzSegs = emptyList()
        main.removeCallbacks(hifzTick)
        // HOG: всё, что читают мусхаф в машине и страница Tesla, - сбросить целиком, иначе книга после суры
        // показывала бы прежнюю суру и застывший прогресс
        main.removeCallbacks(progressTick)
        publishStopped()
        adhkarActive = false
        adhkarPaused = false
        quranPrepared = false
        quranPaused = false
        pausedByFocus = false
        bookChapter = -1
        humanGen++
        humanQueue = emptyList()
        pendingSpeech = null
        tts?.stop()
        getSystemService(AudioManager::class.java)?.let { am -> focus?.let { am.abandonAudioFocusRequest(it) } }
        focus = null
    }

    /** Позиция и длительность для экрана машины: плеер читается только с главной нити, кадр рисуется с другой. */
    private val progressTick = object : Runnable {
        override fun run() {
            if (!quranActive) return
            if (quranPrepared) {
                posNowMs = quranPos()
                durNowMs = try {
                    exo?.duration?.takeIf { it > 0 } ?: player?.duration?.toLong()?.takeIf { it > 0 } ?: 0L
                } catch (_: Exception) {
                    0L
                }
            }
            main.postDelayed(this, 250)
        }
    }

    private fun startProgress() {
        posNowMs = 0L
        durNowMs = 0L
        main.removeCallbacks(progressTick)
        main.postDelayed(progressTick, 250)
    }

    /** [resume] = false: стоп водителя или потеря фокуса - прерванную суру/план не продолжать. */
    private fun finish(why: String, resume: Boolean = true) {
        main.removeCallbacks(progressTick)
        surahNow = 0
        posNowMs = 0L
        durNowMs = 0L
        AppLog.i("намаз: звук остановлен: $why")
        stopSound()
        current = null
        busy = false
        PrayerSession.stopped(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        val r = resumeAfter
        resumeAfter = null
        // прямой вызов, не main.post: onDestroy снимает все отложенные задачи главной нити, продолжение потерялось бы.
        // startForegroundService после stopSelf упорядочен в системе: сервис поднимется заново с новой командой
        if (r != null && resume) resumeTarget(r)
    }

    /** Снимок прерываемого долгого звука: сура и позиция, звучащая страница плана, книга и позиция. */
    private fun captureResume(): PrayerResume.Target? = when (current) {
        What.QURAN -> quranSurah.takeIf { it > 0 }?.let { PrayerResume.Target(What.QURAN, surah = it, posMs = quranPos()) }
        What.HIFZ -> PrayerResume.Target(What.HIFZ, page = hifzPageNow(), plan = hifzPlan)
        What.BOOK -> book?.let { PrayerResume.Target(What.BOOK, bookId = it.id, posMs = quranPos()) }
        else -> null
    }

    /** Продолжить прерванное: только звук, мусхаф на экран машины сам не выходит. */
    private fun resumeTarget(r: PrayerResume.Target) {
        AppLog.i("намаз: продолжаю ${r.kind} после азана/азкаров", true)
        when (r.kind) {
            What.QURAN -> quran(this, r.surah, r.posMs, showOnCar = false)
            What.HIFZ -> hifz(this, r.page, showOnCar = false, plan = r.plan)
            What.BOOK -> book(this, r.bookId, r.posMs)
            else -> {}
        }
    }

    override fun onDestroy() {
        current = null
        main.removeCallbacksAndMessages(null)
        stopSound()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    private fun notification(title: String, text: String, ongoing: Boolean = true): Notification {
        channels(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PRAYER, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, CH_PLAY)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
        if (ongoing) {
            val stop = PendingIntent.getService(this, 1, Intent(this, PrayerPlayer::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, getString(R.string.pr_stop), stop).build())
        }
        return b.build()
    }

    private fun notify(title: String, text: String, ongoing: Boolean = true) {
        try {
            getSystemService(NotificationManager::class.java)?.notify(if (ongoing) NOTIF_ID else NOTIF_INFO, notification(title, text, ongoing))
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val ACTION_STOP = "com.hog.carlink.PRAYER_STOP"
        // HOG: не дольше 2 минут: музыка или подкаст тоже «чужой звук», и 4 минуты ожидания уводили икаму Магриба за начало намаза (ревью п.44)
        private const val IQAMA_WAIT_MS = 2 * 60_000L
        private const val IQAMA_STEP_MS = 5_000L
        const val ACTION_Q_PAUSE = "com.hog.carlink.QURAN_PAUSE"
        const val ACTION_Q_RESUME = "com.hog.carlink.QURAN_RESUME"
        const val ACTION_Q_SEEK = "com.hog.carlink.QURAN_SEEK"
        const val ACTION_Q_SPEED = "com.hog.carlink.QURAN_SPEED"
        const val ACTION_Q_NEXT = "com.hog.carlink.QURAN_NEXT"
        const val ACTION_Q_PREV = "com.hog.carlink.QURAN_PREV"
        /** Скорость уже выбрана на телефоне (QuranPrefs.speed) - применить к играющей суре. */
        const val ACTION_Q_SPEED_SET = "com.hog.carlink.QURAN_SPEED_SET"
        private val QURAN_ACTIONS = setOf(ACTION_Q_PAUSE, ACTION_Q_RESUME, ACTION_Q_SEEK, ACTION_Q_SPEED, ACTION_Q_NEXT, ACTION_Q_PREV, ACTION_Q_SPEED_SET)

        /**
         * HOG: всё, что звучит, - один снимок [NowPlaying]. Читатели с других нитей берут `now` один раз;
         * поля ниже - прежние имена поверх снимка (пишет только сервис на главной нити, поэтому copy без гонок).
         */
        @Volatile var now: NowPlaying = NowPlaying.NONE
            private set

        /** Что-то звучит (азан, азкары, Коран...): автопродолжение Корана при подключении его не перебивает. */
        @Volatile var busy = false
            private set

        /** Сура загружена (играет или на паузе): кнопки машины управляют ею, а не азкарами. */
        var quranActive: Boolean
            get() = now.active
            private set(v) { now = now.copy(active = v) }
        /** Звучащая сура целиком (не план заучивания); 0 - нет. Мусхаф в машине листает её страницы. */
        var surahNow: Int
            get() = now.surah
            private set(v) { now = now.copy(surah = v) }
        /** Позиция и длительность текущего звука, мс (обновляет главная нить каждые 250 мс). */
        var posNowMs: Long
            get() = now.posMs
            private set(v) { now = now.copy(posMs = v) }
        var durNowMs: Long
            get() = now.durMs
            private set(v) { now = now.copy(durMs = v) }
        /** Сура / план на паузе (кнопка تشغيل/إيقاف мусхафа в машине). */
        var quranPausedNow: Boolean
            get() = now.paused
            private set(v) { now = now.copy(paused = v) }
        /** Сколько следующих страниц плана собирать заранее одним звуком. */
        const val PREFETCH_PAGES = 2
        /** HOG: громкость на время подсказки навигации (п.38 ревью). */
        const val DUCK_VOLUME = 0.25f
        /** План заучивания: страница и аят (код surah*1000+ayah, 0 - басмала), которые сейчас звучат; 0 / -1 - тишина. Читает MushafActivity. */
        var hifzNowPage: Int
            get() = now.page
            private set(v) { now = now.copy(page = v) }
        val hifzNowAyah: Int get() = now.ayah
        val hifzNowNext: Int get() = now.next

        /** Тишина: снимок целиком в исходное (стоп звука). */
        private fun publishStopped() {
            now = NowPlaying.NONE
        }

        /** Азкары записью (живой голос или своя запись): пауза, перемотка и следующий/предыдущий зикр из машины. */
        @Volatile var adhkarActive = false

        /** Кнопки машины ведут играющую суру, книгу или азкары записью. */
        val controllable get() = quranActive || adhkarActive

        /** Команда играющей суре; сервис уже работает (foreground), поэтому обычный startService. */
        fun control(ctx: Context, action: String, posMs: Long = 0) {
            try {
                ctx.startService(Intent(ctx, PrayerPlayer::class.java).setAction(action).putExtra(EXTRA_POS, posMs))
            } catch (e: Exception) {
                AppLog.i("Коран: команда $action не дошла: ${e.javaClass.simpleName}")
            }
        }
        const val EXTRA_WHAT = "what"
        const val EXTRA_PRAYER = "prayer"
        const val EXTRA_TEXT = "text"
        const val EXTRA_SURAH = "surah"
        const val EXTRA_POS = "pos"
        const val EXTRA_BOOK = "book"
        const val EXTRA_PAGE = "page"
        /** false - только звук, мусхаф на экран машины сам не выходит (автопродолжение при подключении). */
        const val EXTRA_SHOW = "showOnCar"
        /** HOG: false - прослушивание листнутой страницы: план заучивания не сдвигается. */
        const val EXTRA_PLAN = "plan"

        /** План заучивания: страница [page] мусхафа (повторы и число страниц - из [HifzPrefs]). */
        fun hifz(ctx: Context, page: Int, showOnCar: Boolean = true, plan: Boolean = true) {
            val i = Intent(ctx, PrayerPlayer::class.java).putExtra(EXTRA_WHAT, What.HIFZ.name).putExtra(EXTRA_PAGE, page)
                .putExtra(EXTRA_SHOW, showOnCar).putExtra(EXTRA_PLAN, plan)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                AppLog.i("حفظ: не запущен: ${e.javaClass.simpleName}: ${e.message}", true)
            }
        }
        const val CH_PLAY = "prayer_play"
        const val CH_INFO = "prayer_info"
        const val CH_ADHAN = "prayer_adhan"
        const val NOTIF_ID = 7201
        const val NOTIF_INFO = 7202
        private const val LAST = "last"
        private const val GOOGLE_TTS = "com.google.android.tts"

        /** Арабского голоса не оказалось (для подсказки на экране). */
        @Volatile var voiceMissing = false

        fun start(ctx: Context, what: What, prayer: Prayer? = null, text: String? = null) {
            if (Adhkar.parked(what, prayer)) return AppLog.i("намаз: $what - азкары приостановлены (ADR 0072)")
            val i = Intent(ctx, PrayerPlayer::class.java).putExtra(EXTRA_WHAT, what.name).putExtra(EXTRA_PRAYER, prayer?.name).putExtra(EXTRA_TEXT, text)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                AppLog.i("намаз: звук не запущен: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        /** Сура [surah] с позиции [posMs] (0 - с начала). */
        fun quran(ctx: Context, surah: Int, posMs: Long = 0, showOnCar: Boolean = true) {
            val i = Intent(ctx, PrayerPlayer::class.java).putExtra(EXTRA_WHAT, What.QURAN.name).putExtra(EXTRA_SURAH, surah).putExtra(EXTRA_POS, posMs)
                .putExtra(EXTRA_SHOW, showOnCar)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                AppLog.i("Коран: звук не запущен: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        /** Аудиокнига [id] с позиции [posMs] в файле; -1 - с сохранённой. */
        fun book(ctx: Context, id: String, posMs: Long = -1) {
            val i = Intent(ctx, PrayerPlayer::class.java).putExtra(EXTRA_WHAT, What.BOOK.name).putExtra(EXTRA_BOOK, id).putExtra(EXTRA_POS, posMs)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                AppLog.i("книга: звук не запущен: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        fun intent(ctx: Context, what: What): PendingIntent = PendingIntent.getForegroundService(ctx, what.ordinal + 10,
            Intent(ctx, PrayerPlayer::class.java).putExtra(EXTRA_WHAT, what.name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CH_PLAY, ctx.getString(R.string.pr_ch_play), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_INFO, ctx.getString(R.string.pr_ch_info), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_ADHAN, ctx.getString(R.string.pr_ch_adhan), NotificationManager.IMPORTANCE_HIGH))
        }

        fun prayerName(ctx: Context, p: Prayer): String = ctx.getString(when (p) {
            Prayer.FAJR -> R.string.pr_fajr
            Prayer.SUNRISE -> R.string.pr_sunrise
            Prayer.DHUHR -> R.string.pr_dhuhr
            Prayer.ASR -> R.string.pr_asr
            Prayer.MAGHRIB -> R.string.pr_maghrib
            Prayer.ISHA -> R.string.pr_isha
        })
    }
}
