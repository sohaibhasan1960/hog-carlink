package com.yegorkapomidorka.headswap.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.aa.BridgeMode
import com.yegorkapomidorka.headswap.aa.CarPreset
import com.yegorkapomidorka.headswap.link.car.CarNetwork
import com.yegorkapomidorka.headswap.link.car.CarPairing
import com.yegorkapomidorka.headswap.link.car.CarWifi
import com.yegorkapomidorka.headswap.link.car.WifiQr
import com.yegorkapomidorka.headswap.link.car.WifiScan
import com.yegorkapomidorka.headswap.dex.PhoneActivation

/**
 * Онбординг (Onboarding.dc.html) и чеклист готовности. Первый шаг - выбор режима, дальше путь зависит от него
 * (OnboardingPath): Android Auto - прежние десять шагов из Readiness.STEPS, свой лаунчер - режим разработчика, активация и общие шаги.
 * При первом запуске уже выполненные шаги (определяются автоматически или отмечены вручную) пропускаются, при повторном
 * прохождении показываются все. В конце - чеклист со статусом каждого пункта; тот же чеклист открывается из Настроек.
 */
class OnboardingScreen(
    host: MainActivity,
    private val showAll: Boolean,
    startAtChecklist: Boolean,
    startAt: StepId? = null,
    /** HOG CarLink (01 R5 / 03 R6 м2): режим установки - все шаги, проверка пробуждения, в конце отчёт установки. */
    private val install: Boolean = false,
) : Screen(host) {
    private val root = ctx.vbox()
    override val view: View get() = root
    private val ui = UiPrefs(ctx)
    private val aa = AaPrefs(ctx)
    private val setup = SetupPrefs(ctx)
    private val desktopOk = BridgeMode.desktopSupported(Build.VERSION.SDK_INT)
    private val sdk = Build.VERSION.SDK_INT

    /** HOG CarLink (03 R4): способ подключения машины - от него хвост пути. */
    private var conn = setup.conn

    /** HOG CarLink (03 R3): шаг не из пути (выбор машины из Настроек) - один шаг и назад, без чеклиста. */
    private var standalone: StepInfo? = null

    /** HOG CarLink (03 R7): карточка «Свой лаунчер» на шаге режима раскрыта. */
    private var advancedShown = false

    /** HOG CarLink (03 R11): журнал шагов; [how] - как ушли с текущего шага (ставится перед next/back). */
    private val obLog = OnboardingLog()
    private var how = "open"

    /** HOG CarLink (03 R1): идёт «Проверить подключение»; итог для показа на шаге. */
    private var tryBusy = false
    private var tryMsg: Pair<String, Int>? = null

    /** Режим, по которому строится путь: сохранённый в настройках, при отладке шагом лаунчера - лаунчер. */
    private var chosen = OnboardingPath.modeFor(BridgeMode.effective(aa.bridgeMode, Build.VERSION.SDK_INT), startAt)
    private var queue: List<StepInfo>
    private var pos = 0

    /** Блок активации живёт между перерисовками шага: идущая попытка и введённые порты не теряются. */
    private var activation: PhoneActivationBlock? = null
    private var renderedReady = false
    private var renderedBusy = false
    private var renderedLabel = ""
    private var checklist = false

    /** Шаг открыт из чеклиста: после него возвращаемся в чеклист. */
    private var single: StepInfo? = null
    private var shownDone = false

    /** Машина, отмеченная на шаге выбора, но ещё не применённая. */
    private var carChoice: CarPreset? = null

    /** HOG CarLink: ждём «Устройства поблизости», чтобы потом открыть выбор машины. */
    private var awaitingCarBt = false

    /** HOG CarLink: проверка Wi-Fi машины с шага онбординга (как «Сохранить и проверить» в настройках). */
    private var cwCheck: CarNetwork? = null
    private val cwHandler = Handler(Looper.getMainLooper())

    init {
        if (startAt != null && startAt !in OnboardingPath.full(chosen, desktopOk, conn, sdk, install)) standalone = Readiness.info(startAt)
        queue = buildQueue(startAt)
        checklist = standalone == null && (startAtChecklist || queue.isEmpty())
        if (startAt != null) pos = queue.indexOfFirst { it.id == startAt }.coerceAtLeast(0)
        if (install) AppLog.i("онбординг: режим установки")
        render()
    }

    private fun buildQueue(keep: StepId?): List<StepInfo> =
        OnboardingPath.queue(chosen, desktopOk, showAll, { Readiness.isDone(ctx, it) }, keep, conn, sdk, install).map { Readiness.info(it) }

    /** Строки чеклиста: шаги выбранного пути без выбора режима. */
    private fun checklistSteps(): List<StepInfo> = OnboardingPath.full(chosen, false, conn, sdk, install).map { Readiness.info(it) }

    override fun tick() {
        val block = activation ?: return
        if (checklist || current()?.id != StepId.ACTIVATE) return
        block.refresh()
        if (block.ready && !renderedReady) { next(); return }      // активация прошла, пока шаг был открыт: идём дальше сами
        if (block.ready != renderedReady || PhoneActivation.busy != renderedBusy || block.activateLabel != renderedLabel) render()
    }

    override fun onShow() {
        // вернулись из системных настроек: статус мог измениться
        val id = current()?.id
        when {
            checklist -> render()
            // HOG CarLink: шаг Android Auto открыт (кнопка «Сделал»), проверка пробуждения - итог по возвращении
            id != null && (id in Readiness.AA_MANUAL || id == StepId.WAKE) -> render()
            id != null && Readiness.isDone(ctx, id) != shownDone -> render()
        }
    }

    override fun onPermissionResult() {
        awaitingWifiScan?.let {
            awaitingWifiScan = null
            if (WifiScan.granted(ctx)) it()
        }
        awaitingQr?.let {
            awaitingQr = null
            it(QrScan.granted(ctx))
        }
        if (awaitingCarBt) {
            awaitingCarBt = false
            CarPairing.start(host)      // отказ выбор не блокирует: шаг останется невыполненным
        }
        val s = current() ?: return
        if (!checklist && s.id == StepId.ACTIVATE) { activation?.onPermissionResult(); return }      // render() потерял бы ожидание разрешения
        if (!checklist && Readiness.isDone(ctx, s.id) && (s.id == StepId.NOTIF || s.id == StepId.MIC || s.id == StepId.LOCAL_NET)) next("auto") else render()
    }

    override fun onActivityResultDone() = render()

    override fun onHide() {
        cwCheck?.release("onboarding")
        cwCheck = null
        qrScan?.dismiss()
        qrScan = null
    }

    override fun onBack(): Boolean {
        how = "back"
        when {
            standalone != null -> return false
            checklist -> { ui.onboardingDone = true; return false }
            single != null -> { single = null; checklist = true; render() }
            pos > 0 -> { pos--; render() }
            else -> { ui.onboardingDone = true; return false }      // вышли из онбординга сами: больше не навязываем
        }
        return true
    }

    private fun current(): StepInfo? = if (checklist) null else (standalone ?: single ?: queue.getOrNull(pos))

    private fun next(why: String = "next") {
        how = why
        tryMsg = null
        if (standalone != null) {
            obLog.show(null, why)
            host.back()
            return
        }
        if (single != null) {
            single = null
            checklist = true
        } else if (pos + 1 < queue.size) {
            pos++
        } else {
            checklist = true
        }
        render()
    }

    private fun render() {
        root.removeAllViews()
        val s = if (checklist) null else current()
        if (checklist || s != null) obLog.show(s?.id, how)
        how = "auto"
        when {
            checklist -> renderChecklist()
            s == null -> return
            s.id == StepId.CAR -> renderCar(s)
            s.id == StepId.CAR_WIFI -> renderCarWifi(s)
            s.id == StepId.MODE -> renderMode(s)
            s.id == StepId.ACTIVATE -> renderActivate(s)
            s.id == StepId.CONN -> renderConn(s)
            s.id == StepId.TRY -> renderTry(s)
            s.id == StepId.WAKE -> renderWake(s)
            else -> renderStep(s)
        }
    }

    /** Полоса «Шаг n из N» с точками. */
    private fun renderProgress(s: StepInfo) {
        val c = ctx
        // из чеклиста номер считается по полному пути, иначе по очереди (выполненные шаги в ней уже пропущены)
        val ids = if (single != null || standalone != null) OnboardingPath.full(chosen, desktopOk, conn, sdk, install) else queue.map { it.id }
        val (n, total) = OnboardingPath.progress(ids, s.id)
        root.pad(c, 20, 20, 20, 24)
        if (standalone != null) return      // HOG CarLink (03 R3): шаг из Настроек - без «шаг n из N»
        val top = c.hbox().apply {
            addView(c.text(c.getString(R.string.onb_step_progress, n, total), 14f, 600, c.clr(R.color.on2)), lp(0, WRAP, 1f))
            val dots = c.hbox(6)
            for (i in 1..total) {
                dots.addView(View(c).apply { background = c.shape(c.clr(if (i <= n) R.color.pri else R.color.line), 3) }, lp(c.dp(if (total > 8) 14 else if (total > 6) 18 else 28), c.dp(6)))
            }
            addView(dots)
        }
        root.addView(top, c.lpDp(MATCH, 48))
    }

    private fun renderStep(s: StepInfo) {
        val c = ctx
        val done = Readiness.isDone(c, s.id)
        shownDone = done
        renderProgress(s)
        renderTitle(s)

        // прокручивается только картинка и текст, заголовок остаётся на месте
        val body = c.vbox().apply {
            // с подсказкой и на шагах с окном Android Auto макет компактнее: текст целиком виден без прокрутки
            val compact = s.hint != null || s.id == StepId.AA_DEV || s.id == StepId.AA_UNKNOWN
            if (s.id !in NO_MOCK) addView(c.stepMockCard(Mocks.build(c, s.id), compact), lp(MATCH, WRAP).margins(c, 0, 4, 0, 0))
            val text = c.vbox(10).apply { pad(c, 0, 18, 0, 36) }     // нижний отступ больше затемнения края: конец текста не тонет в fade
            if (done) text.addView(c.doneChip(c.getString(R.string.onb_done_chip)), lp(WRAP, WRAP))
            text.addView(c.numberedList(s.listItems(c)), lp(MATCH, WRAP))
            // В пути лаунчера уведомления нужны прежде всего для кода сопряжения активации.
            val hint = if (s.id == StepId.NOTIF && chosen == BridgeMode.DESKTOP) R.string.step_notif_hint_launcher else s.hint
            hint?.let { text.addView(c.stepHint(c.getString(it)), lp(MATCH, WRAP)) }
            addView(text, lp(MATCH, WRAP))
        }
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))

        val buttons = c.vbox(4)
        // HOG CarLink (03 R2): шаг Android Auto открывали - главная кнопка «Сделал» (ручная отметка), открыть снова - второй
        val opened = !done && s.id in Readiness.AA_MANUAL && setup.isOpened(s.id.key)
        if (opened) {
            buttons.addView(c.primaryButton(c.getString(R.string.onb_did_it)).apply {
                setOnClickListener {
                    ui.setManualDone(s.id.key, true)
                    setup.setSkipped(s.id.key, false)
                    AppLog.i("онбординг: ${s.id.key} отмечен вручную")
                    next("done")
                }
            })
            buttons.addView(c.containerButton(c.getString(s.primary)).apply { setOnClickListener { onPrimary(s, false) } })
        } else {
            val primaryLabel = if (done && s.id != StepId.FIRST) c.getString(R.string.onb_next) else c.getString(s.primary)
            buttons.addView(c.primaryButton(primaryLabel).apply { setOnClickListener { onPrimary(s, done) } })
        }
        val showExtra = s.extra != null && !done && (s.id != StepId.BACKGROUND || Readiness.needsVendorBackground())
        if (showExtra) {
            val extraLabel = when {
                s.id != StepId.BACKGROUND -> s.extra!!
                Readiness.isHonor() -> R.string.step_background_extra_honor
                Readiness.isSamsung() -> R.string.step_background_extra_samsung
                else -> s.extra!!
            }
            buttons.addView(c.containerButton(c.getString(extraLabel)).apply { setOnClickListener { onExtra(s) } })
        }
        val skipLabel = if (done && s.id != StepId.FIRST) c.getString(R.string.onb_back) else c.getString(s.skip)
        buttons.addView(c.linkButton(skipLabel, 48).apply { setOnClickListener { onSkip(s, done) } })
        root.addView(buttons, lp(MATCH, WRAP))
    }

    /** Первый шаг: Android Auto или свой лаунчер. Выбор пишется в тот же режим моста, что переключатель в «Режиме». */
    private fun renderMode(s: StepInfo) {
        val c = ctx
        shownDone = Readiness.isDone(c, s.id)
        renderProgress(s)
        renderTitle(s)
        val launcher = chosen == BridgeMode.DESKTOP
        val body = c.vbox(12).apply { pad(c, 0, 4, 0, 24) }
        body.addView(c.text(c.getString(s.body!!), 17f, 400, c.clr(R.color.on2)).apply { lineHeight = c.spPx(24f) })
        body.addView(
            c.modeCard(R.drawable.ic_car, c.getString(R.string.bm_aa), c.getString(R.string.step_mode_aa_body), emptyList(), !launcher) { pickMode(BridgeMode.ANDROID_AUTO) },
            lp(MATCH, WRAP).margins(c, 0, 4, 0, 0),
        )
        // HOG CarLink (обзор 12-12, 03 R7): по умолчанию Android Auto, «Свой лаунчер» - под «Дополнительно»
        if (launcher || advancedShown) {
            body.addView(
                c.modeCard(R.drawable.ic_plug, c.getString(R.string.bm_own_launcher), c.getString(R.string.step_mode_own_body), listOf(c.getString(R.string.app_name), "CarDash"), launcher) { pickMode(BridgeMode.DESKTOP) },
                lp(MATCH, WRAP),
            )
        } else {
            body.addView(c.linkButton(c.getString(R.string.step_mode_advanced), 48).apply {
                setOnClickListener {
                    advancedShown = true
                    AppLog.i("онбординг, режим: открыты дополнительные")
                    render()
                }
            }, lp(MATCH, WRAP))
        }
        if (launcher) {
            body.addView(
                c.modeWarning(c.getString(R.string.step_mode_warn_title), c.getString(R.string.step_mode_warn_body), c.getString(R.string.step_mode_warn_risk)),
                lp(MATCH, WRAP),
            )
        }
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))
        root.addView(c.primaryButton(c.getString(s.primary)).apply {
            setOnClickListener {
                ui.setManualDone(s.id.key, true)
                AppLog.i("онбординг, режим: ${chosen.key}")
                next("done")
            }
        })
    }

    private fun pickMode(m: BridgeMode) {
        if (aa.bridgeMode != m) {
            aa.bridgeMode = m
            AppLog.i("настройка: режим моста -> ${m.key} (онбординг)")
        }
        if (chosen != m) {
            chosen = m
            queue = buildQueue(StepId.MODE)      // хвост очереди зависит от режима
            pos = queue.indexOfFirst { it.id == StepId.MODE }.coerceAtLeast(0)
        }
        render()
    }

    /**
     * Шаг активации лаунчера: статус, макет, пункты и поля ручного ввода ведёт PhoneActivationBlock (тот же поток, что в «Режиме»),
     * заголовок и кнопки - как у остальных шагов. Внизу «Активировать» (во время попытки «Отмена») и «Ввести порт и код вручную».
     * Когда активация прошла, пока шаг открыт, онбординг идёт дальше сам (tick); если шаг открыт уже активированным - «Дальше».
     */
    private fun renderActivate(s: StepInfo) {
        val c = ctx
        val block = activation ?: PhoneActivationBlock(host, c.resources.getStringArray(s.list!!).toList(), s.hint!!, embedded = true).also { activation = it }
        block.refresh()
        val ready = block.ready
        val busy = PhoneActivation.busy
        shownDone = Readiness.isDone(c, s.id)
        renderedReady = ready
        renderedBusy = busy
        renderedLabel = block.activateLabel
        renderProgress(s)
        (block.titleView.parent as? ViewGroup)?.removeView(block.titleView)
        root.addView(block.titleView, lp(MATCH, WRAP).margins(c, 0, 4, 0, 16))
        (block.view.parent as? ViewGroup)?.removeView(block.view)
        val body = c.vbox().apply {
            pad(c, 0, 4, 0, 36)
            addView(block.view, lp(MATCH, WRAP))
        }
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))
        val buttons = c.vbox(4)
        when {
            ready -> {
                buttons.addView(c.primaryButton(c.getString(R.string.onb_next)).apply { setOnClickListener { next() } })
                buttons.addView(c.linkButton(c.getString(R.string.onb_back), 48).apply { setOnClickListener { stepBack() } })
            }
            busy -> buttons.addView(c.primaryButton(c.getString(R.string.pa_cancel)).apply { setOnClickListener { block.cancelNow() } })
            else -> {
                buttons.addView(c.primaryButton(block.activateLabel).apply { setOnClickListener { block.activateNow() } })
                buttons.addView(c.containerButton(c.getString(R.string.pa_manual_toggle)).apply { setOnClickListener { block.toggleManual() } })
            }
        }
        root.addView(buttons, lp(MATCH, WRAP))
    }

    /**
     * Последний шаг: какая у вас машина. Выпадашка только показывает настройки машины, «Применить» пишет их (AaPrefs.applyCar),
     * «Пропустить» (для опытных) ничего не трогает и ставит ручную отметку шага.
     */
    private fun renderCar(s: StepInfo) {
        val c = ctx
        shownDone = Readiness.isDone(c, s.id)
        renderProgress(s)
        renderTitle(s)
        val aa = AaPrefs(c)
        if (carChoice == null) carChoice = aa.carPreset

        val applyBtn = c.primaryButton(c.getString(s.primary))
        fun refresh() {
            applyBtn.isEnabled = carChoice != null
            applyBtn.alpha = if (carChoice != null) 1f else 0.45f
        }
        val chooser = CarChooser(c, withOther = false) { p ->
            carChoice = p
            refresh()
        }
        carChoice?.let { chooser.show(it) }

        val body = c.vbox(12).apply { pad(c, 0, 4, 0, 24) }
        body.addView(c.text(c.getString(s.body!!), 17f, 400, c.clr(R.color.on2)).apply { lineHeight = c.spPx(24f) })
        body.addView(chooser.view, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))

        applyBtn.setOnClickListener {
            val p = carChoice ?: return@setOnClickListener
            aa.applyCar(p)
            AppLog.i("онбординг, мой автомобиль: ${p.name}, применены ${p.settings}")
            next("done")
        }
        refresh()
        val buttons = c.vbox(4)
        buttons.addView(applyBtn)
        buttons.addView(c.linkButton(c.getString(s.skip), 48).apply {
            setOnClickListener {
                AppLog.i("онбординг, мой автомобиль: пропущен")
                ui.setManualDone(s.id.key, true)
                next()
            }
        })
        root.addView(buttons, lp(MATCH, WRAP))
    }

    /**
     * HOG CarLink: Wi-Fi машины прямо в онбординге. «Сохранить и проверить» входит в сеть с переднего плана: здесь человек
     * один раз одобряет системный диалог, дальше сервис входит сам. Проверку держим 5 с и снимаем.
     */
    private fun renderCarWifi(s: StepInfo) {
        val c = ctx
        val cw = CarWifi(c)
        shownDone = cw.isSet
        renderProgress(s)
        renderTitle(s)

        val body = c.vbox(12).apply { pad(c, 0, 4, 0, 24) }
        body.addView(c.text(c.getString(s.body!!), 16f, 400, c.clr(R.color.on2)).apply { lineHeight = c.spPx(23f) })
        // HOG CarLink (03 R13): подпись над полем постоянная (подсказка внутри исчезает при вводе), пароль можно показать
        val ssid = wifiField(c.getString(R.string.wl_cw_ssid_hint), password = false).apply { setText(cw.ssid.orEmpty()) }
        val pass = wifiField(c.getString(R.string.wl_cw_pass_hint), password = true).apply { setText(cw.pass) }
        body.addView(fieldLabel(c.getString(R.string.wl_cw_ssid_hint), ssid), lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        body.addView(ssid, lp(MATCH, WRAP))
        body.addView(fieldLabel(c.getString(R.string.wl_cw_pass_hint), pass), lp(MATCH, WRAP))
        body.addView(c.hbox(8).apply {
            addView(pass, lp(0, WRAP, 1f))
            addView(passwordToggle(pass), lp(WRAP, c.dp(56)))
        }, lp(MATCH, WRAP))
        val result = c.text("", 14f, 500, c.clr(R.color.on2)).apply { visibility = View.GONE }
        body.addView(
            c.outlineButton(c.getString(R.string.wl_cw_scan), heightDp = 52, sp = 15f).apply {
                setOnClickListener {
                    scanCarWifi(ssid) { msg ->
                        result.text = msg
                        result.setTextColor(c.clr(R.color.warn))
                        result.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE
                    }
                }
            },
            lp(MATCH, c.dp(52)),
        )
        // HOG CarLink: QR-код Wi-Fi с экрана машины -> оба поля сразу
        if (QrScan.hasCamera(c)) {
            body.addView(
                c.outlineButton(c.getString(R.string.wl_cw_qr), heightDp = 52, sp = 15f).apply {
                    setOnClickListener {
                        scanCarWifiQr(ssid, pass) { msg, color ->
                            result.text = msg
                            result.setTextColor(c.clr(color))
                            result.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE
                        }
                    }
                },
                lp(MATCH, c.dp(52)),
            )
        }
        body.addView(result, lp(MATCH, WRAP))
        s.hint?.let {
            body.addView(
                c.text(c.getString(it), 14f, 400, c.clr(R.color.onpric)).apply {
                    lineHeight = c.spPx(20f)
                    background = c.shape(c.clr(R.color.pric), 16)
                    pad(c, 14, 12, 14, 12)
                },
                lp(MATCH, WRAP).margins(c, 0, 8, 0, 0),
            )
        }
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))

        fun show(text: String, color: Int) {
            result.text = text
            result.setTextColor(c.clr(color))
            result.visibility = View.VISIBLE
        }
        val nextBtn = c.primaryButton(c.getString(R.string.onb_next)).apply { setOnClickListener { next() } }
        fun enableNext(on: Boolean) {
            nextBtn.isEnabled = on
            nextBtn.alpha = if (on) 1f else 0.45f
        }
        val saveBtn = c.containerButton(c.getString(s.primary)).apply {
            setOnClickListener {
                val name = ssid.text.toString().trim()
                if (name.isEmpty()) {
                    show(c.getString(R.string.wl_cw_need_ssid), R.color.warn)
                    return@setOnClickListener
                }
                val pw = pass.text.toString()
                CarWifi(c).save(name, pw)
                AppLog.i("онбординг: Wi-Fi машины сохранён")
                how = "done"
                enableNext(true)
                cwCheck?.release("recheck")
                val net = CarNetwork(c)
                cwCheck = net
                show(c.getString(R.string.wl_cw_checking), R.color.on2)
                val fail = {
                    if (cwCheck === net) {
                        show(c.getString(R.string.step_car_wifi_fail), R.color.warn)
                        cwCheck = null
                    }
                }
                net.request(
                    name, pw, CW_CHECK_TIMEOUT_MS,
                    onAvailable = {
                        if (cwCheck === net) {
                            show(c.getString(R.string.wl_cw_ok), R.color.ok)
                            cwHandler.postDelayed({
                                if (cwCheck === net) {
                                    net.release("check")
                                    cwCheck = null
                                }
                            }, CW_CHECK_HOLD_MS)
                        }
                    },
                    onUnavailable = { fail() },
                    onLost = { fail() },
                )
            }
        }
        enableNext(cw.isSet)
        val buttons = c.vbox(4)
        buttons.addView(nextBtn)
        buttons.addView(saveBtn)
        buttons.addView(c.linkButton(c.getString(s.skip), 48).apply { setOnClickListener { next("skip") } })
        root.addView(buttons, lp(MATCH, WRAP))
    }

    /** HOG CarLink (03 R13): постоянная подпись над полем, связана с ним для TalkBack. */
    private fun fieldLabel(text: String, field: View): View = ctx.text(text, 14f, 500, ctx.clr(R.color.on2)).apply {
        pad(ctx, 4, 4, 4, 2)
        if (field.id == View.NO_ID) field.id = View.generateViewId()
        labelFor = field.id
    }

    /** HOG CarLink (03 R13): «Показать/Скрыть» пароль; курсор остаётся в конце. */
    private fun passwordToggle(field: EditText): View {
        val c = ctx
        var shown = false
        return c.linkButton(c.getString(R.string.onb_show_password), 56, 15f).apply {
            setOnClickListener {
                shown = !shown
                val sel = field.selectionEnd
                field.inputType = InputType.TYPE_CLASS_TEXT or
                    if (shown) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
                field.typeface = c.sans(400)
                if (sel >= 0) field.setSelection(sel.coerceAtMost(field.text.length))
                (getChildAt(0) as? android.widget.TextView)?.text = c.getString(if (shown) R.string.onb_hide_password else R.string.onb_show_password)
            }
        }
    }

    private fun wifiField(hint: String, password: Boolean): EditText = EditText(ctx).apply {
        this.hint = hint
        minHeight = ctx.dp(56)      // HOG CarLink (03 R13): высота растёт с крупным шрифтом, а не режет текст
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(ctx.clr(R.color.on))
        setHintTextColor(ctx.clr(R.color.on2))
        background = ctx.shape(ctx.clr(R.color.surf2), 14)
        pad(ctx, 16, 8, 16, 8)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or
            if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        typeface = ctx.sans(400)      // setInputType для пароля сам ставит моноширинный
    }

    /** HOG CarLink: выбор машины. На Android 12+ сначала «Устройства поблизости» (без него ACL машины не доставляются). */
    private var awaitingWifiScan: (() -> Unit)? = null

    /** HOG CarLink: список сетей рядом -> имя сети машины в поле (см. WifiScan). */
    private fun scanCarWifi(field: EditText, warn: (String) -> Unit) {
        val c = ctx
        if (!WifiScan.granted(c)) {
            awaitingWifiScan = { scanCarWifi(field, warn) }
            host.requestPermissions(WifiScan.PERMISSIONS, REQ_WIFI_SCAN)
            return
        }
        if (!WifiScan.locationOn(c)) {
            warn(c.getString(R.string.wl_cw_scan_location))
            return
        }
        WifiScan.start(c)
        warn(c.getString(R.string.wl_cw_scanning))
        cwHandler.postDelayed({
            val nets = WifiScan.nearby(c)
            if (nets.isEmpty()) {
                warn(c.getString(R.string.wl_cw_scan_none))
                return@postDelayed
            }
            warn("")
            android.app.AlertDialog.Builder(c, R.style.Theme_Headswap_Dialog)
                .setTitle(R.string.wl_cw_scan_title)
                .setItems(nets.map { "${WifiScan.bars(it.level)}  ${it.ssid}" }.toTypedArray()) { _, i -> field.setText(nets[i].ssid) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }, WifiScan.SETTLE_MS)
    }

    private var awaitingQr: ((Boolean) -> Unit)? = null
    private var qrScan: QrScan? = null

    /** HOG CarLink: QR-код Wi-Fi с экрана машины -> имя сети и пароль в поля (см. QrScan, WifiQr). */
    private fun scanCarWifiQr(ssid: EditText, pass: EditText, show: (String, Int) -> Unit) {
        val c = ctx
        if (!QrScan.granted(c)) {
            awaitingQr = { ok -> if (ok) scanCarWifiQr(ssid, pass, show) else show(c.getString(R.string.wl_cw_qr_permission), R.color.warn) }
            host.requestPermissions(arrayOf(QrScan.PERMISSION), REQ_QR_SCAN)
            return
        }
        qrScan?.dismiss()
        qrScan = QrScan(
            c, c.getString(R.string.wl_cw_qr_title), c.getString(R.string.wl_cw_qr_hint),
            onText = { text ->
                val net = WifiQr.parse(text)
                if (net == null) {
                    val link = WifiQrHint.isDownloadLink(text)
                    AppLog.i("онбординг: QR Wi-Fi машины: не Wi-Fi код (${text.length} симв., ссылка=$link)")
                    // HOG CarLink (03 R14): у CarLife на экране обычно ссылка на загрузку - подсказываем, что искать, ссылку не показываем
                    show(if (link) c.getString(R.string.wl_cw_qr_download) else c.getString(R.string.wl_cw_qr_not_wifi, text.take(QR_SHOW_CHARS)), R.color.warn)
                } else {
                    ssid.setText(net.ssid)
                    pass.setText(net.pass)
                    AppLog.i("онбординг: QR Wi-Fi машины: сеть (имя ${net.ssid.length} симв., в лог не пишем), пароль " + if (net.pass.isEmpty()) "пустой" else "${net.pass.length} симв.")
                    show(c.getString(R.string.wl_cw_qr_filled), R.color.ok)
                }
            },
            onError = { show(c.getString(R.string.wl_cw_qr_no_camera, it), R.color.warn) },
        ).also { it.show() }
    }

    private fun pickCar() {
        if (!Readiness.carBtGranted(ctx)) {
            awaitingCarBt = true
            host.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_CAR_BT)
            return
        }
        CarPairing.start(host)
    }

    /** Прокрутка с затемнением края: видно, что текст продолжается. */
    private fun fadingScroll(content: View) = ScrollView(ctx).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(ctx.dp(24))
        isVerticalScrollBarEnabled = true
        isScrollbarFadingEnabled = true     // постоянная полоса ложится на правый край карточки-иллюстрации; хвост текста и так виден по затемнению
        addView(content)
    }

    /** Заголовок шага под строкой «Шаг n из N»: вне прокрутки. */
    private fun renderTitle(s: StepInfo) {
        val c = ctx
        root.addView(
            c.text(c.getString(s.title), 24f, 600).apply { letterSpacing = -0.01f; lineHeight = c.dp(30) },
            lp(MATCH, WRAP).margins(c, 0, 4, 0, 16),
        )
    }

    private fun onPrimary(s: StepInfo, done: Boolean) {
        val c = ctx
        if (done && s.id != StepId.FIRST) { next(); return }
        when (s.id) {
            StepId.AA_DEV, StepId.AA_UNKNOWN -> { setup.setOpened(s.id.key); Actions.openAaSettings(c) }
            StepId.AUTOSTART -> { setup.setOpened(s.id.key); Actions.startServerFromUi(c) }
            StepId.LOCAL_NET -> requestLocalNet()
            StepId.CONN, StepId.TRY, StepId.WAKE -> {}      // свои кнопки в renderConn / renderTry / renderWake
            StepId.NOTIF -> requestNotifications()
            StepId.BACKGROUND -> when {
                !Readiness.batteryOk(c) -> Readiness.requestIgnoreBattery(c)
                else -> Readiness.openVendorBackground(c)
            }
            StepId.MIC -> requestMic()
            StepId.BLUETOOTH -> Readiness.openBluetoothSettings(c)
            StepId.LOCATION -> Readiness.openLocationSettings(c)
            StepId.FIRST -> { ui.setManualDone(s.id.key, true); next("done") }
            StepId.CAR -> next()      // свои кнопки в renderCar
            StepId.CAR_WIFI -> next()      // свои кнопки в renderCarWifi
            StepId.CAR_PICK -> pickCar()
            StepId.DEVMODE -> Readiness.openDeviceInfo(c)
            StepId.MODE, StepId.ACTIVATE -> {}      // свои кнопки в renderMode / renderActivate
        }
    }

    private fun onExtra(s: StepInfo) {
        try {
            when (s.id) {
                StepId.BACKGROUND -> Readiness.openVendorBackground(ctx)
                else -> {}
            }
        } catch (e: Exception) {
            AppLog.e("шаг ${s.id}: не открыть системный экран", e)
        }
    }

    private fun onSkip(s: StepInfo, done: Boolean) {
        if (done && s.id != StepId.FIRST) { stepBack(); return }
        when (s.id) {
            StepId.FIRST -> stepBack()
            // HOG CarLink (обзор 12-12, 03 R2): «Пропустить» на шагах Android Auto - не «Сделано»: чеклист покажет «Пропущено»
            StepId.AA_DEV, StepId.AA_UNKNOWN, StepId.AUTOSTART -> {
                setup.setSkipped(s.id.key, true)
                AppLog.i("онбординг: ${s.id.key} пропущен")
                next("skip")
            }
            StepId.BACKGROUND, StepId.BLUETOOTH, StepId.LOCATION, StepId.DEVMODE -> { ui.setManualDone(s.id.key, true); next("done") }
            else -> next("skip")
        }
    }

    /** HOG CarLink (03 R5): ACCESS_LOCAL_NETWORK (Android 17+) в онбординге, до шага сети машины. */
    private fun requestLocalNet() {
        if (sdk < OnboardingPath.LOCAL_NET_SDK) { next("auto"); return }
        val p = Manifest.permission.ACCESS_LOCAL_NETWORK
        if (!firstAsk(p) && !host.shouldShowRequestPermissionRationale(p)) {
            Readiness.appDetails(ctx)      // отказано насовсем: только в карточке приложения
            return
        }
        markAsked(p)
        host.requestPermissions(arrayOf(p), REQ_LOCAL_NET)
    }

    private fun stepBack() {
        if (!onBack()) host.back()
    }

    private fun requestNotifications() {
        val c = ctx
        val p = Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 33 && firstAsk(p)) {
            markAsked(p)
            host.requestPermissions(arrayOf(p), 1)
            return
        }
        // системный диалог уже был (или SDK < 33): включаем в настройках уведомлений приложения
        c.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun requestMic() {
        val c = ctx
        if (!firstAsk(Manifest.permission.RECORD_AUDIO) && !host.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            Readiness.appDetails(c)     // отказано насовсем: разрешить можно только в карточке приложения
            return
        }
        markAsked(Manifest.permission.RECORD_AUDIO)
        host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
    }

    private fun firstAsk(p: String) = !ui.isManualDone("asked_$p")

    private fun markAsked(p: String) = ui.setManualDone("asked_$p", true)

    // --- HOG CarLink: способ подключения, проверка подключения, проверка пробуждения ---

    /** 03 R4: «Как подключается машина?» - четыре карточки; от ответа хвост пути (ConnKind). */
    private fun renderConn(s: StepInfo) {
        val c = ctx
        shownDone = Readiness.isDone(c, s.id)
        renderProgress(s)
        renderTitle(s)
        val body = c.vbox(12).apply { pad(c, 0, 4, 0, 24) }
        body.addView(c.text(c.getString(s.body!!), 17f, 400, c.clr(R.color.on2)).apply { lineHeight = c.spPx(24f) })
        val picked = if (setup.connAnswered) conn else null
        for ((kind, icon, title, text) in listOf(
            Quad(ConnKind.CAR_WIFI, R.drawable.ic_wifi, R.string.conn_car_wifi_title, R.string.conn_car_wifi_body),
            Quad(ConnKind.HOTSPOT, R.drawable.ic_wifi, R.string.conn_hotspot_title, R.string.conn_hotspot_body),
            Quad(ConnKind.WIFI_DIRECT, R.drawable.ic_car, R.string.conn_wifi_direct_title, R.string.conn_wifi_direct_body),
            Quad(ConnKind.CABLE, R.drawable.ic_plug, R.string.conn_cable_title, R.string.conn_cable_body),
        )) {
            body.addView(c.modeCard(icon, c.getString(title), c.getString(text), emptyList(), picked == kind) { pickConn(kind) }, lp(MATCH, WRAP))
        }
        s.hint?.let { body.addView(c.stepHint(c.getString(it)), lp(MATCH, WRAP)) }
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))
        val nextBtn = c.primaryButton(c.getString(s.primary)).apply {
            isEnabled = picked != null
            alpha = if (picked != null) 1f else 0.45f
            setOnClickListener { if (setup.connAnswered) next("done") }
        }
        val buttons = c.vbox(4)
        buttons.addView(nextBtn)
        buttons.addView(c.linkButton(c.getString(s.skip), 48).apply { setOnClickListener { stepBack() } })
        root.addView(buttons, lp(MATCH, WRAP))
    }

    private fun pickConn(k: ConnKind) {
        val changed = !setup.connAnswered || conn != k
        setup.conn = k
        conn = k
        if (changed) {
            AppLog.i("онбординг: машина подключается ${k.key}")
            queue = buildQueue(StepId.CONN)      // хвост очереди зависит от способа
            pos = queue.indexOfFirst { it.id == StepId.CONN }.coerceAtLeast(0)
        }
        render()
    }

    /**
     * 03 R1: «Проверить подключение» - AaServerCheck (полная сессия с ByeBye, ADR 0003). Чеклист не говорит «Всё готово»,
     * пока проверка не прошла. Успех заодно подтверждает режим разработчика AA и запуск сервера ГУ (03 R2).
     */
    private fun renderTry(s: StepInfo) {
        val c = ctx
        val done = Readiness.isDone(c, s.id)
        shownDone = done
        renderProgress(s)
        renderTitle(s)
        val body = c.vbox(12).apply { pad(c, 0, 4, 0, 24) }
        body.addView(c.text(c.getString(s.body!!), 17f, 400, c.clr(R.color.on2)).apply { lineHeight = c.spPx(24f) })
        if (done && tryMsg == null) body.addView(c.doneChip(c.getString(R.string.onb_done_chip)), lp(WRAP, WRAP))
        val msg = when {
            tryBusy -> c.getString(R.string.try_checking) to R.color.on2
            tryMsg != null -> tryMsg!!
            done -> c.getString(R.string.try_ok) to R.color.ok
            else -> null
        }
        msg?.let { (t, col) -> body.addView(c.text(t, 16f, 500, c.clr(col)).apply { lineHeight = c.spPx(22f) }, lp(MATCH, WRAP)) }
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))
        val buttons = c.vbox(4)
        if (done && !tryBusy) {
            buttons.addView(c.primaryButton(c.getString(R.string.onb_next)).apply { setOnClickListener { next("done") } })
            buttons.addView(c.containerButton(c.getString(s.primary)).apply { setOnClickListener { runTry() } })
        } else {
            buttons.addView(c.primaryButton(c.getString(s.primary)).apply {
                isEnabled = !tryBusy
                alpha = if (tryBusy) 0.45f else 1f
                setOnClickListener { runTry() }
            })
            val r = setup.tryResult
            if (!tryBusy && (r == "REFUSED" || r == "HUNG")) {
                buttons.addView(c.containerButton(c.getString(R.string.try_open_aa)).apply { setOnClickListener { Actions.startServerFromUi(c) } })
            }
        }
        buttons.addView(c.linkButton(c.getString(s.skip), 48).apply { setOnClickListener { next("skip") } })
        root.addView(buttons, lp(MATCH, WRAP))
    }

    private fun runTry() {
        if (tryBusy) return
        val c = ctx
        tryBusy = true
        tryMsg = null
        AppLog.i("онбординг: проверка подключения")
        val refusal = com.yegorkapomidorka.headswap.aa.AaServerCheck.start(c) { result, detail ->
            cwHandler.post {
                tryBusy = false
                setup.tryResult = result.name
                AppLog.i("онбординг: проверка подключения -> $result")
                tryMsg = when (result) {
                    com.yegorkapomidorka.headswap.aa.ProbeResult.ALIVE -> {
                        // сервер ответил полным рукопожатием: режим разработчика AA включён и сервер ГУ запущен
                        for (id in listOf(StepId.AA_DEV, StepId.AUTOSTART)) { ui.setManualDone(id.key, true); setup.setSkipped(id.key, false) }
                        c.getString(R.string.try_ok) to R.color.ok
                    }
                    com.yegorkapomidorka.headswap.aa.ProbeResult.REFUSED -> c.getString(R.string.try_refused) to R.color.warn
                    com.yegorkapomidorka.headswap.aa.ProbeResult.HUNG -> c.getString(R.string.try_hung) to R.color.warn
                    com.yegorkapomidorka.headswap.aa.ProbeResult.ERROR -> c.getString(R.string.try_error, detail ?: "?") to R.color.warn
                }
                if (current()?.id == StepId.TRY) render()
            }
        }
        if (refusal != null) {
            tryBusy = false
            AppLog.i("онбординг: проверка подключения не запущена: $refusal")
            tryMsg = when (refusal) {
                com.yegorkapomidorka.headswap.aa.ManualServerCheck.Refusal.BRIDGE -> c.getString(R.string.try_busy_bridge) to R.color.ok
                com.yegorkapomidorka.headswap.aa.ManualServerCheck.Refusal.USB -> c.getString(R.string.try_busy_usb) to R.color.warn
                com.yegorkapomidorka.headswap.aa.ManualServerCheck.Refusal.RUNNING -> c.getString(R.string.try_busy_running) to R.color.on2
            }
        }
        render()
    }

    /**
     * 01 R5 / 03 R6 м2: проверка пробуждения. «Начать» запоминает время; по возвращении на экран смотрим, появлялась ли
     * машина после этого (CarTrigger.near -> SetupPrefs.noteCarNear) и поднялась ли служба. Ниже - список этого телефона.
     */
    private fun renderWake(s: StepInfo) {
        val c = ctx
        val armed = setup.wakeArmedAt
        val near = setup.lastNearAt
        val seen = armed > 0L && near >= armed
        val ok = seen && setup.lastNearStarted
        if (seen && ok != setup.wakeOk) setup.setWakeResult(ok)
        if (seen && !wakeLogged) {
            wakeLogged = true
            AppLog.i("онбординг: проверка пробуждения: машина ${setup.lastNearSource} через ${(near - armed) / 1000} с, служба ${if (ok) "поднялась" else "не поднялась"}")
        }
        val done = Readiness.isDone(c, s.id)
        shownDone = done
        renderProgress(s)
        renderTitle(s)
        val body = c.vbox(10).apply { pad(c, 0, 4, 0, 36) }
        if (done) body.addView(c.doneChip(c.getString(R.string.onb_done_chip)), lp(WRAP, WRAP))
        body.addView(c.numberedList(s.listItems(c)), lp(MATCH, WRAP))
        val status = when {
            armed == 0L -> null
            ok -> c.getString(R.string.wake_ok) to R.color.ok
            seen -> c.getString(R.string.wake_blocked) to R.color.warn
            // за 3 минуты машина так и не появилась: процесс могли убить, и приёмник Bluetooth не сработал
            System.currentTimeMillis() - armed > WAKE_NONE_MS -> c.getString(R.string.wake_none) to R.color.warn
            else -> c.getString(R.string.wake_waiting) to R.color.on2
        }
        status?.let { (t, col) -> body.addView(c.text(t, 16f, 500, c.clr(col)).apply { lineHeight = c.spPx(22f) }, lp(MATCH, WRAP)) }
        s.hint?.let { body.addView(c.stepHint(c.getString(it)), lp(MATCH, WRAP)) }
        // قائمة الفنّي لهذا الهاتف (01 R5 م1): خطوات البطارية والتشغيل لهذه الشركة
        body.addView(c.text(c.getString(R.string.wake_vendor_title), 16f, 600), lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        val vendor = if (Readiness.needsVendorBackground()) Readiness.info(StepId.BACKGROUND).listItems(c) else listOf(c.getString(R.string.wake_vendor_generic))
        body.addView(c.numberedList(vendor), lp(MATCH, WRAP))
        body.addView(c.outlineButton(c.getString(if (Readiness.batteryOk(c)) when {
            Readiness.isHonor() -> R.string.step_background_extra_honor
            Readiness.isSamsung() -> R.string.step_background_extra_samsung
            else -> R.string.step_background_extra
        } else R.string.step_background_primary), heightDp = 52, sp = 15f).apply {
            setOnClickListener { if (!Readiness.batteryOk(c)) Readiness.requestIgnoreBattery(c) else Readiness.openVendorBackground(c) }
        }, lp(MATCH, c.dp(52)))
        root.addView(fadingScroll(body), lp(MATCH, 0, 1f))
        val buttons = c.vbox(4)
        if (done) buttons.addView(c.primaryButton(c.getString(R.string.onb_next)).apply { setOnClickListener { next("done") } })
        val start = if (done) c.containerButton(c.getString(s.primary)) else c.primaryButton(c.getString(s.primary))
        buttons.addView(start.apply {
            setOnClickListener {
                setup.wakeArmedAt = System.currentTimeMillis()
                setup.setWakeResult(false)
                wakeLogged = false
                AppLog.i("онбординг: проверка пробуждения начата")
                render()
            }
        })
        buttons.addView(c.linkButton(c.getString(s.skip), 48).apply { setOnClickListener { next("skip") } })
        root.addView(buttons, lp(MATCH, WRAP))
    }

    private var wakeLogged = false

    private data class Quad(val kind: ConnKind, val icon: Int, val title: Int, val text: Int)

    /** 03 R11 / 03 R6: сводка онбординга или отчёт установки - текст, которым человек делится сам. */
    private fun shareSummary() {
        val c = ctx
        val steps = checklistSteps().map { st ->
            st.id to OnboardingLog.status(Readiness.isDone(c, st.id), Readiness.auto(c, st.id), setup.isSkipped(st.id.key))
        }
        val ver = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
        val wake = if (install) when {
            setup.wakeArmedAt == 0L -> "not-run"
            setup.wakeOk -> "ok"
            setup.lastNearAt >= setup.wakeArmedAt -> "blocked"
            else -> "no-car"
        } else null
        val text = OnboardingLog.summary(
            c.getString(if (install) R.string.onb_install_title else R.string.onb_summary_title),
            ver, OnboardingLog.phone(), chosen.key, conn, steps, setup.tryResult, wake,
        )
        AppLog.i("онбординг: ${if (install) "отчёт установки" else "сводка"} - отправка пользователем")
        try {
            c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            AppLog.e("онбординг: не открыть «Поделиться»", e)
        }
    }

    // --- чеклист ---

    private fun renderChecklist() {
        val c = ctx
        root.pad(c, 20, 20, 20, 24)
        val top = c.hbox().apply {
            addView(c.text(c.getString(R.string.onb_checklist_title), 14f, 600, c.clr(R.color.on2)), lp(0, WRAP, 1f))
        }
        root.addView(top, c.lpDp(MATCH, 48))

        val list = c.vbox(12).apply { pad(c, 0, 8, 0, 8) }
        val steps = checklistSteps()
        val doneCount = steps.count { Readiness.isDone(c, it.id) }
        val heading = if (doneCount == steps.size) c.getString(R.string.onb_all_ready) else c.getString(R.string.onb_ready_count, doneCount, steps.size)
        list.addView(c.text(heading, 28f, 600).apply {
            letterSpacing = -0.01f
            lineHeight = c.spPx(34f)
        })
        list.addView(c.text(c.getString(R.string.onb_checklist_hint), 17f, 400, c.clr(R.color.on2)).apply { lineHeight = c.spPx(24f) })
        val card = c.card(24).apply { pad(c, 0, 6, 0, 6) }
        // HOG CarLink (03 R13): строка не ниже 60 dp, но растёт с крупным шрифтом
        for (s in steps) card.addView(checkRow(s).apply { minimumHeight = c.dp(60) }, lp(MATCH, WRAP))
        list.addView(card, lp(MATCH, WRAP).margins(c, 0, 8, 0, 0))
        // HOG CarLink (03 R11 / 03 R6): сводка или отчёт установки - отправляет человек сам
        list.addView(c.outlineButton(c.getString(if (install) R.string.onb_share_install else R.string.onb_share_summary), heightDp = 52, sp = 15f).apply {
            setOnClickListener { shareSummary() }
        }, lp(MATCH, c.dp(52)).margins(c, 0, 8, 0, 0))
        root.addView(fadingScroll(list), lp(MATCH, 0, 1f))

        root.addView(c.primaryButton(c.getString(R.string.onb_done)).apply {
            setOnClickListener {
                ui.onboardingDone = true
                host.back()
            }
        })
    }

    private fun checkRow(s: StepInfo): View {
        val c = ctx
        val done = Readiness.isDone(c, s.id)
        // HOG CarLink (03 R2): пропущенный шаг Android Auto - предупреждение, как невыключенный
        val skipped = !done && setup.isSkipped(s.id.key)
        val auto = if (skipped) false else Readiness.auto(c, s.id)
        val statusText: String
        val statusColor: Int
        when {
            done -> { statusText = c.getString(if (auto == null) R.string.onb_status_marked else R.string.onb_status_ready); statusColor = R.color.ok }
            skipped -> { statusText = c.getString(R.string.onb_status_skipped); statusColor = R.color.warn }
            auto == null -> { statusText = c.getString(R.string.onb_status_unmarked); statusColor = R.color.on2 }
            else -> { statusText = c.getString(R.string.onb_status_off); statusColor = R.color.warn }
        }
        return c.hbox(14).apply {
            pad(c, 20, 8, 16, 8)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener {
                single = s
                checklist = false
                render()
            }
            val mark = FrameLayout(c)
            when {
                done -> {
                    mark.background = c.oval(c.clr(R.color.ok))
                    mark.addView(c.icon(R.drawable.ic_check, 16, c.clr(R.color.onok)), FrameLayout.LayoutParams(c.dp(16), c.dp(16), Gravity.CENTER))
                }
                auto == null -> mark.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(0)
                    setStroke(c.dp(2), c.clr(R.color.line))
                }
                else -> {
                    mark.background = c.oval(c.clr(R.color.warn))
                    mark.addView(c.text("!", 16f, 700, c.clr(R.color.warnc)).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
                }
            }
            addView(mark, lp(c.dp(28), c.dp(28)))
            addView(c.vbox(1).apply {
                addView(c.text(c.getString(s.short), 16f, 500))
                addView(c.text(statusText, 13f, 500, c.clr(statusColor)))
            }, lp(0, WRAP, 1f))
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
        }
    }

    private companion object {
        /** HOG CarLink: шаги без схемы-иллюстрации (свой экран или только список). */
        val NO_MOCK = setOf(StepId.LOCAL_NET, StepId.CONN, StepId.TRY, StepId.WAKE)
        /** HOG CarLink (03 R5): ACCESS_LOCAL_NETWORK из онбординга (37 - запуск беспровода из Настроек, 45 - место для намаза). */
        const val REQ_LOCAL_NET = 46
        /** HOG CarLink: столько ждём появления машины в проверке пробуждения, потом «машина не появилась». */
        const val WAKE_NONE_MS = 3 * 60_000L
        /** Тот же код, что в настройках: BLUETOOTH_CONNECT перед выбором машины (38 занят диалогом CDM). */
        const val REQ_CAR_BT = 39
        const val REQ_WIFI_SCAN = 43      // 40 - READ_PHONE_STATE, 41 - карточка «Телефон», 42 - активация (апстрим 4.0)
        const val REQ_QR_SCAN = 44
        const val QR_SHOW_CHARS = 60
        const val CW_CHECK_TIMEOUT_MS = 60_000L
        const val CW_CHECK_HOLD_MS = 5_000L
    }
}

/** HOG CarLink (03 R13): межстрочный интервал в sp - растёт вместе с размером шрифта в системе. */
fun android.content.Context.spPx(v: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics).toInt()

/** HOG CarLink (03 R14): QR не Wi-Fi - это ссылка на загрузку (CarLife показывает её на экране машины)? Чистая логика. */
object WifiQrHint {
    fun isDownloadLink(text: String): Boolean {
        val t = text.trim().lowercase()
        return t.startsWith("http://") || t.startsWith("https://") || t.startsWith("market://") || t.startsWith("www.")
    }
}
