package com.yegorkapomidorka.headswap.launcher

import android.app.ActivityOptions
import android.content.Intent
import android.view.Display
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.dex.DexState

/** Действия кнопок лаунчера в одном месте: переходы между экранами, запуск приложений, назад. */
object LauncherActions {
    private val model get() = LauncherModel

    /** Логотип на рейке: на главном - «Все приложения», на любом другом экране (и в открытом приложении) - домой. */
    fun logo() { if (model.area == Area.Home) model.go(Area.AllApps) else userHome() }

    /** Домой по кнопке водителя: открытое приложение остаётся в плашке-приложении (ADR 0090). */
    fun userHome() { if (model.foreign == null) model.keepLastApp(); home() }

    /** Домой, единственная точка возврата на главный экран. */
    fun home() { if (model.foreign != null) ForeignActions.home() else model.home() }
    fun openPicker() { model.pickerForLayers = false; model.go(Area.Picker) }
    /** «+» в «Слоях» (настройки «Экран»): тот же выбор приложения, выбранное уходит в слои, Назад - в настройки. */
    fun openLayerPicker() { model.pickerForLayers = true; model.go(Area.Picker) }
    fun addLayer(l: Layer) {
        model.addLayer(l)
        model.pickerForLayers = false
        model.back()
    }
    /** Шестерёнка на рейке: настройки; повторное нажатие - назад. */
    fun openSettings() {
        if (model.area == Area.Settings) { model.back(); return }
        model.settingsPage = SettingsPage.LOOK
        model.aboutLicense = null
        model.go(Area.Settings)
    }
    /** Тап по карточке «Телефон»: экран «Вызовы»; пропущенные считаются просмотренными. */
    fun openCalls() {
        model.markMissedSeen()
        model.go(Area.Calls)
    }

    /** «Перезвонить» / «Позвонить»: звонок на номер, счётчик пропущенных сбрасывается. */
    fun callBack(number: String) {
        if (!model.launchDebounce.allow(model.now())) return
        model.markMissedSeen()
        PhoneController.dial(model.context, number)
    }
    fun cycleCardView() { model.nextCardView() }
    fun swapTiles() { model.swapTiles() }
    /** HOG (ADR 0080): кнопка «بجانب الخريطة» окна мусхафа - две плашки и на главный. */
    fun mushafBesideMap() { model.mushafBesideMap(); home() }

    /** HOG (ADR 0083): кнопка рейки на экране приложения. Только в своём лаунчере и не для мусхафа (у него своя кнопка). */
    fun besideMapAvailable(ref: AppRef): Boolean =
        runCatching { model.foreign == null && !isMushaf(ref) && model.canTile(ref.pkg) }.getOrDefault(false)

    fun appBesideMap(ref: AppRef) {
        if (model.appBesideMap(ref.pkg)) home()
    }
    /** Мусхаф открыт окном на весь экран справа от рейки (а не плашкой рядом с картой). */
    fun mushafFullWindow(): Boolean = runCatching { model.foreign == null && (model.area as? Area.App)?.let { isMushaf(it.ref) } == true }.getOrDefault(false)

    /** «Развернуть» плашку-приложение: то же окно на весь экран (ключ тот же - только смена размера, без перезапуска). */
    fun openTileApp() { model.tileAppKey?.let { AppRef.parse(it) }?.let { openApp(it) } }

