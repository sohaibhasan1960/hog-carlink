package com.yegorkapomidorka.headswap.quran

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.prayer.HifzPrefs
import com.yegorkapomidorka.headswap.prayer.PrayerPlayer
import kotlin.math.abs

/**
 * HOG: страница мусхафа Медины строка в строку (MadaniLayout, шрифт KFGQPC Uthmanic Hafs). Во время плана заучивания
 * следует за чтецом: открывает звучащую страницу и подсвечивает аят (или басмалу). Листание - жест вбок (следующая
 * страница слева, как в бумажном мусхафе) и кнопки; касание аята - слушать с этой страницы.
 * Работает и на телефоне, и на экране машины в режиме рабочего стола (лаунчер показывает «المصحف»).
 */
class MushafActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var head: TextView
    private lateinit var juzHead: TextView
    private lateinit var pageNo: TextView
    /** HOG (ADR 0088): на экране машины вместо шапки и номера - сура и страница мелко вверху столбца кнопок. */
    private lateinit var carHead: TextView
    /** Раскладка экрана машины: без шапки, страница на всю высоту, узкий столбец кнопок-значков. */
    private var compact = false
    private var ctlCol: LinearLayout? = null
    private var playIcon = 0
    /** Поля кнопок до раскладки машины (тема устройства, у чтеца свои): вне машины возвращаем их как были. */
    private val basePad = HashMap<Button, Pair<Int, Int>>()
    private lateinit var play: Button
    private lateinit var modeChip: Button
    private lateinit var view: MushafPageView
    private lateinit var prev: Button
    private lateinit var next: Button
    private lateinit var speed: Button
    private lateinit var besideMap: Button
    private lateinit var reciterBtn: Button
    private lateinit var picker: MushafPickerPanel
    private lateinit var root: LinearLayout
    private lateinit var headRow: LinearLayout
    private var wide: Boolean? = null
    /** HOG (ADR 0084): сура, выбранная в панели, - в шапке, пока она на открытой странице. */
    private var pickedSurah: Int? = null
    private var winW = 0
    private var bar: LinearLayout? = null
    private var data: MadaniData.Data? = null
    private var page = 1
    private var userPage = false            // листал руками во время чтения - не тянуть назад к чтецу до смены аята
    private var seenAyah = -2

    private val follow = object : Runnable {
        override fun run() {
            val p = PrayerPlayer.hifzNowPage
            val a = PrayerPlayer.hifzNowAyah
            if (p > 0) {
                // листнул сам - страница остаётся, пока не нажмёт «استمع» (следующий аят больше не уводит назад)
                if (a != seenAyah) seenAyah = a
                if (!userPage && p != page) show(p)
            }
            view.lit = if (p == page) litCode(a, PrayerPlayer.hifzNowNext) else 0
            updatePlay()
            main.postDelayed(this, 250)
        }
    }

    // G10 (08 R15): на Android 10-12 выбранный язык приложения (по умолчанию арабский) знает только обёрнутый контекст
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.yegorkapomidorka.headswap.AppLocale.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        page = intent.getIntExtra(EXTRA_PAGE, 0).takeIf { it in 1..QuranPages.PAGES }
            ?: PrayerPlayer.hifzNowPage.takeIf { it > 0 } ?: HifzPrefs(this).page
        val font = runCatching { resources.getFont(R.font.uthmanic_hafs) }.getOrNull() ?: Typeface.SERIF
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            fitsSystemWindows = true
        }
        // HOG: ترويسة مصحف المدينة: اسم السورة في جهة البداية (يمين)، والجزء في الجهة الأخرى؛ رقم الصفحة أسفلها
        head = TextView(this).apply {
            setTextColor(GOLD)
            typeface = font
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            pickable { openPicker(MushafPick.Tab.SURAH) }
        }
        // цифры в шрифте мусхафа рисуются знаком конца аята - джуз и номер страницы обычным шрифтом
        juzHead = TextView(this).apply {
            setTextColor(GOLD)
            typeface = Typeface.SERIF
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
            pickable { openPicker(MushafPick.Tab.JUZ) }
        }
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(2))
            addView(head, LinearLayout.LayoutParams(0, -2, 1f))
            addView(juzHead, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        pageNo = TextView(this).apply {
            setTextColor(GOLD)
            typeface = Typeface.SERIF
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(2))
        }
        // шрифт мусхафа рисует цифры знаком конца аята - здесь обычный (как у номера страницы)
        carHead = TextView(this).apply {
            setTextColor(GOLD)
            typeface = Typeface.SERIF
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            maxLines = 3
            pickable { openPicker(MushafPick.Tab.SURAH) }
            setPadding(dp(2), dp(4), dp(2), dp(4))
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
        }
        // HOG (ADR 0076, решение صهيب): один переключатель - «قراءة مستمرة» или «تكرار الصفحة», ничего больше
        modeChip = chip { toggleMode() }
        refreshChips()
        view = MushafPageView(this, font)
        // RTL: первая кнопка справа - «السابقة», последняя слева - «التالية», как страницы мусхафа
        prev = button(getString(R.string.mf_prev)) { turn(-1) }
        play = button(getString(R.string.mf_listen_short)) { onPlay() }
        next = button(getString(R.string.mf_next)) { turn(+1) }
        speed = button(Quran.speedLabel(com.yegorkapomidorka.headswap.prayer.QuranPrefs(this).speed)) {}
        speed.setOnClickListener {
            val q = com.yegorkapomidorka.headswap.prayer.QuranPrefs(this)
            q.speed = Quran.nextSpeed(q.speed)
            if (PrayerPlayer.quranActive) PrayerPlayer.control(this, PrayerPlayer.ACTION_Q_SPEED_SET)
            speed.text = Quran.speedLabel(q.speed)
        }
        // HOG (ADR 0080): на экране машины в режиме рабочего стола - мусхаф в плашку рядом с картой одним касанием
        besideMap = button(getString(R.string.mf_beside_map)) {
            AppLog.i("مصحف: «بجانب الخريطة»", false)
            runCatching { com.yegorkapomidorka.headswap.launcher.LauncherActions.mushafBesideMap() }
                .onFailure { AppLog.e("مصحف: «بجانب الخريطة» не сработала", it) }
        }
        // HOG (ADR 0082, решение صهيب 12-15: и на ходу): чтец для «استمع» - кнопка над столбцом, выбор в панели
        reciterBtn = button("") { openPicker(MushafPick.Tab.RECITER) }.apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(4), 0, dp(4), 0)
            minHeight = 0
            minimumHeight = 0
        }
        refreshReciter()
        picker = MushafPickerPanel(this,
            onPage = { p, s -> closePicker(); AppLog.i("مصحف: выбор -> страница $p", false); pickedSurah = s; if (p == page) show(p) else turnTo(p) },
            onReciter = { r -> chooseReciter(r) },
            onToggleMode = { toggleMode(); picker.setRepeat(HifzPrefs(this).repeatPage) },
            onClose = { closePicker() }).apply {
            visibility = View.GONE
            fitsSystemWindows = true
        }
        this.root = root
        this.headRow = headRow
        arrange(wide = false)
        // HOG (ADR 0080): широкое и низкое окно (экран машины, плашка лаунчера) - кнопки столбцом сбоку, страница на всю
        // высоту. Окно меняет размер без пересоздания (configChanges), поэтому раскладку выбираем по фактическому размеру.
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val wide = MushafShape.wide(r - l, b - t)
            val pw = pickerWide()
            winW = r - l
            // ADR 0088: раскладка машины зависит и от дисплея рабочего стола - пересобираем, если он сменился
            if (wide != this.wide || (wide && onCarDesktop()) != compact) main.post { arrange(wide); picker.reshape(pickerWide()) }
            else if (pw != pickerWide()) main.post { picker.reshape(pickerWide()) }
            if (besideMap.visibility != besideMapWanted()) main.post(syncBesideMap)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(BG)
            addView(root, FrameLayout.LayoutParams(-1, -1))
            addView(picker, FrameLayout.LayoutParams(-1, -1))
        })

        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: return false)
                if (abs(dx) < dp(60) || abs(vx) < abs(vy)) return false
                turn(if (dx > 0) +1 else -1)       // палец вправо - открывается следующая (левая) страница
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (view.ayahAt(e.x, e.y) == 0) return false
                listen()
                return true
            }
        })
        view.setOnTouchListener { _, ev -> gestures.onTouchEvent(ev) }

        head.text = getString(R.string.qr_loading)
        Thread({
            val d = try {
                MadaniData.load(this)
            } catch (e: Exception) {
                AppLog.e("مصحف: данные мусхафа не прочитаны", e)
                null
            }
            main.post {
                data = d
                show(page)
            }
        }, "mushaf-data").start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getIntExtra(EXTRA_PAGE, 0).takeIf { it in 1..QuranPages.PAGES }?.let { if (data != null) show(it) else page = it }
    }

    override fun onResume() {
        super.onResume()
        main.post(follow)
        main.post(syncBesideMap)
    }

    override fun onPause() {
        closePicker()
        main.removeCallbacks(follow)
        main.removeCallbacks(syncBesideMap)
        super.onPause()
    }

    private fun listen() {
        HifzPrefs(this).page = page
        PrayerPlayer.hifz(this, page)
        userPage = false
    }

    /** Звучит план заучивания (а не сура целиком). */
    private fun hifzOn(): Boolean = PrayerPlayer.now.active && PrayerPlayer.hifzNowPage > 0

    /** Играет план - пауза/продолжить; иначе слушать с открытой страницы. */
    private fun onPlay() {
        val n = PrayerPlayer.now
        when {
            hifzOn() && !userPage && !n.paused -> PrayerPlayer.control(this, PrayerPlayer.ACTION_Q_PAUSE)
            hifzOn() && !userPage && n.paused -> PrayerPlayer.control(this, PrayerPlayer.ACTION_Q_RESUME)
            else -> listen()
        }
        main.postDelayed({ updatePlay() }, 300)
    }

    private fun updatePlay() {
        if (!::play.isInitialized) return
        val label = when {
            !hifzOn() || userPage -> getString(R.string.mf_listen_short)
            PrayerPlayer.now.paused -> getString(R.string.mf_resume)
            else -> getString(R.string.mf_pause)
        }
        if (compact) {
            val res = if (label == getString(R.string.mf_pause)) R.drawable.ic_mf_pause else R.drawable.ic_mf_play
            if (res != playIcon) { playIcon = res; icon(play, res, label) } else play.contentDescription = label
            return
        }
        if (play.text != label) play.text = label
    }

    private fun refreshChips() {
        val repeat = HifzPrefs(this).repeatPage
        val label = getString(if (repeat) R.string.mf_mode_repeat else R.string.mf_mode_continuous)
        if (compact) icon(modeChip, if (repeat) R.drawable.ic_mf_repeat_page else R.drawable.ic_mf_continuous, label)
        else modeChip.text = label
    }

    /** Смена режима; если звучит план - сразу в новом режиме с того же места этой страницы. */
    private fun toggleMode() {
        val h = HifzPrefs(this)
        h.repeatPage = !h.repeatPage
        refreshChips()
        if (hifzOn() && !userPage) PrayerPlayer.hifz(this, PrayerPlayer.hifzNowPage, showOnCar = false)
    }

    private fun chip(onClick: () -> Unit) = Button(this).apply {
        isAllCaps = false
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setOnClickListener { onClick() }
    }

    private fun turn(d: Int) {
        val p = (page + d).coerceIn(1, QuranPages.PAGES)
        if (p == page) return
        if (PrayerPlayer.hifzNowPage > 0) userPage = true
        show(p)
    }

    private fun show(p: Int) {
        page = p
        val d = data ?: return
        val built = d.page(p, view.markDigitsReversed)
        if (built == null) AppLog.i("مصحف: страница $p не сложилась по раскладке")
        view.page = built
        view.lit = if (PrayerPlayer.hifzNowPage == p) litCode(PrayerPlayer.hifzNowAyah, PrayerPlayer.hifzNowNext) else 0
        // как в мусхафе Медины: сура, с которой начинается страница, и джуз; номер страницы - под текстом
        val here = QuranPages.surahs(p)
        if (pickedSurah != null && pickedSurah !in here) pickedSurah = null
        val top = pickedSurah ?: here.firstOrNull()
        head.text = top?.let { getString(R.string.mf_head_surah, Quran.name(it)) + PICK_MARK } ?: ""
        juzHead.text = getString(R.string.mf_head_juz, MushafText.arabicDigits(QuranPages.juzOf(p))) + PICK_MARK
        pageNo.text = MushafText.arabicDigits(p)
        carHead.text = (top?.let { Quran.name(it) + "\n" } ?: "") + MushafText.arabicDigits(p)
        updatePlay()
        prev.isEnabled = p > 1
        next.isEnabled = p < QuranPages.PAGES
    }

    /**
     * Раскладка окна. Узкое (телефон): шапка, страница, номер, режим, ряд кнопок снизу. Широкое: слева от страницы
     * (в RTL - в конце строки) столбец кнопок, страница с шапкой и номером - на всю высоту окна.
     */
    private fun arrange(wide: Boolean) {
        val car = wide && onCarDesktop()
        if (this.wide == wide && compact == car) return
        this.wide = wide
        compact = car
        ctlCol = null
        for (v in listOf(headRow, view, pageNo, carHead, modeChip, reciterBtn, prev, play, speed, next, besideMap)) (v.parent as? android.view.ViewGroup)?.removeView(v)
        root.removeAllViews()
        if (!wide) {
            root.orientation = LinearLayout.VERTICAL
            val chips = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(2), dp(8), 0)
                addView(modeChip, LinearLayout.LayoutParams(0, dp(44), 1f))
                addView(reciterBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
            }
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(6), dp(8), dp(8))
                this@MushafActivity.bar = this
                addView(prev, LinearLayout.LayoutParams(0, dp(52), 1f))
                addView(play, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
                addView(speed, LinearLayout.LayoutParams(0, dp(52), 0.8f).apply { marginEnd = dp(8) })
                addView(next, LinearLayout.LayoutParams(0, dp(52), 1f))
            }
            root.addView(headRow, LinearLayout.LayoutParams(-1, -2))
            root.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(pageNo, LinearLayout.LayoutParams(-1, -2))
            root.addView(chips, LinearLayout.LayoutParams(-1, -2))
            root.addView(bar, LinearLayout.LayoutParams(-1, -2))
            applyLabels()
            tileInset()
            return
        }
        if (car) {
            // HOG (ADR 0088, фото صهيب 12-15): шрифт страницы ограничен высотой (15 строк), поэтому на машине шапки и
            // номера нет - страница на всю высоту; сура и номер - вверху узкого столбца значков (касание - выбор суры)
            root.orientation = LinearLayout.HORIZONTAL
            bar = null
            val g = dp(6)
            val ctl = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(carHead, LinearLayout.LayoutParams(-1, -2))
                addView(reciterBtn, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = g })
                addView(prev, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = g * 2 })
                addView(play, LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = g })
                addView(speed, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = g })
                addView(next, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = g })
                addView(modeChip, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = g * 2 })
                addView(besideMap, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = g })
            }
            ctlCol = ctl
            root.addView(view, LinearLayout.LayoutParams(0, -1, 1f))
            // экраны высотой 480 (другие машины): столбец не влезает - прокручивается, а не обрезается
            root.addView(android.widget.ScrollView(this).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                addView(ctl, FrameLayout.LayoutParams(-1, -2))
            }, LinearLayout.LayoutParams(dp(MushafShape.CAR_CONTROLS_DP), -1))
            applyLabels()
            tileInset()
            return
        }
        root.orientation = LinearLayout.HORIZONTAL
        bar = null
        val pageCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(headRow, LinearLayout.LayoutParams(-1, -2))
            addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(pageNo, LinearLayout.LayoutParams(-1, -2))
        }
        val gap = dp(8)
        val ctl = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            // RTL сверху вниз: السابقة, استمع, скорость, التالية, режим - как ряд кнопок телефона справа налево
            addView(reciterBtn, LinearLayout.LayoutParams(-1, dp(56)))
            addView(prev, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = gap * 2 })
            addView(play, LinearLayout.LayoutParams(-1, dp(64)).apply { topMargin = gap })
            addView(speed, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = gap })
            addView(next, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = gap })
            addView(modeChip, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = gap * 2 })
            addView(besideMap, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = gap })
        }
        root.addView(pageCol, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(ctl, LinearLayout.LayoutParams(dp(MushafShape.CONTROLS_DP), -1))
        applyLabels()
        tileInset()
    }

    /** Подписи кнопок: на машине ([compact]) - значки с описанием для TalkBack, иначе - слова, как было. */
    private fun applyLabels() {
        for (b in listOf(prev, next, besideMap, speed, play, modeChip, reciterBtn)) {
            val base = basePad.getOrPut(b) { b.paddingLeft to b.paddingRight }
            if (compact) b.setPadding(dp(2), b.paddingTop, dp(2), b.paddingBottom)
            else b.setPadding(base.first, b.paddingTop, base.second, b.paddingBottom)
        }
        if (compact) {
            icon(prev, R.drawable.ic_mf_prev, getString(R.string.mf_prev))
            icon(next, R.drawable.ic_mf_next, getString(R.string.mf_next))
            icon(besideMap, R.drawable.ic_mf_map, getString(R.string.mf_beside_map))
        } else {
            for ((b, res) in listOf(prev to R.string.mf_prev, next to R.string.mf_next, besideMap to R.string.mf_beside_map)) {
                b.foreground = null
                b.contentDescription = null
                b.text = getString(res)
            }
            play.foreground = null
            play.contentDescription = null
            modeChip.foreground = null
            modeChip.contentDescription = null
            reciterBtn.foreground = null
            reciterBtn.contentDescription = null
        }
        playIcon = 0
        play.text = ""
        updatePlay()
        refreshChips()
        refreshReciter()
    }

    /** Значок по центру кнопки (передний план поверх фона-ripple); цвет - цвет текста кнопки, тускнеет вместе с ней. */
    private fun icon(b: Button, res: Int, desc: String) {
        b.text = ""
        b.contentDescription = desc
        val d = getDrawable(res)?.mutate()?.apply { setTintList(b.textColors) } ?: return
        b.foreground = android.graphics.drawable.LayerDrawable(arrayOf(d)).apply {
            setLayerGravity(0, Gravity.CENTER)
            setLayerSize(0, dp(28), dp(28))
        }
    }

    /**
     * HOG (ADR 0084): в плашке главного экрана у левого нижнего угла лежит кнопка лаунчера «развернуть» (⤢): панель
     * выбора поднимается над ней. Только на экране машины: на телефоне отступы панели задают системные полосы
     * (fitsSystemWindows), их не трогаем. Столбец кнопок (по центру) до угла не доходит.
     */
    /**
     * HOG (ADR 0084): широкая сетка панели (8 сур в ряд) - только в окне шире 900 dp. В плашке рядом с картой (712 px)
     * названия в 8 столбцов обрезались («الأعرا»), там - узкая сетка в 3 столбца.
     */
    private fun pickerWide(): Boolean = wide == true && winW >= dp(MushafShape.PICKER_WIDE_DP)

    private fun tileInset() {
        if (!::picker.isInitialized || !onCarDesktop()) return
        val tile = besideMapWanted() == View.GONE
        picker.setPadding(0, 0, 0, if (tile) dp(TILE_CORNER_DP) else 0)
        // узкая плашка (малая рядом с картой): ряд кнопок снизу отступает от угла слева, «التالية» не под ⤢
        bar?.let { it.setPadding(if (tile) dp(TILE_CORNER_DP) else dp(8), it.paddingTop, dp(8), it.paddingBottom) }
        // ADR 0088: узкий столбец значков стоит в левом углу плашки - нижняя кнопка не под ⤢ лаунчера
        ctlCol?.let { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, if (tile) dp(TILE_CORNER_DP) else dp(4)) }
    }

    /** «Рядом с картой» только в нашем лаунчере на машине, когда мушаф открыт на всё окно (не в плашке). */
    private fun besideMapWanted(): Int =
        if (onCarDesktop() && com.yegorkapomidorka.headswap.launcher.LauncherActions.mushafFullWindow()) View.VISIBLE else View.GONE
    private val syncBesideMap = Runnable { if (::besideMap.isInitialized) { besideMap.visibility = besideMapWanted(); tileInset() } }

    /** Окно на дисплее рабочего стола машины (лаунчер встраивает его на свой виртуальный дисплей). */
    @Suppress("DEPRECATION")
    private fun onCarDesktop(): Boolean =
        com.yegorkapomidorka.headswap.dex.DexState.running &&
            windowManager.defaultDisplay.displayId != android.view.Display.DEFAULT_DISPLAY

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Шапка (сура, джуз) - кнопка: рамка, высота пальца, касание открывает выбор. */
    private fun TextView.pickable(onClick: () -> Unit) {
        minHeight = dp(48)
        setPadding(dp(12), dp(4), dp(12), dp(4))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.argb(0x80, 0xC9, 0xA8, 0x5C))
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun refreshReciter() {
        val label = getString(R.string.mf_reciter_btn, HifzPrefs(this).reciter.nameAr)
        if (compact) icon(reciterBtn, R.drawable.ic_mf_reciter, label) else reciterBtn.text = label
    }

    private fun openPicker(tab: MushafPick.Tab) {
        if (data == null && tab != MushafPick.Tab.RECITER) return
        AppLog.i("مصحف: выбор открыт ($tab)", false)
        val h = HifzPrefs(this)
        picker.open(tab, page, h.reciter, h.repeatPage, pickerWide(), pickedSurah)
        picker.visibility = View.VISIBLE
        armAutoClose()
    }

    private fun closePicker() {
        main.removeCallbacks(autoClose)
        if (::picker.isInitialized) picker.visibility = View.GONE
    }

    /** Чтец выбран: запомнить; если звучит план - сразу продолжить новым голосом с этой страницы. */
    private fun chooseReciter(r: Quran.Reciter) {
        closePicker()
        val h = HifzPrefs(this)
        val changed = h.reciter != r
        h.reciter = r
        refreshReciter()
        AppLog.i("مصحف: чтец ${r.name}${if (changed) "" else " (тот же)"}", false)
        // звучит (не на паузе) - сразу новым голосом со звучащей страницы, даже если листал сам; на паузе - голос со следующего «استمع»
        if (changed && hifzOn() && !PrayerPlayer.now.paused) PrayerPlayer.hifz(this, PrayerPlayer.hifzNowPage, showOnCar = false)
    }

    /** Переход из панели: как листание руками - во время чтения страница не тянется назад к чтецу. */
    private fun turnTo(p: Int) {
        val t = p.coerceIn(1, QuranPages.PAGES)
        if (t == page) return
        if (PrayerPlayer.hifzNowPage > 0) userPage = true
        show(t)
    }

    private val autoClose = Runnable { closePicker() }

    private fun armAutoClose() {
        main.removeCallbacks(autoClose)
        main.postDelayed(autoClose, MushafPick.AUTO_CLOSE_MS)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::picker.isInitialized && picker.visibility == View.VISIBLE) armAutoClose()
        return super.dispatchTouchEvent(ev)
    }

    @Deprecated("Activity.onBackPressed")
    override fun onBackPressed() {
        if (::picker.isInitialized && picker.visibility == View.VISIBLE) closePicker() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    companion object {
        const val EXTRA_PAGE = "page"
        private const val PICK_MARK = "  ▾"
        /** Угол плашки под кнопкой лаунчера ⤢ (56 px на экране машины, 1 dp = 1 px). */
        private const val TILE_CORNER_DP = 64
        private val BG = Color.rgb(0x14, 0x17, 0x1C)
        private val GOLD = Color.rgb(0xC9, 0xA8, 0x5C)

        /** Звучащий элемент плана -> что подсветить: аят (код) или басмала суры следующего аята (-сура). */
        fun litCode(ayah: Int, nextAyah: Int): Int = when {
            ayah > 0 -> ayah
            ayah == 0 && nextAyah > 0 -> -(nextAyah / 1000)
            else -> 0
        }

        fun open(ctx: Context, page: Int = 0) {
            ctx.startActivity(Intent(ctx, MushafActivity::class.java).putExtra(EXTRA_PAGE, page)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).apply { if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }
    }
}

/** Раскладка и текст мусхафа Медины из assets/mushaf, один раз на процесс. */
object MadaniData {
    class Data(private val layout: Map<Int, MadaniLayout.PageLines>, private val byPage: Map<Int, List<MadaniLayout.Ayah>>) {
        fun page(p: Int, markDigitsReversed: Boolean): MadaniLayout.Page? {
            val l = layout[p] ?: return null
            return MadaniLayout.page(p, l, byPage[p].orEmpty(), markDigitsReversed)
        }
    }

    @Volatile private var cache: Data? = null

    fun load(ctx: Context): Data {
        cache?.let { return it }
        val layout = ctx.assets.open("mushaf/layout.txt").reader(Charsets.UTF_8).use { MadaniLayout.parseLayout(it) }
        val ayahs = ctx.assets.open("mushaf/hafs.tsv").reader(Charsets.UTF_8).use { MadaniLayout.parseText(it) }
        return Data(layout, ayahs.groupBy { it.page }).also { cache = it }
    }
}