    /** Карточка «Телефон» без доступа: окно Headswap на экране телефона с запросом разрешений карточки. */
    fun openPhoneRequest() {
        if (!model.launchDebounce.allow(model.now())) return
        val ctx = model.context
        val intent = Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_CMD, "phone_card_perm")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        runCatching { ctx.startActivity(intent, opts.toBundle()) }
            .onSuccess { AppLog.i("LAUNCHER запрос разрешений карточки «Телефон» открыт на телефоне", false) }
            .onFailure { AppLog.i("LAUNCHER запрос разрешений на телефоне: ${it.javaClass.simpleName}: ${it.message}", false) }
    }

    /** Выбор в Picker: приложение уходит в нижний ряд главного, туда же и возвращаемся. */
    fun addApp(ref: AppRef) {
        model.addApp(ref)
        home()
    }

    fun confirmRemove() {
        model.confirmRemove?.let { model.removeApp(it) }
        model.confirmRemove = null
    }

    /** Антидребезг 400 мс и блокировка повторного тапа, пока приложение стартует (до 8 с). */
    fun openApp(ref: AppRef) {
        val now = model.now()
        if (!model.launchDebounce.allow(now) || model.launchLock.isLocked(now)) return
        // навигатор уже живёт в своём окне: приложение из списка с тем же пакетом разворачивает его
        if (ref.pkg == model.navigatorPkg) { openNavigatorWindow(); return }
        // тап по уже открытому приложению: экран не меняется, поэтому проверку задачи запускаем руками
        if (model.area == Area.App(ref)) { EmbedHost.refresh(EmbedHost.app); return }
        if (mushafBlocked(ref)) return
        model.launchLock.begin(ref.key, now)
        model.starting = model.label(ref) ?: ref.pkg
        model.appKey = ref.key
        model.go(Area.App(ref))
    }


    /** Тап по телу карточки музыки: приложение плеера на весь экран справа от рейки. */
    // ---- HOG 10 R4 (ADR 0068): мусхаф закрывает навигатор - только после стоянки 15 с по GPS телефона ----
    private val mushafGate = LauncherMushafGate()
    @Volatile private var mushafGpsUntil = 0L

    internal fun isMushaf(ref: AppRef?): Boolean =
        ref != null && ref.pkg == model.context.packageName && ref.cls == com.yegorkapomidorka.headswap.desktop.DesktopAppCatalog.OWN_MUSHAF

    private fun mushafAllowed(open: Boolean): Boolean {
        // ADR 0075: решение صهيب - мусхаф при движении включён по умолчанию (QuranPrefs.mushafDriving, «للراكب»);
        // ворота 15 с стоянки - только если он сам выключил этот переключатель.
        if (com.yegorkapomidorka.headswap.prayer.QuranPrefs(model.context).mushafDriving) return true
        val now = android.os.SystemClock.elapsedRealtime()
        return mushafGate.allowed(com.yegorkapomidorka.headswap.aa.PhoneSpeed.kmh, com.yegorkapomidorka.headswap.aa.PhoneSpeed.atMs, now, open)
    }

    /** Отказ на ходу: открыть его сами, как только простоим 15 с (пока греется GPS). */
    @Volatile private var mushafPending: AppRef? = null
    /** Какой экран был при отказе: сменился - пользователь выбрал другое, отложенное открытие снимаем (F2). */
    private var mushafPendingScreen = ""
    private var mushafShown = false

    private fun screenKey(): String = "${model.foreign?.key}|${model.area}|${model.appKey}"

    /** Мусхаф просили открыть на ходу или без скорости: не открываем, «المصحف يظهر عند التوقف», греем GPS, откроем сами. */
    internal fun mushafBlocked(ref: AppRef): Boolean {
        if (!isMushaf(ref)) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (mushafAllowed(open = false)) {
            AppLog.i("LAUNCHER мусхаф открыт окном: стоянка ${mushafGate.stoppedSec(now)} с (GPS телефона)", false)
            mushafPending = null
            return false
        }
        val kmh = com.yegorkapomidorka.headswap.aa.PhoneSpeed.kmh
        AppLog.i("LAUNCHER мусхаф не открыт: ${if (kmh < 0) "нет скорости" else "скорость ${"%.0f".format(kmh)} км/ч, стоянка ${mushafGate.stoppedSec(now)} с"}", false)
        model.showNotice(model.context.getString(com.yegorkapomidorka.headswap.R.string.l_mushaf_when_stopped))
        mushafGpsUntil = now + LauncherMushafGate.GPS_WARM_MS
        mushafPending = ref
        mushafPendingScreen = screenKey()
        updateMushafGps(now, need = true)
        return true
    }

    /**
     * Раз в секунду (LauncherRoot), всегда: ворота считают стоянку непрерывно (обзор G9 M1). Мусхаф окном закрывается,
     * если поехали или пропала скорость; мусхаф плашкой «Слоёв» уступает навигатору через [LauncherModel.mushafOk] (M2).
     */
    fun mushafWatch() {
        val now = android.os.SystemClock.elapsedRealtime()
        val area = model.area
        val window = MushafWatchLogic.window(model.foreign != null, area is Area.App && isMushaf(area.ref), isMushaf(model.appKey?.let(AppRef::parse)))
        val tile = model.foreign == null && area == Area.Home && model.mushafTileWanted
        val open = window || tile && model.mushafOk
        val ok = mushafAllowed(open)
        if (model.mushafOk != ok) {
            model.mushafOk = ok
            if (tile) AppLog.i("LAUNCHER мусхаф плашкой: ${if (ok) "показан после стоянки" else "уступил навигатору (едем или нет скорости)"}", false)
        }
        if (window && !ok) {
            val kmh = com.yegorkapomidorka.headswap.aa.PhoneSpeed.kmh
            AppLog.i("LAUNCHER мусхаф закрыт: ${if (kmh < 0) "нет скорости" else "поехали, ${"%.0f".format(kmh)} км/ч"}", false)
            model.showNotice(model.context.getString(com.yegorkapomidorka.headswap.R.string.l_mushaf_when_stopped))
            home()
        }
        val shownNow = window && ok || tile && ok
        if (mushafShown && !shownNow) mushafGate.reset()
        mushafShown = shownNow
        val pending = mushafPending
        if (pending != null) {
            if (window) mushafPending = null // открыт - снимаем только теперь
            else if (!MushafWatchLogic.pendingAlive(mushafPendingScreen, screenKey(), now, mushafGpsUntil)) {
                mushafPending = null
                AppLog.i("LAUNCHER мусхаф: отложенное открытие снято (выбрали другое или вышел срок)", false)
            } else if (ok) {
                AppLog.i("LAUNCHER мусхаф: простояли 15 с - открываю отложенный", false)
                // в режиме чужого лаунчера - его путём («Недавние»), иначе area останется App (B1)
                if (model.foreign != null) ForeignActions.openRecent(pending) else openApp(pending)
                mushafPendingScreen = screenKey() // запуск сменил экран; не открылся (debounce) - повторим
            }
        }
        if (mushafPending == null) mushafGpsUntil = 0L
        updateMushafGps(now, need = MushafWatchLogic.gpsNeeded(window, tile, mushafPending != null))
    }

    /** GPS для ворот: просьба лаунчера, отдельная от моста AA ([com.yegorkapomidorka.headswap.aa.PhoneSpeed.want]). */
    private fun updateMushafGps(@Suppress("UNUSED_PARAMETER") now: Long, need: Boolean) {
        if (need) com.yegorkapomidorka.headswap.aa.PhoneSpeed.start(model.context)
        com.yegorkapomidorka.headswap.aa.PhoneSpeed.want(com.yegorkapomidorka.headswap.aa.GpsClaims.LAUNCHER, need)
    }

    fun openMusicApp() {
        val pkg = MusicController.state.pkg ?: model.musicPlayer ?: return
        val entry = model.catalog.firstOrNull { it.packageName == pkg } ?: return
        openApp(AppRef(entry.packageName, entry.className))
    }

    fun openPlayers() { model.go(Area.Players) }

    /** «Яндекс — с Алисой», потом «Яндекс Старт» (старое имя пакета): тот же порядок, что в [com.yegorkapomidorka.headswap.dex.PhoneAssistant]. */
    private val ALICE_PACKAGES = listOf("com.yandex.searchapp", "ru.yandex.searchplugin")
    private const val ALICE_CLASS = "ru.yandex.searchplugin.AssistantActivityAlias"

    private fun installed(pkg: String) = runCatching { model.context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess

    /**
     * Помощник кнопки голоса: Яндекс с Алисой; нет его - Gemini из Google app (только голосом, ADR 0035).
     * HOG: ни того ни другого - тоже Gemini, Алису без Яндекса не показываем (ADR 0067).
     */
    internal fun gemini(): Boolean = AssistantPick.gemini(aliceInstalled())

    /** Яндекс с Алисой стоит на телефоне: только тогда видны Алиса и её настройки (ADR 0067). */
    internal fun aliceInstalled(): Boolean = ALICE_PACKAGES.any(::installed)

    /** Ключ «пакет/класс» помощника для дочернего окна. */
    internal fun aliceKey(): String {
        if (gemini()) return com.yegorkapomidorka.headswap.dex.EmbeddedDisplayPolicy.run { "$GEMINI_PACKAGE/$GEMINI_CLASS" }
        val pkg = ALICE_PACKAGES.firstOrNull(::installed) ?: ALICE_PACKAGES[0]
        return "$pkg/$ALICE_CLASS"
    }

    /** Кнопка голоса: панель Алисы слева за рейкой; повторное нажатие закрывает. Главный поток. */
    fun toggleAssistant() {
        if (VOICE_ONLY) { voiceOnly(); return }
        if (model.assistantOpen) closeAssistant("повторная кнопка голоса") else openAssistant()
    }

    /** «Алиса только голосом» (ADR 0034): скрытый дисплей и плашка вместо панели слева. Gemini - всегда голосом. */
    private val VOICE_ONLY get() = model.aliceVoiceOnly || gemini()

    /**
     * Алиса на скрытом дочернем дисплее: он ALWAYS_UNLOCKED, и Яндекс, которого сессия помощника перезапускает полным
     * приложением, не упирается в блокировку телефона (на экране телефона упирался, стенд 07.11). Слой за экраном,
     * на ГУ ничего не видно; голос идёт захватом звука.
     * Повторное нажатие - панель заново: задачи Яндекса закрываем и запускаем как в первый раз. ASSIST поверх живой задачи
     * утаскивал её (singleTask) на заблокированный экран телефона, прослушивание сбрасывалось, а перенос обратно
     * посреди перехода MIUI оставлял на телефоне призрак окна, глотавший жесты (стенд 07.11).
     */
    private fun voiceOnly() {
        if (model.assistantOpen) {
            AppLog.i("ASSIST скрытая Алиса: повторное нажатие, панель заново", false)
            // closeAssistant чистит дисплей в потоке, потом видит, что панель снова открыта, и перезапускает слот
            closeAssistant("скрытая Алиса: повторное нажатие")
        }
        model.assistantHidden = true
        openAssistant()
        val gemini = gemini()
        AliceVoice.start(model.context, gemini)
        if (gemini) {
            // Gemini отвечает только при включённом экране телефона и только штатной сессии помощника: запуск
            // интентом на скрытом дисплее он блокирует («Main display is OFF», «Interaction blocked», стенд 07.11)
            geminiAt = android.os.SystemClock.uptimeMillis()
            val ctx = model.context.applicationContext
            Thread({
                val assist = com.yegorkapomidorka.headswap.dex.PhoneAssistant
                assist.closePhonePackage(ctx, "com.google.android.apps.maps")
                assist.closePhonePackage(ctx, assist.YOUTUBE_MUSIC)
            }, "assist-maps").start()
            val inject = com.yegorkapomidorka.headswap.dex.DesktopKeys.injectKey
            AppLog.i("ASSIST Gemini: клавиша помощника${if (inject == null) " - нет шлюза ввода" else ""}", false)
            inject?.invoke(android.view.KeyEvent.KEYCODE_VOICE_ASSIST)
        }
        val main = hiddenHandler
        main.removeCallbacks(hiddenClose)
        main.postDelayed(hiddenClose, HIDDEN_MS)
        // значок голоса на ГУ - на время вопроса, не на всё время жизни дисплея
        main.postDelayed({ if (model.assistantHidden) com.yegorkapomidorka.headswap.dex.DesktopKeys.voiceStatus?.invoke(false) }, 10_000L)
    }

    /** Скрытая Алиса держит дисплей столько после последнего нажатия, потом отпускает. */
    private const val HIDDEN_MS = 120_000L
    /** Один Handler: removeCallbacks снимает только свои сообщения, с новым Handler таймер не сбрасывался (стенд 07.11). */
    private val hiddenHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hiddenClose = Runnable { closeAssistant("скрытая Алиса: время вышло") }

    /** Алиса на телефоне (кнопкой голоса или сама): её маршрут из экрана телефона - в плитку навигатора, «Поехали» жмёт водитель. */
    fun startRouteCatcher(ctx: android.content.Context) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        com.yegorkapomidorka.headswap.dex.PhoneAssistant.watchPhone(ctx, com.yegorkapomidorka.headswap.carapp.RouteIntent::geoFor,
            onRoute = { t, geo -> main.post { if (VOICE_ONLY) routeFromAlice(t, geo) } },
            onMusic = { t -> main.post { musicFromGemini(t) } })
    }

    /** Когда последний раз звали Gemini: YouTube Music перехватываем только сразу после вопроса. */
    private var geminiAt = 0L
    private const val GEMINI_MUSIC_MS = 60_000L

    /**
     * Gemini на «включи музыку» открывает YouTube Music: Яндекс Музыку он не знает (стенд 07.11). Задачу закрываем,
     * её сессию ставим на паузу и играем выбранный плеер Headswap. Запрос (трек, артист) не переносим - продолжаем плеер.
     */
    private fun musicFromGemini(t: android.app.ActivityManager.RunningTaskInfo) {
        val ytm = com.yegorkapomidorka.headswap.dex.PhoneAssistant.YOUTUBE_MUSIC
        // HOG (ADR 0067): только выбранный плеер; не выбран - YouTube Music не трогаем (раньше подставлялась Яндекс Музыка)
        val player = AssistantPick.geminiMusicTarget(model.musicPlayer, model.localPlayer)
        if (android.os.SystemClock.uptimeMillis() - geminiAt > GEMINI_MUSIC_MS || player == null || player == ytm) {
            AppLog.i("ASSIST YouTube Music не трогаем (Gemini не звали или плеер ${player ?: "не выбран"})", false)
            return
        }
        AppLog.i("ASSIST музыка от Gemini: YouTube Music -> $player", false)
        val ctx = model.context.applicationContext
        val taskId = t.taskId
        Thread({ com.yegorkapomidorka.headswap.dex.PhoneAssistant.removeTask(taskId) }, "assist-music").start()
        MusicController.pausePackage(ctx, ytm)
        MusicController.playPackage(ctx, player)
        // YouTube Music после закрытия задачи ещё может запустить воспроизведение: добиваем паузой
        for (ms in longArrayOf(1500L, 4000L)) hiddenHandler.postDelayed({ MusicController.pausePackage(ctx, ytm) }, ms)
    }

    fun openAssistant() {
        if (model.assistantOpen) return
        AppLog.i("ASSIST панель открыта, экран=${model.area}", false)
        model.assistantOpen = true
        com.yegorkapomidorka.headswap.dex.DesktopKeys.voiceStatus?.invoke(true)
    }

    /** Закрыть панель и отпустить дочерний дисплей; [why] - причина для лога. */
    fun closeAssistant(why: String) {
        if (!model.assistantOpen) return
        AppLog.i("ASSIST панель закрыта: $why", false)
        model.assistantOpen = false
        model.assistantHidden = false
        AliceVoice.stop()
        hiddenHandler.removeCallbacks(hiddenClose)
        com.yegorkapomidorka.headswap.dex.DesktopKeys.voiceStatus?.invoke(false)
        com.yegorkapomidorka.headswap.dex.PhoneAssistant.stopWatch()
        val ctx = model.context.applicationContext
        // сначала закрыть задачи панели, потом отпустить дисплей (иначе Яндекс переедет под лаунчер)
        Thread({
            com.yegorkapomidorka.headswap.dex.PhoneAssistant.clearDisplay(ctx, EmbedHost.aliceDisplayId())
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                // успели открыть снова: задачу мы только что закрыли - пусть слот перезапустит Алису
                if (!model.assistantOpen) EmbedHost.want(EmbedHost.alice, null, 0, 0) else EmbedHost.refresh(EmbedHost.alice)
            }
        }, "assist-close").start()
    }

    /**
     * Алиса открыла в своей панели другое приложение. Маршрут (Навигатор по yandexnavi://build_route_on_map) - как в AA:
     * задачу закрываем, панель тоже, навигатор на всю область и ACTION_NAVIGATE + geo: в его машинную часть. Навигатор
     * обычным окном - переносим задачу в его окно. Не маршрут - оставляем в панели. Главный поток.
     */
    internal fun assistantOpened(t: android.app.ActivityManager.RunningTaskInfo) {
        if (!model.assistantOpen) return
        val pkg = t.topActivity?.packageName ?: return
        val data = t.baseIntent.dataString
        val geo = com.yegorkapomidorka.headswap.carapp.RouteIntent.geoFor(data)
        if (geo == null && model.assistantHidden && pkg == model.navigatorPkg) {
            // «Открой навигатор» поднимает пустую задачу Навигатора; следующий build_route_on_map ушёл бы в неё же
            // (base MAIN, ловец маршрут не видит, стенд 07.11). Закрываем - маршрут создаст новую задачу.
            AppLog.i("ASSIST скрытая Алиса открыла $pkg без маршрута: задачу закрываем", false)
            val id = t.taskId
            Thread({ com.yegorkapomidorka.headswap.dex.PhoneAssistant.removeTask(id) }, "assist-navi").start()
            return
        }
        if (geo == null) { AppLog.i("ASSIST $pkg не маршрут ($data), остаётся в панели", false); return }
        routeFromAlice(t, geo)
    }

    private fun routeFromAlice(t: android.app.ActivityManager.RunningTaskInfo, geo: String) {
        val pkg = t.topActivity?.packageName ?: t.baseIntent.component?.packageName ?: return
        val navigate = android.content.Intent(com.yegorkapomidorka.headswap.carapp.RouteIntent.ACTION_NAVIGATE, android.net.Uri.parse(geo))
        val nav = model.navigatorPkg
        val car = com.yegorkapomidorka.headswap.carapp.CarAppHost.pkg?.takeIf { it == nav }
        AppLog.i("ASSIST маршрут от Алисы $geo -> ${car?.let { "машинная часть $it" } ?: "окно навигатора $nav"}", false)
        val taskId = t.taskId
        val ctx = model.context.applicationContext
        Thread({
            val assist = com.yegorkapomidorka.headswap.dex.PhoneAssistant
            assist.removeTask(taskId)
            // навигатор окном (Google Карты): маршрут его же intent'ом в его окно
            if (car == null && nav != null) assist.openRoute(ctx, nav, geo, EmbedHost.navDisplayId())
            // окном тот же пакет - его задачу не трогаем, иначе закроем само окно
            if (car != null || nav != pkg) assist.closePhoneTasks(ctx, pkg)
        }, "assist-route").start()
        closeAssistant("маршрут -> навигатор")
        if (VOICE_ONLY) AliceVoice.route()
        if (model.navigatorPkg != null && model.area != Area.Navigator) model.go(Area.Navigator)
        if (car != null) com.yegorkapomidorka.headswap.carapp.CarAppHost.newIntent(navigate)
    }

    /** Кнопка MEDIA ГУ: плеер на весь экран; плеер не выбран или не установлен - выбор плеера. */
    fun openMusic() {
        val pkg = MusicController.state.pkg ?: model.musicPlayer
        if (pkg == null || model.catalog.none { it.packageName == pkg }) openPlayers() else openMusicApp()
    }

    /** Старт сессии с «Включать музыку автоматически»: играет активная сессия, иначе выбранный или свой плеер. Главный поток. */
    fun autoplay() {
        val display = DexState.displayId
        if (!model.autoplay || display < 0 || display == model.autoplayedDisplay) return
        model.autoplayedDisplay = display
        val st = MusicController.state
        val pkg = model.musicPlayer ?: model.localPlayer
        AppLog.i("LAUNCHER автозапуск музыки: ${if (st.playing) "уже играет" else st.pkg ?: pkg ?: "плеера нет"}", false)
        if (st.playing) return
        if (st.hasSession) MusicController.playPause(model.context, null) else pkg?.let { MusicController.startPlayer(model.context, it) }
    }

    /** «Плеер телефона» на чипе: без выбранного приложения, играет любая активная сессия. */
    fun choosePhonePlayer() { model.chooseMusicPlayer(null) }

    /** Выбранный плеер запоминается и становится текущим: играет сразу, если у него есть сессия или MediaBrowserService. */
    fun choosePlayer(pkg: String) {
        model.chooseMusicPlayer(pkg)
        // свой плеер из списка всех плееров становится первым слотом чипа; закреплённый во втором слоте остаётся там
        if (pkg !in PlayerChip.ONLINE && pkg != model.onlinePlayer) model.chooseLocalPlayer(pkg)
        MusicController.startPlayer(model.context, pkg) // главный поток: MediaBrowser создаёт Handler, connect асинхронный
        home()
    }

    /** Блок навигации рейки и тап по карточке: навигатор на всю область справа от рейки. */
    fun openNavigator() {
        if (!model.launchDebounce.allow(model.now())) return
        if (model.navigatorPkg == null) openNavigatorChoice() else openNavigatorWindow()
    }

    /** Навигатор на всю область. Повторный тап, когда он уже развёрнут, заново проверяет его задачу (после Back она могла уйти). */
    private fun openNavigatorWindow() {
        if (model.area == Area.Navigator) EmbedHost.refresh(EmbedHost.nav) else model.go(Area.Navigator)
    }

    fun openNavigatorChoice() {
        model.settingsPage = SettingsPage.NAVIGATOR
        model.aboutLicense = null
        model.go(Area.Settings)
    }

    /**
     * Кнопка «Назад» рейки: Back в открытое окно (если приложение вышло из корня - на главный); с экрана лаунчера - на
     * предыдущий экран или главный (в «О приложении» сначала шаг внутри настроек); на главном ничего.
     */
    private var lastAppBackAt = 0L

    fun embeddedBack() {
        AppLog.i("LAUNCHER Назад на рейке: экран=${model.area}", false)
        // панель Алисы закрывается сама, Back в Яндекс не шлём
        if (model.assistantOpen && !model.assistantHidden) { closeAssistant("Назад"); return }
        when (model.area) {
            is Area.App -> {
                val now = android.os.SystemClock.uptimeMillis()
                if (EmbedHost.app.fullscreen) {
                    // HOG (ADR 0084): видео на весь экран (YouTube) - «Назад» выходит на главный, приложение в фоне. Back
                    // в YouTube снимал полноэкранный режим на миг, и окно машины (альбомное) тут же возвращало его (стенд 12-15)
                    lastAppBackAt = 0L
                    AppLog.i("LAUNCHER Назад при полноэкранном приложении: на главный", false)
                    model.keepLastApp()
                    backClosed(EmbedHost.app)
                } else if (DoubleBack.isDouble(lastAppBackAt, now)) {
                    lastAppBackAt = 0L
                    AppLog.i("LAUNCHER двойное Назад: на главный, приложение в фоне", false)
                    model.keepLastApp()
                    backClosed(EmbedHost.app)
                } else {
                    lastAppBackAt = now
                    EmbedHost.back(EmbedHost.app) { backClosed(EmbedHost.app) }
                }
            }
            Area.Navigator -> EmbedHost.back(EmbedHost.nav) { backClosed(EmbedHost.nav) }
            Area.Home -> Unit
            Area.Settings -> if (!model.settingsBack()) model.back()
            else -> model.back()
        }
    }

    /** Back вывел приложение из корня (задачи на дисплее нет): если оно ещё на экране - на главный. */
    private fun backClosed(slot: EmbedSlot) {
        val a = model.area
        val shown = (slot === EmbedHost.app && a is Area.App) || (slot === EmbedHost.nav && a == Area.Navigator)
        AppLog.i("LAUNCHER Back закрыл ${slot.name}, экран=$a${if (shown) ", возврат на главный" else ", экран уже другой"}", false)
        if (shown) { model.launchLock.finish(); model.starting = null; home() }
    }

    /** Слот сообщил, что задачи приложения больше нет (процесс убит, Back из корня, окно потеряно): слой убираем. */
    internal fun embedGone(slot: EmbedSlot) {
        if (slot === EmbedHost.alice) { closeAssistant("задача Алисы исчезла"); return }
        if (model.foreign != null) { if (slot === EmbedHost.app) ForeignActions.gone(); return }
        backClosed(slot)
    }

    /**
     * HOG (ADR 0074): кадр рабочего стола целиком чёрный: приложение открыло окно с FLAG_SECURE, Android не выводит его
     * на ГУ, а рейка под ним не видна. Back в это окно (из корня - на главный) и короткое объяснение. Полноэкранное
     * видео не трогаем: тёмная сцена ролика тоже даёт чёрный кадр. WhatsApp «Сведения о контакте» Back не принял
     * (стенд 13.12: окно в фокусе и resumed, KEYCODE_BACK и `input -d` без эффекта) - если кадр через
     * [PROTECTED_HOME_MS] всё ещё чёрный, убираем слой приложения и уходим на главный.
     */
    fun desktopBlack(black: Boolean) {
        frameBlack = black
        if (black) protectedScreen()
    }

    /** Последнее, что сообщил сторож кадра рабочего стола. Только главный поток. */
    private var frameBlack = false
    private const val PROTECTED_HOME_MS = 3_000L

    private fun protectedScreen() {
        val a = model.area
        val shown = when {
            model.foreign != null -> null
            a is Area.App && !EmbedHost.app.fullscreen -> EmbedHost.app
            a == Area.Navigator -> EmbedHost.nav
            else -> null
        }
        // Окно приложения скрыто (главный, настройки), а его защищённая активность жива: кадр чёрный и здесь (стенд
        // 13.12, 19:11). Навигатор так не трогаем: закрыть его задачу - потерять маршрут.
        val hidden = if (shown == null && model.foreign == null && a !is Area.App && EmbedHost.app.handle > 0) EmbedHost.app else null
        val slot = shown ?: hidden
        AppLog.i("LAUNCHER чёрный кадр: экран=$a" + when {
            shown != null -> ", Back в ${shown.name} и подсказка"
            hidden != null -> ", скрытое окно ${hidden.name}: закрою задачи, если не пройдёт"
            else -> ", не трогаю"
        }, false)
        if (slot == null) return
        model.showNotice(model.context.getString(com.yegorkapomidorka.headswap.R.string.l_protected_screen))
        if (shown != null) EmbedHost.back(shown) { backClosed(shown) }
        hiddenHandler.postDelayed({
            if (!frameBlack || model.area != a) return@postDelayed
            AppLog.i("LAUNCHER чёрный кадр держится: закрываем задачи ${slot.name}", false)
            // Кадр остаётся чёрным, пока защищённая активность жива, и на главном, и на экране телефона (стенд 13.12);
            // её задачу закрываем, приложение запустится заново, когда его откроют.
            EmbedHost.removeTasks(slot) {
                model.showNotice(model.context.getString(com.yegorkapomidorka.headswap.R.string.l_protected_screen))
                if (shown != null) backClosed(shown)
            }
        }, PROTECTED_HOME_MS)
    }

    /** Аппаратный Back ГУ - то же, что «Назад» на рейке (в режиме чужого лаунчера - ◀ панели). */
    fun hardwareBack() {
        AppLog.i("LAUNCHER аппаратный Back: экран=${model.area}", false)
        if (model.foreign != null) { ForeignActions.press(ForeignDesktop.NavKey.BACK); return }
        embeddedBack()
    }
}
