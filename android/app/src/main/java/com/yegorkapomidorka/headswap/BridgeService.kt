package com.yegorkapomidorka.headswap

import com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.Auto as WdaAuto
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.yegorkapomidorka.headswap.aa.AaBridgeCore
import com.yegorkapomidorka.headswap.aa.AaShadowNav
import com.yegorkapomidorka.headswap.aa.AapCerts
import com.yegorkapomidorka.headswap.aa.CertFailover
import com.yegorkapomidorka.headswap.aa.DesktopNavHints
import com.yegorkapomidorka.headswap.carapp.CarAppHost
import com.yegorkapomidorka.headswap.aa.AaConnector
import com.yegorkapomidorka.headswap.aa.AaCertsMissingException
import com.yegorkapomidorka.headswap.aa.AaCreds
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.aa.AaState
import com.yegorkapomidorka.headswap.aa.AapOptions
import com.yegorkapomidorka.headswap.aa.BridgeHost
import com.yegorkapomidorka.headswap.aa.BridgeMode
import com.yegorkapomidorka.headswap.aa.CallStateSource
import com.yegorkapomidorka.headswap.aa.CarPreset
import com.yegorkapomidorka.headswap.aa.DesktopVideoSelection
import com.yegorkapomidorka.headswap.aa.EqLive
import com.yegorkapomidorka.headswap.aa.MetaRelay
import com.yegorkapomidorka.headswap.aa.MicMode
import com.yegorkapomidorka.headswap.aa.PhoneCall
import com.yegorkapomidorka.headswap.aa.PhoneMicCapture
import com.yegorkapomidorka.headswap.aa.RefDecoder
import com.yegorkapomidorka.headswap.aa.VideoGeometry
import com.yegorkapomidorka.headswap.dex.DelegatedDesktopAccess
import com.yegorkapomidorka.headswap.dex.DelegatedDexConnector
import com.yegorkapomidorka.headswap.dex.DesktopAccess
import com.yegorkapomidorka.headswap.dex.DesktopAudioCapture
import com.yegorkapomidorka.headswap.dex.DesktopAudioState
import com.yegorkapomidorka.headswap.dex.DesktopFailure
import com.yegorkapomidorka.headswap.dex.DesktopKeys
import com.yegorkapomidorka.headswap.dex.DesktopMusicPlayback
import com.yegorkapomidorka.headswap.dex.DesktopRecoveryPolicy
import com.yegorkapomidorka.headswap.dex.DexPrefs
import com.yegorkapomidorka.headswap.dex.DexState
import com.yegorkapomidorka.headswap.dex.PhoneAssistant
import com.yegorkapomidorka.headswap.dex.UsbDetachPolicy
import com.yegorkapomidorka.headswap.link.CarTransport
import com.yegorkapomidorka.headswap.link.LinkSetupException
import com.yegorkapomidorka.headswap.link.StreamTransport
import com.yegorkapomidorka.headswap.link.Tcp6Listener
import com.yegorkapomidorka.headswap.link.TransportCaps
import com.yegorkapomidorka.headswap.link.bt.CarBtState
import com.yegorkapomidorka.headswap.link.bt.CarlifeBtProbe
import com.yegorkapomidorka.headswap.link.car.AutoOffDebounce
import com.yegorkapomidorka.headswap.link.car.AutoOffPolicy
import com.yegorkapomidorka.headswap.link.car.HuReboot
import com.yegorkapomidorka.headswap.link.car.BT_HINT_MS
import com.yegorkapomidorka.headswap.link.car.BtReconnectHint
import com.yegorkapomidorka.headswap.link.car.CAR_NET_DELAY_MS
import com.yegorkapomidorka.headswap.link.car.CAR_NET_KICK_MS
import com.yegorkapomidorka.headswap.link.car.CAR_NET_TIMEOUT_MS
import com.yegorkapomidorka.headswap.link.car.CarConnMode
import com.yegorkapomidorka.headswap.link.car.CarExitAudio
import com.yegorkapomidorka.headswap.link.car.CarMac
import com.yegorkapomidorka.headswap.link.car.CarNetEvent
import com.yegorkapomidorka.headswap.link.car.CarNetPolicy
import com.yegorkapomidorka.headswap.link.car.CarNetState
import com.yegorkapomidorka.headswap.link.car.CarNetwork
import com.yegorkapomidorka.headswap.link.car.CarProfile
import com.yegorkapomidorka.headswap.link.car.CarWifi
import com.yegorkapomidorka.headswap.link.diag.NetProbe
import com.yegorkapomidorka.headswap.link.diag.WLog
import com.yegorkapomidorka.headswap.link.wifi.HotspotBeacon
import com.yegorkapomidorka.headswap.link.wifi.WaitWake
import com.yegorkapomidorka.headswap.link.wifi.WaitBudget
import com.yegorkapomidorka.headswap.link.wifi.DailyWaitCap
import com.yegorkapomidorka.headswap.link.wifi.LanIface
import com.yegorkapomidorka.headswap.ui.HeadswapNotification
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/**
 * Foreground-сервис (connectedDevice): держит транспорт (USB-аксессуар или debug-TCP) и сессию с ГУ.
 * AA-сторона моста (BridgeHost) живёт на время сервиса, а не одной USB-сессии: обрыв USB закрывает
 * CarLife-сессию, AA остаётся живой BridgeHost.GRACE_MS и подхватывается следующей USB-сессией.
 * Всё состояние сервиса (session, host, stopRequested) трогает только главная нить.
 */
class BridgeService : Service() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    private val main = Handler(Looper.getMainLooper())
    private var session: CarLifeSession? = null
    private var carbitProbe: com.yegorkapomidorka.headswap.link.carbit.CarbitProbe? = null
    private var host: BridgeHost? = null
    private var stopRequested = false

    // --- режим Headswap Desktop (BridgeMode.DESKTOP); в режиме Android Auto всё ниже не используется ---
    /** Режим текущего/последнего AA- или desktop-хоста и сессии: снимается в startSession, не читается из prefs на лету. Только главная нить. */
    private var hostMode = BridgeMode.ANDROID_AUTO
    private var sessionMode = BridgeMode.ANDROID_AUTO
    /** В этом экземпляре сервиса была desktop-сессия: onDestroy/finish чистят её глобальное состояние, даже если режим уже сменился. */
    private var desktopUsed = false
    private var desktopAudioImpl: DesktopAudioCapture? = null
    private val desktopAudio: DesktopAudioCapture
        get() = desktopAudioImpl ?: DesktopAudioCapture(applicationContext).also { desktopAudioImpl = it }
    private var lastSessionWasUsb = false
    private var physicalUsbDetached = false
    private val desktopRecovery = DesktopRecoveryPolicy()
    private data class Recovery(val attempt: DesktopRecoveryPolicy.Attempt, val session: CarLifeSession, val owner: BridgeHost)
    private var pendingDesktopRecovery: Recovery? = null

    /** debug tcp6: слушатель ждёт 6/6 (нить debug-tcp6); Стоп его отменяет. */
    @Volatile private var pendingTcp6: Tcp6Listener? = null
    /** Идёт подъём tcp6/беспровода (от старта до 6/6 или отказа); сервис в это время не гасим. Только главная нить. */
    private var linkWaiting = false
    /** Беспровод (бета, ветка B) включён пользователем: после обрыва снова ждём машину. Пишет главная нить, читает и коннектор. */
    @Volatile private var wifiBMode = false
    /**
     * Авторежим: выбранная машина рядом по Bluetooth (ACL_CONNECTED), ожидание по Wi-Fi держим, пока она рядом.
     * Пишет главная нить, читают колбэки статуса. Зеркало в CarLifeState.carAuto для отчёта.
     */
    @Volatile private var autoMode = false
        set(v) {
            val changed = field != v
            field = v
            CarLifeState.carAuto = v
            if (changed) carStateChanged()
        }
    /** Ожидание запущено/принято авторежимом: после ухода машины его не возобновляем. Только главная нить. */
    private var autoStarted = false
    /** HOG (ADR 0085): в этом ожидании по воздуху уже была сессия с машиной; уход машины гасит и ручной запуск. Главная нить. */
    private var wifiBHadSession = false
    /** HOG (ADR 0085): отбой по BT сработал, пока шла сессия по воздуху (машина ушла, ГУ ещё держала Wi-Fi). Главная нить. */
    private var btLeftDuringSession = false
    /** HOG (ADR 0085): когда мы поставили Коран на паузу при закрытии сессии по воздуху (elapsedRealtime); 0 - не ставили. */
    private var quranPausedByCloseAt = 0L
    /** USB-сессия кончилась при машине рядом: через [USB_TO_AIR_MS] начнём ждать по воздуху. Только главная нить. */
    private var usbToAirPending = false
    private val usbToAirTick = Runnable { usbToAir() }
    private val autoOff = AutoOffDebounce(AutoOffPolicy.DEBOUNCE_MS) { SystemClock.elapsedRealtime() }
    /** HOG: срок ещё не наступил (тик пришёл раньше часов debounce) - не теряем отбой, а ждём ещё (лог 2026-11-25 11:14). */
    private val autoOffTick: Runnable = object : Runnable {
        override fun run() {
            when {
                autoOff.fire() -> onAutoOffDue()
                autoOff.pending -> main.postDelayed(this, AUTO_OFF_RECHECK_MS)
            }
        }
    }
    /** Подсказка «подключи телефон к Wi-Fi машины» уже показана (один раз на заход авторежима). */
    private var hintShown = false
    private val hintTick = Runnable { showWifiHint() }
    /**
     * HOG (ADR 0092): машина рядом по Bluetooth, а в её сеть Wi-Fi не вошли за весь запрос (90 с; 2026-12-15 - нет адреса по DHCP).
     * и уведомление говорят это прямо и дают шаг решения. Читает и нить маяка (onIfaces).
     */
    @Volatile private var carWifiDown = false
    private var carWifiDownShown = false
    /** Вход в Wi-Fi машины (WifiNetworkSpecifier); создаётся при первом запросе: без сети машины (и на USB) его нет вовсе. */
    private var carNetImpl: CarNetwork? = null
    private val carNet: CarNetwork
        get() = carNetImpl ?: CarNetwork(this) { CarLifeState.carNet = it.label }.also { carNetImpl = it }
    private val carNetBusy: Boolean
        get() = carNetImpl?.state.let { it == CarNetState.REQUESTING || it == CarNetState.AVAILABLE }
    /** Начало ожидания по Wi-Fi (авто или ручного): от него считается [CAR_NET_DELAY_MS]. Только главная нить. */
    @Volatile private var waitSince = 0L      // HOG: читает и нить маяка (улучшение №3)
    /** Когда машина последний раз была на связи (сессия USB/воздух, сеть машины); 0 = не была. Только главная нить. */
    private var carSeenAt = 0L
    /** В этом ожидании выбранная машина оказалась подключена по Bluetooth. Только главная нить. */
    private var carBtNear = false
    /** HOG CarLink: повторы запроса сети машины в этом ожидании ([CarNetPolicy.retryDelayMs]). */
    private var carNetRetries = 0
    /** HOG: сколько раз за это ожидание переключались на другую сохранённую машину (CarWifi.rotate). */
    private var carNetRotations = 0
    private var carNetInstantRetries = 0
    private var earlyFails = 0          // HOG: повторы после отказа раньше срока в авторежиме (ревью п.4)
    private var carNetKickAt = 0L
    /** HOG CarLink: когда ушёл последний запрос сети машины и звали ли уже экран «Подключаюсь» в это появление машины. */
    private var carNetRequestedAt = 0L
    private var carNetFgAsked = false
    /** 6/6 получены, сессия вот-вот стартует: запрос сети машины уже не нужен. Только главная нить. */
    private var sixReady = false
    /** Ожидание сознательно прерывается ради нового маяка в сети машины: ветка отказа в startTcp6 это не сдача. Только главная нить. */
    private var restartingForCarNet = false
    private val carNetTick = Runnable { requestCarNet() }
    /** В этом ожидании ГУ прислала TARGET_INFO по Bluetooth: Wi-Fi Direct, сеть машины не нужна. Только главная нить. */
    private var p2pThisWait = false
    /** Wi-Fi Direct-машина (TARGET_INFO в этом ожидании или в профиле): сеть машины не запрашиваем, wifi-подсказку не показываем. */
    private val wifiDirectCar: Boolean
        get() = p2pThisWait || CarProfile(this).connMode == CarConnMode.BT_CARLIFE
    /** `car-skip` уже записан в этом ожидании. Только главная нить. */
    private var carSkipLogged = false
    /** Подключений ГУ к RFCOMM `carlife` в этом ожидании и показана ли подсказка «переподключи Bluetooth». Только главная нить. */
    private var btAcceptsThisWait = 0
    private var btHintShown = false
    /** Висит уведомление «включите Wi-Fi» (Wi-Fi Direct упёрся в выключенный Wi-Fi). Только главная нить. */
    private var wifiOffShown = false
    private val btHintTick = Runnable { checkBtHint() }
    private var wakeLock: PowerManager.WakeLock? = null
    private val audioDiag = AudioDiag()
    /** Ветка A, диагностика: RFCOMM `carlife` слушаем, пока ждём машину по Wi-Fi. Колбэки с bt-нити перекидываем на главную. */
    private val btProbe by lazy {
        CarlifeBtProbe(
            this,
            onAccept = { main.post { onBtAccept() } },
            onTargetInfo = { mac -> main.post { onBtTargetInfo(mac) } },
            onP2pBusy = { main.post { onP2pBusy() } },
            onWifi = { on -> main.post { onP2pWifi(on) } },
        )
    }
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "bridge-grace").also { it.isDaemon = true } }

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbManager.ACTION_USB_ACCESSORY_DETACHED) {
                AppLog.i("USB_ACCESSORY_DETACHED")
                if (sessionMode == BridgeMode.DESKTOP) {
                    // старое сообщение не должно гасить новый аксессуар или беспроводную сессию: отсутствие проверяем по списку
                    observePhysicalUsbDetach("USB accessory detached broadcast")
                    return
                }
                // беспроводную сессию отключение USB-аксессуара не касается
                session?.takeIf { it.transportKind == TransportCaps.USB_AOA.kind }?.close("аксессуар отключён (broadcast)")
            }
        }
    }

    /** HOG CarLink: канал прошивки ГУ из STATISTIC_INFO текущей сессии (приходит раньше HU_INFO). */
    @Volatile private var lastHuChannel: String? = null
    /** Режим DESKTOP: USB остановлен физически; 8-секундный grace рабочего стола и активация остаются. */
    private fun observePhysicalUsbDetach(reason: String): Boolean {
        val present = runCatching { getSystemService(UsbManager::class.java).accessoryList.orEmpty().isNotEmpty() }.getOrNull()
        if (!UsbDetachPolicy.confirmedDetached(lastSessionWasUsb, present)) return false
        if (physicalUsbDetached) return true
        physicalUsbDetached = true
        DesktopMusicPlayback.physicalDetach(this)
        cancelDesktopRecovery()
        autoMode = false
        wifiBMode = false
        autoStarted = false
        usbToAirPending = false
        main.removeCallbacks(usbToAirTick)
        getSystemService(NotificationManager::class.java).cancel(USB_TO_AIR_NOTIF_ID)
        cancelAutoOff()
        cancelHint()
        stopCarNet(CarNetEvent.STOP, "usb-detach")
        pendingTcp6?.abort()
        CarLifeState.wireless = null
        btProbe.stop("USB отключён")
        AppLog.i("DESKTOP USB отключён: рабочий стол держу 8 с, активация остаётся ($reason)", false)
        val current = session
        if (current?.transportKind == TransportCaps.USB_AOA.kind) current.close("физически отключён USB")
        else if (host == null) finish()      // grace и закрытие хоста ведёт сам BridgeHost
        return true
    }

    override fun onCreate() {
        super.onCreate()
        alive = true
        AppLog.init(this)
        com.yegorkapomidorka.headswap.support.TripRecorder.install(this)      // HOG: ملخص الرحلة
        // HOG (ADR 0071): попытка активации прошлого процесса оборвалась - не оставлять беспроводную отладку открытой
        // HOG (ADR 0071): запись в Settings - не на главном потоке
        Thread({
            runCatching { com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.sweep(this) }
        }, "wda-sweep").start()
        AaBridgeCore.localizeTexts(
            getString(R.string.banner_connecting), getString(R.string.banner_start_server),
            getString(R.string.banner_wait_frame), getString(R.string.banner_aa_lost),
        )
        AaPrefs(this).migrateTo30()        // приложение могло запуститься от USB, не открывшись (то же в MainActivity.onCreate)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel_bridge), NotificationManager.IMPORTANCE_LOW))
        registerReceiver(detachReceiver, IntentFilter(UsbManager.ACTION_USB_ACCESSORY_DETACHED), Context.RECEIVER_EXPORTED)
        audioDiag.onA2dpAdded = { checkBtMedia("A2DP подключён") }
        audioDiag.start(this)
    }

    /** HOG: подсказка про «звук мультимедиа» по Bluetooth уже показана в этой сессии. */
    private var btMediaHinted = false

    /**
     * HOG: звук машины идёт через CarLife, а телефон ещё держит A2DP («звук мультимедиа» Bluetooth). Тогда звук
     * других приложений (голосовые WhatsApp) уходит в A2DP: машина его не играет (источник CarLife), а динамик
     * телефона молчит. Отключить A2DP приложение не может - один раз за сессию подсказать, где выключить.
     */
    private fun checkBtMedia(why: String) {
        if (btMediaHinted || session == null) return
        val h = host ?: return
        if (h.isDead || !h.core.featureConfigSeen || !h.core.audioViaUsb) return
        val name = audioDiag.a2dp() ?: return
        btMediaHinted = true
        AppLog.i("AUDIO A2DP '$name' при звуке через CarLife ($why): подсказка выключить звук мультимедиа по Bluetooth", true)
        val open = PendingIntent.getActivity(
            this, 8, Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = getString(R.string.bt_media_text, name)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.bt_media_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.bt_media_open), open).build())
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(BT_MEDIA_NOTIF_ID, n)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_MIC_FG) {
            // HOG: приложение на экране - сейчас Android даст тип microphone (из фона - нет, и AA слышит тишину)
            val fromNotif = intent.getBooleanExtra(EXTRA_FROM_NOTIF, false)
            if (fromNotif) WLog.ev(WLog.LINK, "mic-fg-notif", "session" to (session != null || host != null), "waiting" to linkWaiting)
            if (!ServiceKeep.idle(session != null, host != null, linkWaiting, wifiBMode, stopRequested)) {
                startForegroundTyped(HeadswapNotification.build(this, CHANNEL, NOTIF_ID))
                if (micTyped) getSystemService(NotificationManager::class.java).cancel(MIC_NOTIF_ID)
                if (fromNotif) WLog.ev(WLog.LINK, "mic-fg-notif-result", "micTyped" to micTyped)
            } else {
                // HOG (01 R10): кнопка уведомления стартует службу через startForegroundService - без startForeground
                // за 5 с Android роняет приложение. Сессии уже нет: выйти на передний план и сразу уйти
                if (fromNotif) {
                    try {
                        startForegroundTyped(HeadswapNotification.build(this, CHANNEL, NOTIF_ID))
                    } catch (e: Exception) {
                        WLog.ev(WLog.LINK, "mic-fg-notif-fail", "err" to e.javaClass.simpleName)
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    getSystemService(NotificationManager::class.java).cancel(MIC_NOTIF_ID)
                }
                stopSelfResult(startId)
            }
            return stickiness()
        }
        if (intent?.action == ACTION_DESKTOP_HOME) {
            // команда относится только к живой desktop-сессии: опоздавший клик не должен поднимать сервис и новый рабочий стол
            val accepted = !stopRequested && session != null && host?.showDesktop() == true
            AppLog.i("DESKTOP home request accepted=$accepted", false)
            if (ServiceKeep.idle(session != null, host != null, linkWaiting, wifiBMode, stopRequested)) stopSelfResult(startId)
            return stickiness()
        }
        if (intent?.action == ACTION_LAUNCHER_DEBUG) {
            // стенд лаунчера: экран, раздел, тема и карта без тапов и без окна MainActivity поверх рабочего стола
            com.yegorkapomidorka.headswap.launcher.LauncherDebug.apply(this, intent)
            if (ServiceKeep.idle(session != null, host != null, linkWaiting, wifiBMode, stopRequested)) stopSelfResult(startId)
            return stickiness()
        }
        DexState.desktopSession = foregroundMode() == BridgeMode.DESKTOP
        // startForegroundService требует startForeground в течение 5 с, делаем сразу
        val n = HeadswapNotification.build(this, CHANNEL, NOTIF_ID)
        if (intent == null) {
            // процесс убит системой (LMK посреди сессии по воздуху, h610), Android поднял сервис по START_STICKY
            try {
                startForegroundTyped(n)
            } catch (e: Exception) {
                AppLog.e("сервис: перезапуск системой, foreground не дали", e)
                WLog.ev(WLog.TRIGGER, "sticky-fail", "err" to e.javaClass.simpleName)
                stopSelf()
                return START_NOT_STICKY
            }
            if (com.yegorkapomidorka.headswap.support.AccountGate.required(this)) {
                AppLog.i("сервис: перезапуск системой, но приложение не активировано")
                com.yegorkapomidorka.headswap.support.AccountGate.notifyNeedEmail(this)      // ADR 0091
                finish()
                return START_NOT_STICKY
            }
            // HOG: пока идёт проверка Bluetooth, wifiBMode/autoMode ещё false - stickiness() вернул бы NOT_STICKY, и второе
            // убийство процесса за поездку уже не перезапускало сервис (ревью 2026-12-03, п.1)
            return if (onStickyRestart()) START_STICKY else stickiness()
        }
        startForegroundTyped(n)
        // HOG CarLink: не активировано (вход Google / подписка продавца) - мост не поднимаем ни из какого пути запуска
        if (intent.action != ACTION_STOP && intent.action != ACTION_WIFI_B_AUTO_OFF &&
            com.yegorkapomidorka.headswap.support.AccountGate.required(this)) {
            AppLog.i("сервис: приложение не активировано, мост не запускаю (${intent.action})")
            com.yegorkapomidorka.headswap.support.AccountGate.notifyNeedEmail(this)      // ADR 0091
            if (session == null && host == null && !linkWaiting) {
                finish()
                return START_NOT_STICKY
            }
            return stickiness()
        }
        com.yegorkapomidorka.headswap.support.Licensing.refreshInBackground(this)
        command(intent)
        return stickiness()
    }

    /**
     * Беспровод или авторежим включён: после убийства процесса Android перезапустит сервис ([onStickyRestart]).
     * Сам ACL_CONNECTED не придёт - Bluetooth машины не рвался, и без этого воздух не поднимался до следующей поездки (h610).
     */
    private fun stickiness() = if ((wifiBMode || autoMode) && !stopRequested) START_STICKY else START_NOT_STICKY

    /**
     * Перезапуск после убийства процесса: состояние потеряно; выбранная машина рядом по Bluetooth - ждём её, как по
     * ACL_CONNECTED. true - ждём ответа проверки Bluetooth (сервис должен остаться sticky), false - гасимся.
     */
    private fun onStickyRestart(): Boolean {
        AppLog.i("сервис: перезапущен системой после убийства процесса")
        val mac = CarProfile(this).btMac
        if (!BuildConfig.WIRELESS_BETA || mac == null) {
            WLog.ev(WLog.TRIGGER, "sticky-restart", "resume" to false, "why" to "no-car")
            finish()
            return false
        }
        CarBtState.check(this, mac) { near ->
            WLog.ev(WLog.TRIGGER, "sticky-restart", "near" to near)
            if (session != null || wifiBMode || stopRequested) return@check      // пока проверяли, пришла команда (ACL, кабель, Стоп)
            if (near) onCarAuto() else if (host == null && !linkWaiting) finish()
        }
        // ответ мог прийти синхронно и погасить сервис (finish -> stopSelf): тогда sticky уже ни на что не влияет
        return true
    }

    private fun command(intent: Intent?) {
        if (intent?.action == ACTION_STOP) runCatching { com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.clearResume(this) }      // ревью 2, ж2
        if (intent?.action == ACTION_STOP) {
            AppLog.i("сервис: стоп по команде")
            stopRequested = true
            if (sessionMode == BridgeMode.DESKTOP) {
                DesktopMusicPlayback.cancel("explicit Stop")
                cancelDesktopRecovery()
            }
            wifiBMode = false
            autoMode = false      // до следующего ACL_CONNECTED
            autoStarted = false
            cancelAutoOff()
            cancelHint()
            stopCarNet(CarNetEvent.STOP, "stop")
            CarLifeState.wireless = null
            btProbe.stop("стоп")
            pendingTcp6?.abort()
            val s = session
            if (s != null) {
                s.close("остановлено пользователем")        // onSessionClosed увидит stopRequested: AA закрывается сразу
            } else {
                val h = host
                if (h != null) h.shutdown("стоп пользователем") else finish()
            }
            return
        }
        // автостарт по Bluetooth машины: обрабатываем до проверки session, при идущей сессии нужен только флаг
        if (intent?.action == ACTION_WIFI_B_AUTO) {
            onCarAuto()
            return
        }
        if (intent?.action == ACTION_WIFI_B_AUTO_OFF) {
            onCarAutoOff()
            return
        }
        // HOG CarLink: экран CarConnectActivity на виду - сейчас запрос сети машины пройдёт
        if (intent?.action == ACTION_CAR_NET_FG) {
            WLog.ev(WLog.LINK, "car-net-fg", "waiting" to linkWaiting)
            carNetKickAt = 0L
            kickCarNet("foreground")
            return
        }
        if (session != null) {
            AppLog.i("сервис: сессия уже идёт, повторный старт игнорирую")
            val wanted = BridgeMode.effective(AaPrefs(this).bridgeMode, Build.VERSION.SDK_INT)
            if (wanted != sessionMode) AppLog.i("сервис: режим ${sessionMode.key} -> ${wanted.key}, применится к следующему подключению (текущая сессия не прерывается)")
            return
        }

        // только debug-сборка: вместо USB-аксессуара TCP к эмулятору ГУ на ПК (adb reverse), в release port() всегда null
        val dbgPort = DebugTransport.port(intent)
        if (dbgPort != null) {
            AppLog.i("сервис: debug-транспорт, подключаюсь к 127.0.0.1:$dbgPort")
            Thread({
                val pfd = DebugTransport.connect(dbgPort)
                main.post {
                    if (pfd == null) {
                        CarLifeState.status = "debug TCP: нет соединения"
                        failStart()
                    } else if (session != null) {
                        pfd.close()
                    } else {
                        startSession(StreamTransport.fromPfd(pfd, TransportCaps.TCP_DEBUG, "TCP 127.0.0.1:$dbgPort"))
                    }
                }
            }, "debug-tcp").start()
            return
        }

        // только debug-сборка: беспроводной формат, 6 TCP-сокетов на 127.0.0.1 (adb forward), ГУ подключается сама
        if (DebugTransport.tcp6(intent)) {
            startTcp6Debug(DebugTransport.tcp6Bind(intent))
            return
        }
        // беспровод, ветка B (хотспот телефона + маяк): кнопка в настройках бета-сборки или debug-вход
        if (intent?.action == ACTION_WIFI_B || DebugTransport.wifiB(intent)) {
            if (!BuildConfig.WIRELESS_BETA && !DebugTransport.wifiB(intent)) {
                AppLog.i("сервис: беспровод в этой сборке выключен")
                failStart()
                return
            }
            if (wifiBMode && linkWaiting && !stopRequested) {
                // повторное нажатие, ожидание уже идёт: счётчики accept/TARGET_INFO не сбрасываем (иначе ложный bt-hint, h126)
                autoStarted = false
                WLog.ev(WLog.TRIGGER, "manual-mark", "why" to "waiting")
                kickCarNet("manual")      // сеть машины могли задать уже во время ожидания
                return
            }
            wifiBMode = true
            autoStarted = false      // ручной запуск: уход машины по Bluetooth его не гасит
            stopRequested = false
            beginWait()
            startWifiB()
            btProbe.start()      // после WLog.begin в startWifiB: t= в строках WL bt от начала попытки
            return
        }

        val usb = getSystemService(UsbManager::class.java)
        val acc = usb.accessoryList?.firstOrNull()
        if (acc == null) {
            AppLog.i("сервис: аксессуара нет, останавливаюсь")
            CarLifeState.setStatus("аксессуара нет", com.yegorkapomidorka.headswap.ui.StatusText.WAIT_ACCESSORY)
            failStart()
            return
        }
        if (!usb.hasPermission(acc)) {
            AppLog.i("сервис: нет разрешения на аксессуар, останавливаюсь")
            CarLifeState.setStatus("нет разрешения на аксессуар", com.yegorkapomidorka.headswap.ui.StatusText.ACC_NO_PERMISSION)
            failStart()
            return
        }
        val pfd = try {
            usb.openAccessory(acc)
        } catch (e: Exception) {
            AppLog.e("openAccessory", e)
            null
        }
        if (pfd == null) {
            AppLog.i("сервис: openAccessory вернул null")
            CarLifeState.setStatus("openAccessory: ошибка", com.yegorkapomidorka.headswap.ui.StatusText.ACC_OPEN_FAILED)
            failStart()
            return
        }
        AppLog.i("сервис: аксессуар открыт: ${MainActivity.describe(acc)}")
        if (com.yegorkapomidorka.headswap.link.carbit.CarbitProbe.isCarbit(acc.manufacturer)) {
            // HOG: ГУ Carbit (Bestune) говорит ADB, а не CarLife - пока только диагностика, сессию не начинаем
            if (carbitProbe != null) {
                pfd.close()
                return
            }
            val label = MainActivity.describe(acc)
            val probe = com.yegorkapomidorka.headswap.link.carbit.CarbitProbe(pfd, label)
            carbitProbe = probe
            CarLifeState.status = "Carbit: диагностика"
            Thread({
                probe.run()
                main.post {
                    if (carbitProbe === probe) carbitProbe = null
                    CarLifeState.status = "Carbit: диагностика окончена"
                    com.yegorkapomidorka.headswap.support.AutoReport.linkFailed(
                        this, com.yegorkapomidorka.headswap.support.AutoReport.carKey(label, TransportCaps.USB_AOA.kind),
                        "carbit: ГУ говорит ADB, не CarLife - журнал пробы")
                    failStart()
                }
            }, "carbit-probe").start()
            return
        }
        if (wifiBMode || pendingTcp6 != null) {
            // кабель побеждает воздух: ожидание машины по Wi-Fi отменяем; после USB-сессии возобновим, только если
            // машина рядом по Bluetooth и кабеля нет (usbToAir)
            AppLog.i("сервис: кабель подключён, ожидание по Wi-Fi отменяю (USB побеждает)")
            WLog.ev(WLog.LINK, "usb-wins")
            wifiBMode = false
            autoStarted = false
            cancelHint()
            stopCarNet(CarNetEvent.USB_WINS, "usb")
            CarLifeState.wireless = null
            btProbe.stop("кабель")
            pendingTcp6?.abort()
        }
        startSession(StreamTransport.fromPfd(pfd, TransportCaps.USB_AOA, MainActivity.describe(acc)))
    }

    /** debug tcp6: слушать 6 портов на loopback, ждать ГУ (pc-headunit --transport tcp6), затем обычная сессия. */
    private fun startTcp6Debug(bind: String) = startTcp6("tcp6", bind, TCP6_WAIT_MS, beacon = null, holdCpu = false)

    /**
     * Ветка B (хотспот телефона): маяк «CarlifeHost» на 7999 и ответчик 8999, 6 портов на 0.0.0.0, пускаем только
     * адреса из подсетей, куда идёт маяк. Хотспот включает человек. Пока только debug-вход (`--ez debug_wifi_b true`).
     */
    private fun startWifiB() {
        CarLifeState.wireless = waitingText("…")
        // телефон уже в сети машины (WifiNetworkSpecifier): маяк и ответчик только в ней, сокеты привязаны к этой сети
        val carIface = carNetImpl?.ifaceName
        val carNetwork = if (carIface != null) carNetImpl?.current else null
        val beacon = HotspotBeacon(
            ifaces = { LanIface.scan().let { all ->
                if (carNetwork != null) all.filter { it.name == carIface }
                else {
                    // HOG: ревью п.13 - открытая или гостевая сеть Wi-Fi (кафе, офис): маяк в неё не шлём, ГУ из неё не пускаем
                    // только при заданной сети машины: машина без неё может сама раздавать открытую сеть (ревью независимое, п.3)
                    val skip = if (CarWifi(this).isSet) com.yegorkapomidorka.headswap.link.wifi.PublicWifi.untrustedIface(this) else null
                    if (skip != null && all.any { it.name == skip } && publicLanLogged.compareAndSet(false, true))
                        WLog.ev(WLog.LINK, "public-wifi-skip", "iface" to skip)
                    // HOG (улучшение №3): сеть машины проверена - первые PREFER_CAR_NET_MS ждём её, а не дом: сессия через
                    // домашний Wi-Fi рвётся при выезде. Не пришла - как раньше, через дом
                    val cw = CarWifi(this)
                    val waited = SystemClock.elapsedRealtime() - waitSince
                    val hold = if (skip == null &&
                        !CarNetPolicy.staLanAllowed(cw.isSet, cw.proven, waited, carNetRequested = carNetBusy && !wifiDirectCar))
                        com.yegorkapomidorka.headswap.link.wifi.PublicWifi.staIface(this) else null
                    if (hold != null && all.any { it.name == hold } && preferCarLogged.compareAndSet(false, true))
                        WLog.ev(WLog.LINK, "prefer-car-net", "iface" to hold, "holdMs" to CarNetPolicy.PREFER_CAR_NET_MS)
                    if (skip == null && hold == null && preferCarLogged.get() && waited >= CarNetPolicy.PREFER_CAR_NET_MS &&
                        staOpenLogged.compareAndSet(false, true))
                        WLog.ev(WLog.LINK, "prefer-car-net-timeout", "waitedMs" to waited)
                    val drop = skip ?: hold
                    if (drop == null) all else all.filter { it.name != drop }
                }
            } },
            bindNetwork = carNetwork,
            // HOG (2026-12-18): телефон в сети машины, но ГУ может сидеть в его хотспоте - туда маяк тоже (свой сокет)
            hosted = if (carNetwork == null) ({ emptyList() }) else {
                // раз в HOSTED_CACHE_MS, а не каждый круг маяка: рефлексия и опрос сетей при удержанном процессоре (ревью)
                var at = Long.MIN_VALUE / 2
                var cached: List<LanIface> = emptyList()
                ({
                    val now = SystemClock.elapsedRealtime()
                    if (now - at >= HOSTED_CACHE_MS) {
                        at = now
                        cached = if (!com.yegorkapomidorka.headswap.link.wifi.HotspotDetect.isUp(this)) emptyList()
                        else {
                            val sta = com.yegorkapomidorka.headswap.link.wifi.HotspotDetect.staIfaces(this)
                            LanIface.scan().filter { it.name != carIface && com.yegorkapomidorka.headswap.link.wifi.HotspotDetect.apIface(it.name, sta) }
                        }
                    }
                    cached
                })
            },
            paceSince = { waitSince },      // HOG (01 R7): замедление от начала ожидания машины, а не круга
            // HOG (01 R6, ADR 0046): опыт, по умолчанию выключен - маяк ещё и на шлюз сети машины (адрес ГУ)
            directTo = if (carNetwork != null && com.yegorkapomidorka.headswap.link.wifi.BeaconExperiment.directed(this)) {
                val gw = com.yegorkapomidorka.headswap.link.wifi.BeaconExperiment.gateways(this, carNetwork)
                WLog.ev(WLog.LINK, "beacon-direct-on", "targets" to gw.size)
                ({ gw })
            } else ({ emptyList() }),
            onIfaces = { list ->
                // Wi-Fi Direct-машине хотспот не нужен, а включённый он занимает Wi-Fi Direct (h214): не просим его включить
                CarLifeState.wireless = if (list.isEmpty()) {
                    if (wifiDirectCar) waitingText("Wi-Fi Direct")
                    else if (carWifiDown) getString(R.string.wl_state_car_wifi_down)
                    else getString(R.string.wl_state_no_hotspot)
                }
                else waitingText(list.joinToString(", ") { it.name })
            },
        )
        // HOG: телефон уже в сети машины - процессор не даём усыпить, пока ждём ГУ: иначе маяк редеет (2026-12-08 23:02:
        // 41 маяк за 5 мин вместо ~160) и ГУ не подключается
        // HOG (2026-12-17): маяк и сокеты в сети машины, но ГУ может прийти через хотспот телефона (так работали прошлые
        // поездки, режим HOTSPOT) - её не отвергаем. Только свой хотспот, не чужой Wi-Fi: ревью п.13 в силе
        val hostedOk: (java.net.InetAddress) -> Boolean = if (carNetwork == null) { _ -> false } else { a ->
            // хотспот должен быть и правда включён (ревью: невидимый приложению второй STA не за хотспот)
            com.yegorkapomidorka.headswap.link.wifi.HotspotDetect.isUp(this) &&
            com.yegorkapomidorka.headswap.link.wifi.HotspotDetect.hostedPeer(
                a, LanIface.scan(), com.yegorkapomidorka.headswap.link.wifi.HotspotDetect.staIfaces(this),
            ).also { if (it) WLog.ev(WLog.LINK, "hotspot-peer", "onCarNet" to true) }
        }
        startTcp6("wifi-b", "0.0.0.0", WIFI_B_WAIT_MS, beacon, holdCpu = WaitWake.shouldHold(beacon = true, onCarNet = carNetwork != null),
            extraPeer = hostedOk)
        if (linkWaiting) WLog.ev(WLog.LINK, "car-wifi", "carWifi" to if (CarWifi(this).isSet) "set" else "unset", "bound" to (carNetwork != null))
        if (autoMode && !hintShown && linkWaiting) {
            main.removeCallbacks(hintTick)
            main.postDelayed(hintTick, AUTO_HINT_MS)
        }
        if (linkWaiting) scheduleCarNet()
    }

    /** HOG: «public-wifi-skip» в журнал один раз за ожидание. */
    private val publicLanLogged = java.util.concurrent.atomic.AtomicBoolean(false)
    /** HOG (улучшение №3): «prefer-car-net» и «…-timeout» в журнал один раз за ожидание. */
    private val preferCarLogged = java.util.concurrent.atomic.AtomicBoolean(false)
    private val staOpenLogged = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Новое ожидание по Wi-Fi (авто или ручное): сброс счётчиков и таймер подсказки про Bluetooth. */
    private fun beginWait() {
        publicLanLogged.set(false)
        preferCarLogged.set(false)
        staOpenLogged.set(false)
        notePrevWaitP2p()
        waitSince = SystemClock.elapsedRealtime()
        wifiBHadSession = false
        btLeftDuringSession = false
        netStageLogged = false
        carBtNear = false
        carNetRetries = 0
        carNetInstantRetries = 0
        carNetRotations = 0
        earlyFails = 0
        p2pThisWait = false
        carSkipLogged = false
        btAcceptsThisWait = 0
        btHintShown = false
        carWifiDown = false
        carWifiDownShown = false
        main.removeCallbacks(btHintTick)
        main.postDelayed(btHintTick, BT_HINT_MS)
    }

    private fun markCarSeen() {
        carSeenAt = SystemClock.elapsedRealtime()
    }

    private fun sinceCarMs(): Long? = if (carSeenAt == 0L) null else SystemClock.elapsedRealtime() - carSeenAt

    /**
     * Запрос сети машины: через [CAR_NET_DELAY_MS] от начала ожидания (если сеть задана), а если машина только что была
     * на связи - сразу ([CarNetPolicy.delayMs]). Wi-Fi Direct-машине не нужен.
     */
    private fun scheduleCarNet() {
        main.removeCallbacks(carNetTick)
        if (!CarWifi(this).isSet) return
        if (wifiDirectCar) {
            logCarSkip()
            // HOG: рядом ли машина - нужно, чтобы снять устаревшую метку Wi-Fi Direct (notePrevWaitP2p)
            if (!p2pThisWait) checkCarBtNear()
            return
        }
        val since = sinceCarMs()
        val proven = CarWifi(this).proven
        val delay = CarNetPolicy.delayMs(since, carBtNear, proven)
        if (delay == 0L) WLog.ev(WLog.LINK, "car-net-now", "sinceCarMs" to since, "carBt" to carBtNear, "proven" to proven)
        main.postDelayed(carNetTick, (delay - (SystemClock.elapsedRealtime() - waitSince)).coerceAtLeast(0))
        if (delay > 0L) checkCarBtNear()
    }

    /** Выбранная машина подключена по Bluetooth: она рядом, сеть машины просим сразу. Без выбранной машины не смотрим (наушники). */
    private fun checkCarBtNear() {
        val mac = CarProfile(this).btMac ?: return
        CarBtState.check(this, mac) { near ->
            if (!near || carBtNear || !wifiBMode || stopRequested || !linkWaiting || session != null) return@check
            carBtNear = true
            scheduleCarNet()
        }
    }

    private fun requestCarNet() {
        val w = CarWifi(this)
        if (w.ssid == null) return
        val ok = CarNetPolicy.shouldRequest(
            carWifiSet = w.isSet,
            autoOrManualWaiting = wifiBMode && linkWaiting && !stopRequested,
            sessionActive = session != null,
            usbActive = session?.transportKind == TransportCaps.USB_AOA.kind,
            alreadyRequesting = carNetBusy,
            waitedMs = SystemClock.elapsedRealtime() - waitSince,
            sixOfSixReady = sixReady,
            wifiDirectCar = wifiDirectCar,
            delayMs = CarNetPolicy.delayMs(sinceCarMs(), carBtNear, w.proven),
        )
        if (!ok) return
        // HOG: несколько машин - просим ту, чья сеть видна сейчас (SSID в лог не пишем). Только когда запрос и правда
        // уходит: раньше выбор шёл и при уже выданной сети машины и мог сменить «текущую» машину (ревью п.9)
        if (w.count > 1 && w.preferVisible(com.yegorkapomidorka.headswap.link.car.WifiScan.nearby(this, com.yegorkapomidorka.headswap.link.car.WifiScan.CAR_SCAN_MAX_AGE_MS).map { it.ssid }.toSet())) {
            WLog.ev(WLog.LINK, "car-wifi-switch", "why" to "visible", "saved" to w.count)
        }
        val ssid = w.ssid ?: return
        carNetRequestedAt = SystemClock.elapsedRealtime()
        WLog.ev(WLog.LINK, "car-net-ask", "car" to CarNetPolicy.carTag(ssid), "saved" to w.count, "proven" to w.proven,
            "retry" to carNetRetries, "instant" to carNetInstantRetries)
        carNet.request(ssid, w.pass, CAR_NET_TIMEOUT_MS, ::onCarNetAvailable, ::onCarNetUnavailable, ::onCarNetLost)
    }

    /**
     * HOG CarLink: ожидание уже идёт, а машина появилась по Bluetooth (или снова нажали «Ждать»): повторы заново и запрос
     * сети машины сейчас. Запрос, начатый до включения ГУ, снимаем и просим заново: его сканы почти кончились (лог 2026-10-31:
     * машина пришла в 07:47:54, старый запрос висел до 07:48:09, сеть - только в 07:48:38). ACL и CDM приходят пачкой:
     * не чаще раза в [CAR_NET_KICK_MS]. Исчерпанные повторы ([CAR_NET_RETRY_MAX]) больше не оставляют машину без сети.
     */
    private fun kickCarNet(why: String) {
        carNetRetries = 0
        carNetInstantRetries = 0
        carNetRotations = 0
        if (why != "foreground") carNetFgAsked = false
        if (!CarWifi(this).isSet || wifiDirectCar || sixReady || session != null) return
        val now = SystemClock.elapsedRealtime()
        if (now - carNetKickAt < CAR_NET_KICK_MS) return
        carNetKickAt = now
        val st = carNetImpl?.state
        if (st == CarNetState.AVAILABLE) return
        if (st == CarNetState.REQUESTING) carNetImpl?.release(why)
        WLog.ev(WLog.LINK, "car-net-kick", "why" to why, "was" to st?.label)
        scheduleCarNet()
    }

    /** Остановка ожидания (или смерть сервиса): снять отложенный запрос и, по [CarNetPolicy], сам запрос сети. */
    private fun stopCarNet(event: CarNetEvent, why: String) {
        main.removeCallbacks(carNetTick)
        restartingForCarNet = false
        if (CarNetPolicy.shouldRelease(event)) carNetImpl?.release(why)
    }

    private fun logCarSkip() {
        if (carSkipLogged) return
        carSkipLogged = true
        WLog.ev(WLog.LINK, "car-skip", "why" to "wifi-direct")
    }

    /** HOG: итог прошлого ожидания для метки Wi-Fi Direct: машина была рядом, а TARGET_INFO не пришёл - промах (ревью п.10). */
    private fun notePrevWaitP2p() {
        if (waitSince == 0L || !carBtNear || p2pThisWait) return
        val profile = CarProfile(this)
        if (profile.connMode != CarConnMode.BT_CARLIFE) return
        val misses = profile.p2pMisses + 1
        if (CarNetPolicy.forgetWifiDirect(misses)) {
            profile.connMode = CarConnMode.UNKNOWN
            profile.p2pMisses = 0
            WLog.ev(WLog.LINK, "p2p-forget", "misses" to misses)
        } else {
            profile.p2pMisses = misses
        }
    }

    /** ГУ прислала TARGET_INFO (Wi-Fi Direct): сеть машины не нужна, wifi-подсказка тоже. */
    private fun onBtTargetInfo(mac: String?) {
        if (!wifiBMode || stopRequested) return
        val profile = CarProfile(this)
        // машина выбрана и это она: запоминаем навсегда; не выбрана или чужая - только на это ожидание
        if (CarMac.same(profile.btMac, mac)) {
            profile.connMode = CarConnMode.BT_CARLIFE
            profile.p2pMisses = 0
        }
        p2pThisWait = true
        main.removeCallbacks(carNetTick)
        if (carNetBusy) {
            carNetImpl?.release("p2p")      // колбэки снимаются без вызовов: onUnavailable/onLost не придут
            releaseWaitWake("p2p")          // HOG: ушли из сети машины - процессор ради маяка больше не держим (ревью)
        }
        if (CarWifi(this).isSet) logCarSkip()
        cancelHint()
    }

    /** discoverPeers вернул BUSY: на Samsung это включённая точка доступа, просим её выключить. */
    private fun onP2pBusy() {
        if (!wifiBMode || stopRequested || !linkWaiting) return
        CarLifeState.wireless = getString(R.string.wl_state_p2p_busy)
    }

    private fun onBtAccept() {
        if (!wifiBMode || stopRequested) return
        btAcceptsThisWait++
        cancelBtHint()
    }

    private fun onCarNetAvailable(@Suppress("UNUSED_PARAMETER") network: Network) {
        markCarSeen()
        if (carWifiDown) {
            carWifiDown = false
            if (carWifiDownShown) getSystemService(NotificationManager::class.java).cancel(HINT_NOTIF_ID)
        }
        carBack()
        // HOG (ADR 0040): этап «телефон в сети ГУ» для сводки поездки - раз за ожидание (P2P - по `WL p2p joined`)
        if (!netStageLogged) {
            netStageLogged = true
            WLog.ev("trip", "stage", "name" to "net", "via" to "car-wifi")
        }
        carNetRetries = 0
        carNetInstantRetries = 0
        carNetRotations = 0
        restartForCarNet()
    }

    /** Сеть машины появилась или пропала, пока ждём: ожидание заново, чтобы маяк шёл (или перестал идти) через неё. Сессию не трогаем. */
    private fun restartForCarNet() {
        if (!wifiBMode || stopRequested || session != null || sixReady || !linkWaiting || wifiDirectCar) return
        val l = pendingTcp6
        if (l == null) {      // слушатель ещё открывается (или уже отдал результат): повторим, пока ждём
            main.postDelayed({ restartForCarNet() }, 300)
            return
        }
        restartingForCarNet = true
        WLog.ev(WLog.LINK, "rearm", "after" to "car-net")
        l.abort()
    }

    private fun onCarNetUnavailable(reason: String) {
        if (wifiDirectCar) return
        maybeAskForeground()
        // HOG: сеть текущей машины не нашлась (не мгновенный отказ из фона) - пробуем следующую сохранённую, по разу за ожидание
        val w = CarWifi(this)
        val afterMs = SystemClock.elapsedRealtime() - carNetRequestedAt
        val instant = afterMs < CAR_NET_INSTANT_MS
        WLog.ev(WLog.LINK, "car-net-miss", "kind" to CarNetPolicy.missKind(instant), "afterMs" to afterMs, "why" to reason,
            "car" to w.ssid?.let { CarNetPolicy.carTag(it) })
        if (!instant && carNetRotations < w.count - 1 && wifiBMode && linkWaiting && !stopRequested && session == null && !sixReady && w.rotate()) {
            carNetRotations++
            WLog.ev(WLog.LINK, "car-wifi-switch", "why" to "unavailable", "n" to carNetRotations, "saved" to w.count)
            main.removeCallbacks(carNetTick)
            main.postDelayed(carNetTick, 1_000L)
            return
        }
        if (wifiBMode && linkWaiting && !stopRequested && session == null && !sixReady &&
            CarNetPolicy.carWifiDown(instant, reason, carNear = autoMode || carBtNear)) {
            carWifiDown = true
            CarLifeState.wireless = getString(R.string.wl_state_car_wifi_down)
            showCarWifiDown()
        }
        val retry = CarNetPolicy.retryDelayMs(carNetRetries, reason)
        // HOG: мгновенный отказ из фона (приложение не на экране) - не настоящая попытка, не тратит запас повторов;
        // у таких свой предел [CarNetPolicy.INSTANT_RETRY_MAX], чтобы не крутиться всю поездку (ревью 2026-12-03, п.7)
        if (retry != null && wifiBMode && linkWaiting && !stopRequested && session == null && !sixReady &&
            CarNetPolicy.instantRetryLeft(instant, carNetInstantRetries)) {
            if (instant) carNetInstantRetries++ else carNetRetries++
            WLog.ev(WLog.LINK, "car-retry", "n" to carNetRetries, "instant" to carNetInstantRetries, "why" to reason)
            main.removeCallbacks(carNetTick)
            main.postDelayed(carNetTick, retry)      // ГУ могла ещё не поднять Wi-Fi
            return
        }
        if (autoMode && !hintShown) showWifiHint()      // сети машины не будет: пусть человек подключит Wi-Fi сам
    }

    /**
     * HOG CarLink: Android отклоняет WifiNetworkSpecifier сразу, если приложение не на экране (лог 2026-11-05: машина по
     * Bluetooth в 11:33, 27 мгновенных отказов, сеть - только в 11:45 после нажатия «Ждать»). Тогда раз за появление машины
     * открываем маленький экран CarConnectActivity: пока он виден, запрос проходит. Запуск из фона разрешён приложению
     * с привязкой CompanionDeviceManager (машина выбрана через CDM).
     */
    private fun maybeAskForeground() {
        val instant = SystemClock.elapsedRealtime() - carNetRequestedAt < CAR_NET_INSTANT_MS
        if (!instant || carNetFgAsked || !wifiBMode || stopRequested || session != null) return
        val me = android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }
        if (me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        carNetFgAsked = true
        WLog.ev(WLog.LINK, "car-net-fg-ask", "importance" to me.importance)
        try {
            startActivity(Intent(this, com.yegorkapomidorka.headswap.ui.CarConnectActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) {
            WLog.ev(WLog.LINK, "car-net-fg-fail", "err" to e.javaClass.simpleName)
        }
    }

    private fun onCarNetLost() {
        markCarSeen()
        carNetLostAt = SystemClock.elapsedRealtime()      // HOG (01 R3): недавняя потеря сети машины откладывает отбой
        checkHuReboot()
        if (!wifiBMode || stopRequested || session != null) return
        restartForCarNet()
        scheduleCarNet()
    }

    /** Статус ожидания; в авторежиме с пометкой, что машина рядом по Bluetooth. */
    private fun waitingText(ifaces: String) = getString(if (autoMode) R.string.wl_state_auto else R.string.wl_state_waiting, ifaces)

    /** ACL_CONNECTED выбранной машины: ждать по Wi-Fi, пока она рядом. Идущую сессию (USB или воздух) не трогаем. */
    private fun onCarAuto() {
        carBack()
        if (!BuildConfig.WIRELESS_BETA) {
            AppLog.i("сервис: беспровод в этой сборке выключен")
            failStart()
            return
        }
        cancelAutoOff()
        autoMode = true
        autoStarted = true
        btLeftDuringSession = false
        if (session != null) {
            WLog.ev(WLog.TRIGGER, "auto-mark", "why" to "session", "kind" to session?.transportKind)
            return
        }
        if (wifiBMode && linkWaiting) {
            // всплеск ACL: ожидание уже идёт. Без RFCOMM и группы перезапускаем пробник - ГУ открывает SPP на свежих слушателях (h211)
            val restart = btProbe.idle()
            WLog.ev(WLog.TRIGGER, "auto-mark", "why" to "waiting", "btRestart" to restart)
            if (restart) btProbe.restart("ACL вернулся")
            kickCarNet("car-near")      // HOG CarLink: сеть машины могли задать уже во время ожидания
            return
        }
        hintShown = false
        wifiBMode = true
        stopRequested = false
        beginWait()
        startWifiB()
        btProbe.start()
        WLog.ev(WLog.TRIGGER, "auto-start")
    }

    /** ACL_DISCONNECTED выбранной машины: гасим не сразу (всплески ACL у ГУ), а через [AutoOffPolicy.debounceMs]. */
    private fun onCarAutoOff() {
        if (session == null && host == null && !linkWaiting && !wifiBMode) {
            // сервис поднят с нуля только ради отбоя (процесс убит, ресивер дошёл до пустого сервиса): гасить нечего
            autoMode = false
            finish()
            return
        }
        btGoneAt = SystemClock.elapsedRealtime()
        checkHuReboot()
        // HOG (01 R3, ADR 0044): пока ждём ГУ без сессии, BT мигает вместе с радио ГУ - отбой дольше
        val ms = AutoOffPolicy.debounceMs(waiting = session == null && wifiBMode && AutoOffPolicy.stopsWait(autoStarted, wifiBHadSession))
        autoOffDeferSince = 0L
        autoOff.arm(ms)
        main.removeCallbacks(autoOffTick)
        main.postDelayed(autoOffTick, ms)
        holdAutoOffWake(ms)
        WLog.ev(WLog.TRIGGER, "auto-off-armed", "ms" to ms)
    }

    /**
     * HOG: Handler считает uptime, а в глубоком сне он стоит - с выключенным экраном отбой мог сильно опоздать.
     * Короткий частичный wake lock на время отбоя (сам отпускается через [ms] + [AUTO_OFF_WAKE_MARGIN_MS]), ревью п.5
     */
    private fun holdAutoOffWake(ms: Long) {
        try {
            autoOffWake = (autoOffWake ?: getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "headswap:auto-off").apply { setReferenceCounted(false) })
                .also { it.acquire(ms + AUTO_OFF_WAKE_MARGIN_MS) }
        } catch (e: Exception) {
            // HOG: без этого замка автоотключение может проспать (п.5): отказ - в журнал, а не молча (ревью п.96)
            WLog.ev(WLog.TRIGGER, "auto-off-wake-fail", "err" to e.javaClass.simpleName)
        }
    }

    /** HOG (01 R3): начало откладывания отбоя (elapsedRealtime); 0 - не откладываем. Только главная нить. */
    private var autoOffDeferSince = 0L
    /** HOG (01 R3): когда сеть машины последний раз пропала; 0 - не пропадала. Только главная нить. */
    private var carNetLostAt = 0L

    /** HOG (ADR 0040): BT машины пропал (ACL_DISCONNECTED), пара потерь уже засчитана как перезагрузка ГУ. Главная нить. */
    private var btGoneAt = 0L
    private var huRebootAt = 0L

    /** Этап `trip stage name=net` уже записан в этом ожидании. */
    private var netStageLogged = false

    /** Пара потерь BT + сеть машины: запоминаем; `trip hu-reboot` - только если машина вернётся ([carBack]). */
    private fun checkHuReboot() {
        if (!HuReboot.together(btGoneAt, carNetLostAt, huRebootAt)) return
        huRebootAt = maxOf(btGoneAt, carNetLostAt)
        huDropGapMs = kotlin.math.abs(btGoneAt - carNetLostAt)
    }

    private var huDropGapMs = 0L

    /** Машина снова рядом (ACL или сеть машины): если недавно пропали оба радио - ГУ перезагрузилась. */
    private fun carBack() {
        val now = SystemClock.elapsedRealtime()
        if (!HuReboot.returned(huRebootAt, now)) return
        WLog.ev("trip", "hu-reboot", "gapMs" to huDropGapMs, "backMs" to now - huRebootAt)
        huRebootAt = now      // одна строка на перезагрузку
    }

    /**
     * HOG (01 R3, ADR 0044): срок отбоя вышел. Во время ожидания без сессии сеть машины жива или пропала только что -
     * машина не ушла, BT мигнул вместе с радио ГУ: откладываем ([AutoOffPolicy.deferMs], не дольше 5 мин), иначе как раньше.
     */
    private fun onAutoOffDue() {
        if (session == null && wifiBMode && AutoOffPolicy.stopsWait(autoStarted, wifiBHadSession) && !stopRequested) {
            val now = SystemClock.elapsedRealtime()
            if (autoOffDeferSince == 0L) autoOffDeferSince = now
            val deferred = now - autoOffDeferSince
            val lost = carNetLostAt.takeIf { it != 0L && it >= waitSince }?.let { now - it }
            val net = carNetImpl?.state
            val d = AutoOffPolicy.deferMs(net == CarNetState.AVAILABLE, lost, deferred)
            if (d != null) {
                WLog.ev(WLog.TRIGGER, "auto-off-defer", "net" to net?.label, "lostMs" to lost, "deferredMs" to deferred, "ms" to d)
                autoOff.arm(d)
                main.removeCallbacks(autoOffTick)
                main.postDelayed(autoOffTick, d)
                holdAutoOffWake(d)
                return
            }
            // ADR 0044: why=max - упёрлись в потолок откладывания, why=net - сеть машины пропала давно
            if (deferred > 0L) WLog.ev(WLog.TRIGGER, "auto-off-defer-end", "why" to if (deferred >= AutoOffPolicy.MAX_DEFER_MS) "max" else "net",
                "net" to net?.label, "lostMs" to lost, "deferredMs" to deferred)
        }
        autoOffDeferSince = 0L
        applyAutoOff()
    }

    private var autoOffWake: PowerManager.WakeLock? = null

    private fun releaseAutoOffWake() {
        try {
            autoOffWake?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
    }

    private fun cancelAutoOff() {
        if (autoOffDeferSince != 0L) {
            WLog.ev(WLog.TRIGGER, "auto-off-defer-cancel", "deferredMs" to SystemClock.elapsedRealtime() - autoOffDeferSince)
            autoOffDeferSince = 0L
        }
        autoOff.cancel()
        main.removeCallbacks(autoOffTick)
        releaseAutoOffWake()
    }

    /** Машина ушла по Bluetooth и новый ACL_CONNECTED не пришёл: авторежим выключаем. USB-сессию не трогаем никогда. */
    private fun applyAutoOff() {
        releaseAutoOffWake()
        autoMode = false
        cancelHint()
        if (session != null) {
            // сессия идёт (воздух: ГУ может держать Wi-Fi дольше Bluetooth; кабель - не наше дело); после её конца ожидание не возобновим
            WLog.ev(WLog.TRIGGER, "auto-off", "session" to true)
            btLeftDuringSession = true
            return
        }
        forgetCarAudioResume("машина ушла")      // HOG (ADR 0085): поездка кончилась - поставленное на паузу не продолжаем
        if (wifiBMode && AutoOffPolicy.stopsWait(autoStarted, wifiBHadSession)) {
            // порядок важен: режим выключен до abort, ветка отказа в startTcp6 увидит wifiBMode=false
            wifiBMode = false
            autoStarted = false
            wifiBHadSession = false
            CarLifeState.wireless = null
            btProbe.stop("машина ушла")
            stopCarNet(CarNetEvent.AUTO_OFF, "auto-off")
            pendingTcp6?.abort()
            WLog.ev(WLog.TRIGGER, "auto-off", "stopped" to true)
            failStart()
        } else {
            WLog.ev(WLog.TRIGGER, "auto-off", "stopped" to false)
        }
    }

    /**
     * Через [USB_TO_AIR_MS] после конца USB-сессии: кабеля нет (на G6S EIO часто тут же переподключает аксессуар),
     * машина рядом по Bluetooth - уведомление «пробую по воздуху» и ожидание, как по ACL_CONNECTED.
     */
    private fun usbToAir() {
        usbToAirPending = false
        if (session != null || wifiBMode || !autoMode || stopRequested) {
            if (session == null && host == null && !linkWaiting && !wifiBMode) finish()
            return
        }
        if (getSystemService(UsbManager::class.java).accessoryList?.isNotEmpty() == true) {
            WLog.ev(WLog.LINK, "usb-to-air", "skip" to "кабель на месте")
            if (session == null && host == null) finish()
            return
        }
        WLog.ev(WLog.LINK, "usb-to-air")
        AppLog.i("сервис: кабель отключён, машина рядом по Bluetooth - жду её по воздуху")
        val open = PendingIntent.getActivity(
            this, 5, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.wl_usb_to_air_title))
            .setContentText(getString(R.string.wl_usb_to_air_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(USB_TO_AIR_NOTIF_MS)
            .build()
        getSystemService(NotificationManager::class.java).notify(USB_TO_AIR_NOTIF_ID, n)
        onCarAuto()
    }

    /** Снять обе подсказки ожидания (про Wi-Fi и про Bluetooth) и их таймеры. */
    private fun cancelHint() {
        main.removeCallbacks(hintTick)
        getSystemService(NotificationManager::class.java).cancel(HINT_NOTIF_ID)
        cancelBtHint()
    }

    private fun cancelBtHint() {
        main.removeCallbacks(btHintTick)
        getSystemService(NotificationManager::class.java).cancel(BT_HINT_NOTIF_ID)
        cancelWifiOff()
    }

    private fun cancelWifiOff() {
        if (!wifiOffShown) return
        wifiOffShown = false
        getSystemService(NotificationManager::class.java).cancel(WIFI_OFF_NOTIF_ID)
    }

    /**
     * Вход в группу ГУ упёрся в выключенный Wi-Fi (Android держит P2P выключенным, discover отвечает BUSY): просим включить
     * Wi-Fi и выключить точку доступа. Wi-Fi включили - снимаем просьбу, P2pJoin входит сам. Нажатие открывает панель Wi-Fi.
     */
    private fun onP2pWifi(on: Boolean) {
        if (on) {
            if (CarLifeState.wireless == getString(R.string.wl_state_wifi_off)) CarLifeState.wireless = waitingText("…")
            cancelWifiOff()
            return
        }
        if (!wifiBMode || stopRequested || session != null) return
        wifiOffShown = true
        CarLifeState.wireless = getString(R.string.wl_state_wifi_off)
        val open = PendingIntent.getActivity(
            this, 4, Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.wl_wifi_off_title))
            .setContentText(getString(R.string.wl_wifi_off_text))
            .setStyle(Notification.BigTextStyle().bigText(getString(R.string.wl_wifi_off_text)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(WIFI_OFF_NOTIF_ID, n)
        WLog.ev(WLog.TRIGGER, "wifi-off-hint")
    }

    /** 30 с ожидания в авторежиме, а 6/6 нет: ГУ, возможно, не в сети телефона. Нажатие открывает панель Wi-Fi. */
    private fun showWifiHint() {
        if (!autoMode || !wifiBMode || !linkWaiting || session != null || hintShown) return
        if (wifiDirectCar) return      // Wi-Fi Direct: телефон сам входит в группу ГУ, Wi-Fi подключать не нужно
        // сеть машины запрашивается или уже получена: человеку подключать Wi-Fi не нужно, подсказка придёт по onUnavailable
        if (carNetBusy) return
        hintShown = true
        val open = PendingIntent.getActivity(
            this, 2, Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.wl_hint_title))
            .setContentText(getString(R.string.wl_hint_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(HINT_NOTIF_ID, n)
        WLog.ev(WLog.TRIGGER, "wifi-hint")
    }

    /**
     * HOG (ADR 0092): раз за ожидание - «телефон не смог войти в Wi-Fi машины» с шагом решения. Нажатие открывает приложение.
     * Старая подсказка «подключи Wi-Fi сам» после этого не нужна: она вела не туда (лог 2026-12-15 22:55).
     */
    private fun showCarWifiDown() {
        if (carWifiDownShown) return
        carWifiDownShown = true
        hintShown = true
        main.removeCallbacks(hintTick)
        val open = PendingIntent.getActivity(
            this, 4, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = getString(R.string.wl_car_wifi_down_text)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.wl_car_wifi_down_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(HINT_NOTIF_ID, n)
        WLog.ev(WLog.TRIGGER, "car-wifi-down", "waitedMs" to SystemClock.elapsedRealtime() - waitSince)
    }

    /** 15 с ожидания, а ГУ к RFCOMM `carlife` не подключалась: если телефон с машиной по Bluetooth, просим переподключить его. */
    private fun checkBtHint() {
        if (!wifiBMode || stopRequested || session != null || btHintShown || btAcceptsThisWait > 0 || p2pThisWait) return
        CarBtState.check(this, CarProfile(this).btMac) { carBt ->
            val mode = CarProfile(this).connMode
            val show = BtReconnectHint.shouldShow(
                waiting = wifiBMode && linkWaiting && !stopRequested,
                sessionActive = session != null,
                waitedMs = SystemClock.elapsedRealtime() - waitSince,
                acceptsThisWait = btAcceptsThisWait,
                targetInfoThisWait = p2pThisWait,
                carBtConnected = carBt,
                mode = mode,
                alreadyShown = btHintShown,
            )
            if (show) showBtHint(carBt, mode)
        }
    }

    /** Нажатие открывает настройки Bluetooth. */
    private fun showBtHint(carBt: Boolean, mode: CarConnMode) {
        btHintShown = true
        val open = PendingIntent.getActivity(
            this, 3, Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.wl_bt_hint_title))
            .setContentText(getString(R.string.wl_bt_hint_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(BT_HINT_NOTIF_ID, n)
        CarLifeState.btProbe = "машина подключена по Bluetooth, но carlife не открыла: переподключите Bluetooth"
        WLog.ev(WLog.TRIGGER, "bt-hint", "carBt" to carBt, "mode" to mode.name)
    }

    private fun startTcp6(kind: String, bind: String, waitMs: Long, beacon: HotspotBeacon?, holdCpu: Boolean,
                          extraPeer: (java.net.InetAddress) -> Boolean = { false }) {
        if (linkWaiting) {
            AppLog.i("сервис: $kind: уже жду ГУ, повторный старт игнорирую")
            return
        }
        linkWaiting = true
        sixReady = false
        WLog.begin(kind, "bind" to bind, "ACCESS_LOCAL_NETWORK" to NetProbe.localNetworkGranted(this))
        AppLog.i("сервис: $kind, слушаю 6 портов на $bind, жду ГУ ${waitMs / 1000} с")
        CarLifeState.setStatus("$kind: жду ГУ", com.yegorkapomidorka.headswap.ui.StatusText.WAIT_HU)
        val waitStart = SystemClock.elapsedRealtime()
        Thread({
            var hotspotPeer = false      // 6/6 собрала не P2P-группа ГУ, а подсеть маяка
            var hostedPeer = false       // ...и пришла через хотспот телефона, а не через сеть машины (extraPeer)
            val result: Any = try {
                val peerOk: (java.net.InetAddress) -> Boolean =
                    if (beacon == null) { _ -> true } else { a -> beacon.current.any { it.contains(a) } || btProbe.ownsPeer(a) || extraPeer(a) }
                val l = Tcp6Listener(java.net.InetAddress.getByName(bind), peerOk = peerOk).open()
                pendingTcp6 = l
                beacon?.start()
                if (holdCpu) holdWaitWake(waitMs)
                l.await(waitMs, "$kind $bind").also {
                    hotspotPeer = beacon != null && l.peerAddress?.let { !btProbe.ownsPeer(it) } == true
                    hostedPeer = hotspotPeer && l.peerAddress?.let { a -> beacon?.isHosted(a) == true || beacon?.current?.none { it.contains(a) } == true } == true
                }
            } catch (e: Exception) {
                e
            } finally {
                pendingTcp6 = null
                if (holdCpu) releaseWaitWake()
            }
            beacon?.stop(if (result is CarTransport) "6/6" else "нет ГУ")
            main.post {
                linkWaiting = false
                val restarting = restartingForCarNet
                restartingForCarNet = false
                when {
                    result is CarTransport && session != null -> result.close()
                    result is CarTransport -> {
                        sixReady = true
                        // подключение без Wi-Fi Direct: этой машине P2P не нужен (если в этом ожидании TARGET_INFO был, режим не трогаем)
                        if (hotspotPeer && !p2pThisWait) CarProfile(this).connMode = CarConnMode.HOTSPOT
                        // 6/6 пришли из сети машины (маяк ходил только в ней): дальше просим её сразу, без CAR_NET_DELAY_MS
                        // через хотспот телефона - сеть машины этим не проверена
                        if (hotspotPeer && !hostedPeer && carNetImpl?.current != null) CarWifi(this).let { w ->
                            if (w.isSet && !w.proven) {
                                w.markProven()
                                WLog.ev(WLog.LINK, "car-net-proven")
                            }
                        }
                        if (beacon != null) {
                            cancelHint()      // 6/6: подсказка про Wi-Fi больше не нужна
                            CarLifeState.wireless = getString(R.string.wl_state_connected)
                        }
                        startSession(result)
                    }
                    // abort ради нового маяка в сети машины: не сдача, режим и статус не трогаем, через паузу ждём заново
                    restarting && beacon != null && wifiBMode && !stopRequested && session == null -> {
                        main.postDelayed({
                            if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
                        }, WIFI_B_REARM_MS)
                    }
                    else -> {
                        val msg = (result as Exception).message
                        if (result !is LinkSetupException) AppLog.e(kind, result)
                        AppLog.i("сервис: $msg")
                        // авторежим: машина рядом по Bluetooth, таймаут не сдача, а новый круг ожидания. Отказ раньше срока
                        // (порт занят и т.п.) сюда не попадает: иначе цикл раз в 1,5 с
                        val timedOut = SystemClock.elapsedRealtime() - waitStart >= waitMs
                        if (beacon != null && wifiBMode && autoMode && !stopRequested && session == null && timedOut) {
                            // HOG: новый круг - только если машина правда рядом по Bluetooth. Отбой мог потеряться
                            // (2026-11-25: машина ушла в 11:14, ожидание шло кругами по 10 мин 5 часов, с запросом сети
                            // машины каждый круг - расход батареи)
                            CarBtState.check(this, CarProfile(this).btMac) { near ->
                                if (!(wifiBMode && autoMode && !stopRequested && session == null && !linkWaiting)) return@check
                                if (near) {
                                    WLog.ev(WLog.LINK, "rearm", "after" to "timeout-auto")
                                    main.postDelayed({
                                        if (wifiBMode && autoMode && !stopRequested && session == null && !linkWaiting) startWifiB()
                                    }, WIFI_B_REARM_MS)
                                } else {
                                    WLog.ev(WLog.TRIGGER, "auto-off", "why" to "timeout-no-bt")
                                    cancelAutoOff()
                                    applyAutoOff()
                                }
                            }
                            return@post
                        }
                        // HOG: отказ раньше срока в авторежиме (порт занят остатком прошлого сокета или другим приложением) -
                        // не сдаваться на всю поездку: до 3 повторов через 5/15/30 с (ревью 2026-12-03, п.4)
                        val retryIn = CarNetPolicy.earlyFailRetryMs(earlyFails)
                        if (beacon != null && wifiBMode && autoMode && !stopRequested && session == null && !timedOut && retryIn != null) {
                            earlyFails++
                            WLog.ev(WLog.LINK, "rearm", "after" to "early-fail", "n" to earlyFails, "ms" to retryIn)
                            main.postDelayed({
                                if (wifiBMode && autoMode && !stopRequested && session == null && !linkWaiting) startWifiB()
                            }, retryIn)
                            return@post
                        }
                        if (beacon != null && wifiBMode) {
                            wifiBMode = false
                            autoStarted = false
                            cancelHint()
                            stopCarNet(CarNetEvent.AUTO_OFF, "gave-up")      // ожидание закончилось: сеть машины больше не нужна
                            btProbe.stop("не дождались")
                            CarLifeState.wireless = getString(R.string.wl_state_gave_up, (WIFI_B_WAIT_MS / 60_000).toInt())
                        }
                        // отмена ожидания кабелем: статус уже USB-сессии, не перетираем
                        if (session == null) CarLifeState.status = msg ?: "$kind: ошибка"
                        failStart()
                    }
                }
            }
        }, "link-$kind").start()
    }

    private fun startSession(transport: CarTransport) {
        main.removeCallbacks(usbToAirTick)
        usbToAirPending = false
        getSystemService(NotificationManager::class.java).cancel(USB_TO_AIR_NOTIF_ID)
        main.removeCallbacks(carNetTick)      // сессия идёт: новых запросов сети машины нет (сам запрос держим, CarNetEvent.SESSION_START)
        // HOG: ГУ пришла по другой сети, пока запрос сети машины висел - снять его, чтобы телефон не ушёл из этой сети
        if (CarNetPolicy.releaseOnSessionStart(
                wireless = transport.caps.kind == TransportCaps.TCP6.kind,
                requesting = carNetImpl?.state == CarNetState.REQUESTING,
            )) {
            WLog.ev(WLog.LINK, "car-net-cancel", "why" to "session-other-lan")
            carNetImpl?.release("session-other-lan")
        }
        cancelBtHint()
        CarLifeState.accessory = transport.label
        CarLifeState.wirelessSession = transport.caps.kind == TransportCaps.TCP6.kind
        if (transport.caps.kind != TransportCaps.TCP6.kind) WLog.begin(transport.caps.kind)

        // режим моста снимается на подключение; DESKTOP на Android ниже 13 трактуется как Android Auto
        val wantedMode = BridgeMode.effective(AaPrefs(this).bridgeMode, Build.VERSION.SDK_INT)
        if (wantedMode == BridgeMode.DESKTOP && desktopNotActivated(transport)) return
        runCatching { com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.clearResume(this) }      // машина на связи - отметка не нужна
        reconcileHostMode(wantedMode)
        sessionMode = wantedMode
        // HOG 10 R1 (в): режим моста в сводке поездки (ADR 0040, строка «Режим моста»)
        WLog.ev("trip", "bridge", "mode" to wantedMode.key)
        DexState.desktopSession = wantedMode == BridgeMode.DESKTOP
        if (wantedMode == BridgeMode.DESKTOP) {
            startDesktopSession(transport)
            return
        }

        val aaPrefs = AaPrefs(this)
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        val cfg = SessionConfig(
            screenOn, aaPrefs.micVrStatus, aaPrefs.fpsSetting,
            metaMusic = aaPrefs.metaMusic, metaNavi = aaPrefs.metaNavi, naviField6 = aaPrefs.naviField6,
        )
        MetaRelay.PROGRESS_UNIT = if (aaPrefs.progressSeconds) 1 else 1000

        // AA-сессия к серверу ГУ на 127.0.0.1:5277 живёт на уровне сервиса (BridgeHost), а не этой USB-сессии
        var h = host
        // режим фиксируется на подключение (SDR уже ушёл). Сервер ГУ одноразовый, а перезапустить его теперь некому
        // (службы спецвозможностей нет), поэтому живую AA с другой геометрией или DPI не закрываем: работаем со старым режимом
        val chosenGeometry = aaPrefs.videoGeometry
        val wantMode = chosenGeometry.effective(aaPrefs.transcode)
        val wantDensity = aaPrefs.aaDensity
        if (h != null && !h.isDead && h.core.videoMode != wantMode) {
            AppLog.i("BRIDGE: видео-режим/DPI сменился (${h.core.videoMode.label} -> ${wantMode.label}), применится после перезапуска сервера ГУ")
        } else if (h != null && !h.isDead && h.core.densityOverride != wantDensity) {
            AppLog.i("BRIDGE: видео-режим/DPI сменился (DPI ${h.core.densityOverride} -> $wantDensity, 0 = авто), применится после перезапуска сервера ГУ")
        }
        if (h == null || h.isDead) {
            h = createHost(aaPrefs, chosenGeometry, wantMode, wantDensity, previous = h)
            host = h
            if (h == null) {
                // нет сертификата head unit или мост не собрался: причина уже в AaState.setupError, USB-сессию не открываем
                transport.close()
                CarLifeState.setStatus(AaState.setupError ?: "мост не стартовал", com.yegorkapomidorka.headswap.ui.StatusText.BRIDGE_FAILED)
                failStart()
                return
            }
        } else {
            AppLog.i("BRIDGE: AA-хост уже есть, переиспользую (grace=${h.isInGrace})")
        }
        // перекодирование - по настройке; прямой проброс по воздуху тоже разрешён: битрейт AA не регулируется, ГУ восстанавливается
        // нашим IDR. Режим хоста не трогаем (без перекодирования он уже R720, его можно перекодировать), хост не пересоздаём:
        // сервер AA одноразовый. Старый режим живого хоста с кропом (WIDE*, R1024) в passthrough живёт только с SPS-кропом (h529):
        // если область масштабируется (WIDE_976, своё с растяжением) - перекодирование.
        val hostMode = h.core.videoMode
        val transcode = aaPrefs.transcode || (hostMode.needsTranscode && !hostMode.spsCropable)
        if (h.core.transcodeEnabled != transcode) {
            AppLog.i("BRIDGE видео: ${if (transcode) "перекодирование включаю принудительно (режим хоста ${h.core.videoMode.label})" else "возвращаю passthrough по настройке"}")
            h.core.transcodeEnabled = transcode
        }
        if (!transcode && transport.caps == TransportCaps.TCP6) AppLog.i("BRIDGE видео: воздух, прямой проброс${if (aaPrefs.ownIdr) " со своим IDR" else ""} (битрейт не регулируется)")
        // свой IDR только в passthrough: при перекодировании его нет; выключается галкой для разработчиков
        val spliceMs = if (transcode || !aaPrefs.ownIdr) 0L else IDR_SPLICE_MS
        if (h.core.spliceMs != spliceMs) {
            AppLog.i("BRIDGE свой IDR в passthrough: ${if (spliceMs > 0) "раз в $spliceMs мс" else if (transcode) "выключен (перекодирование)" else "выключен в настройках для разработчиков"}")
            h.core.spliceMs = spliceMs
        }
        h.core.carVwId = aaPrefs.carPreset == CarPreset.VW_ID_UNYX
        h.core.phoneAssistant = null   // режим AA: кнопка голоса идёт в AA
        DesktopKeys.voiceStatus = null
        holdSessionWake()
        CarLifeState.running = true
        carStateChanged()
        stopRequested = false

        val sref = arrayOfNulls<CarLifeSession>(1)
        // HOG CarLink: телефон уже горячий при подключении машины - эта сессия на 800x480 (ID6, та же раскладка AA),
        // остывший - снова 1280x688. Только при перекодировании: в прямом пробросе ID6_HD режется SPS-кропом и телефон
        // не греет, а ID6 включил бы перекодирование. Только когда выбран ID6_HD и AA на нём или на ID6 (одинаковый SDR).
        val thermalNow = PhoneThermal(this)
        if (aaPrefs.transcode && aaPrefs.videoGeometry.effective(aaPrefs.transcode) == com.yegorkapomidorka.headswap.aa.VideoMode.ID6_HD &&
            (h.core.videoMode == com.yegorkapomidorka.headswap.aa.VideoMode.ID6_HD || h.core.videoMode == com.yegorkapomidorka.headswap.aa.VideoMode.ID6)
        ) {
            val hot = thermalNow.status() >= com.yegorkapomidorka.headswap.aa.ThermalThrottle.STATUS_MODERATE
            val want = if (hot) com.yegorkapomidorka.headswap.aa.VideoMode.ID6 else com.yegorkapomidorka.headswap.aa.VideoMode.ID6_HD
            if (h.core.videoMode != want) {
                AppLog.i("BRIDGE нагрев при подключении (статус ${thermalNow.status()}): видео-режим ${h.core.videoMode.label} -> ${want.label}", true)
                h.core.videoMode = want
            }
        }
        val s = CarLifeSession(
            transport, cfg, h.core, thermalNow, PhoneCalls(this, aaPrefs.callsToHu), onHuSize = { w, hh -> aaPrefs.saveHuSize(w, hh) },
            // HOG CarLink: ГУ не приняла пробу 1280x688 - запоминаем режим-откат, чтобы проба не повторялась каждую поездку
            onVideoFallback = { m -> aaPrefs.videoMode = m },
            onHuChannel = { ch ->
                lastHuChannel = ch
                if (aaPrefs.learnCar(ch)) AppLog.i("BRIDGE машина опознана: VW ID.6 (канал $ch) - её настройки применятся со следующего подключения", true)
            },
            onHuName = { n -> aaPrefs.lastHuLabel = listOfNotNull(n.ifBlank { null }, lastHuChannel).joinToString(" · ") },
            onHuPrint = { p -> main.post { recognizeCar(p) } },
        ) { reason -> main.post { onSessionClosed(sref[0]!!, reason) } }
        sref[0] = s
        session = s
        s.start()
        h.onUsbSessionStarted()
    }

    /**
     * Живой хост (grace после обрыва USB) другого режима новой сессии не годится: закрываем его, новый хост создастся
     * под нужный режим и дождётся закрытия прежнего (previous). Хост того же режима не трогаем.
     */
    private fun reconcileHostMode(wanted: BridgeMode) {
        val h = host
        if (h != null && !h.isDead && !BridgeMode.hostReusable(hostMode, wanted)) {
            AppLog.i("BRIDGE: режим сменился (${hostMode.key} -> ${wanted.key}), прежний хост закрываю")
            h.shutdown("смена режима")
        }
        hostMode = wanted
    }

    /** Режим, под который сейчас работает сервис: идущая сессия держит свой, иначе берём настройку. */
    private fun foregroundMode(): BridgeMode =
        if (session != null) sessionMode else BridgeMode.effective(AaPrefs(this).bridgeMode, Build.VERSION.SDK_INT)

    /**
     * Режим DESKTOP без активации с ПК: сессия не стартует, причина в логе, статусе и отдельном уведомлении
     * (foreground-уведомление уйдёт вместе с сервисом). true = старт отменён.
     */
    private fun desktopNotActivated(transport: CarTransport): Boolean {
        if (DesktopAccess.isReady(this)) return false
        // HOG (ADR 0071): сопряжение уже было и право есть - активируем сами; машина подключится снова, когда доступ будет
        val wda = com.yegorkapomidorka.headswap.dex.WirelessDebugAuto
        val wireless = wifiBMode && !stopRequested && transport.caps.kind == TransportCaps.TCP6.kind
        // отметка до запуска: процесс перезапустится раньше, чем мы сюда вернёмся (фп 1)
        if (wireless) wda.markResume(this)
        val auto = runCatching { wda.autoStartResult(this, "car") }.getOrDefault(WdaAuto.OFF)
        if (wireless && auto != WdaAuto.STARTED && auto != WdaAuto.BUSY) wda.clearResume(this)
        val msg = getString(when (auto) {
            WdaAuto.STARTED, WdaAuto.BUSY -> R.string.wda_auto_starting
            WdaAuto.COOLDOWN -> if (wireless) R.string.wda_auto_retry else R.string.desk_not_activated      // ревью 3, н4: по кабелю повтора нет
            WdaAuto.NO_WIFI -> R.string.wda_auto_no_wifi
            WdaAuto.NEW_NET -> if (wireless) R.string.wda_auto_new_net else R.string.desk_not_activated
            WdaAuto.STOPPED -> R.string.wda_auto_stopped
            else -> R.string.desk_not_activated
        })
        AppLog.i("DESKTOP: сессия не стартует, доступ не активирован (${DelegatedDesktopAccess.status(this)}): $msg")
        WLog.ev(WLog.LINK, "desktop-not-activated", "auto" to auto.name.lowercase())      // ADR 0093: этап «تفعيل»
        DexState.error = msg
        CarLifeState.status = msg
        transport.close()
        val open = PendingIntent.getActivity(
            this, 6, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.desk_notif_title))
            .setContentText(msg)
            .setStyle(Notification.BigTextStyle().bigText(msg))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(DESKTOP_NOT_ACTIVATED_NOTIF_ID, n)
        if (wireless && (auto == WdaAuto.STARTED || auto == WdaAuto.BUSY)) {
            // фп 2: не finish() - он отпустил бы сеть машины, а активации она нужна. Ждём машину снова: если активация
            // не удалась (процесс жив), машина переподключится и увидит понятный текст; удалась - ждёт новый процесс
            WLog.ev(WLog.LINK, "rearm", "after" to "activation")
            // ревью 3, н5: пока попытка идёт (BUSY), машину не дёргаем каждые 1,5 с
            main.postDelayed({
                if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
            }, if (auto == WdaAuto.BUSY) ACTIVATION_REARM_MS else WIFI_B_REARM_MS)
            return true
        }
        if (wireless && auto == WdaAuto.COOLDOWN) {
            // ревью 2, ж1: не дёргать машину каждые 1,5 с - ждём снова, когда пауза между попытками кончится
            val left = wda.cooldownLeftMs(this) + WIFI_B_REARM_MS
            WLog.ev(WLog.LINK, "rearm", "after" to "cooldown", "ms" to left)
            main.postDelayed({
                if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
            }, left)
            return true
        }
        if (wireless && auto == WdaAuto.NEW_NET) {
            // HOG (ADR 0081, поездка صهيب 2026-12-14): в новой сети автоактивации нет, нужен человек - и именно в этой
            // сети (система спрашивает «разрешить всегда в этой сети»). failStart() отпускал сеть машины, и все 14
            // нажатий «تفعيل» падали с NO_WIFI. Сеть держим, машину ждём снова через минуту, а не каждые 1,5 с.
            WLog.ev(WLog.LINK, "rearm", "after" to "new-net", "ms" to NEW_NET_REARM_MS)
            main.postDelayed({
                if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
            }, NEW_NET_REARM_MS)
            return true
        }
        failStart()
        return true
    }

    /** Сессия в режиме DESKTOP (DelegatedDexConnector вместо AA): видео с виртуального дисплея, CarLife-звук по настройке. */
    private fun startDesktopSession(transport: CarTransport) {
        getSystemService(NotificationManager::class.java).cancel(DESKTOP_NOT_ACTIVATED_NOTIF_ID)
        desktopUsed = true
        val isUsb = transport.caps.kind == TransportCaps.USB_AOA.kind
        lastSessionWasUsb = isUsb
        physicalUsbDetached = false
        DexState.error = null

        val aaPrefs = AaPrefs(this)
        val dexPrefs = DexPrefs(this)
        // размер дисплея - то же разрешение, что выбрано в разделе «Видео»
        val desktopVideo = DesktopVideoSelection.forAaVideo(aaPrefs.videoGeometry.effective(aaPrefs.transcode), dexPrefs.desktopDensity)
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        val cfg = SessionConfig(
            screenOn, false, dexPrefs.desktopFps,
            // ПРОБНИК: навигация из теневой AA-сессии (AaShadowNav), без неё подписку ГУ просто никто не кормит
            metaMusic = false, metaNavi = aaPrefs.metaNavi, naviField6 = aaPrefs.naviField6, desktopVideo = desktopVideo,
        )
        MetaRelay.PROGRESS_UNIT = if (aaPrefs.progressSeconds) 1 else 1000

        // новое физическое подключение: бюджет восстановления заново; восстановление его не обновляет
        cancelDesktopRecovery()
        desktopRecovery.newConnection()
        // источник рабочего стола переживает короткий обрыв USB в grace BridgeHost
        var h = host
        val wantGeometry: VideoGeometry = desktopVideo.initialGeometry()
        val wantDensity = desktopVideo.densityFor(wantGeometry)
        if (h == null || h.isDead) {
            h = createDesktopHost(aaPrefs, wantGeometry, wantDensity, previous = h)
            host = h
            if (h == null) {
                // источник не собрался: открытый USB без видео оставлять нельзя
                transport.close()
                CarLifeState.setStatus(AaState.setupError ?: "мост не стартовал", com.yegorkapomidorka.headswap.ui.StatusText.BRIDGE_FAILED)
                failStart()
                return
            }
        } else {
            AppLog.i("DEX: источник уже есть, переиспользую (grace=${h.isInGrace})")
        }
        val owner: BridgeHost = h
        // темп кадров CarLife, повтор статичных кадров и энкодер остаются как в основном видеоконвейере
        owner.core.transcodeEnabled = true
        owner.core.spliceMs = 0L
        owner.core.carVwId = aaPrefs.carPreset == CarPreset.VW_ID_UNYX
        // кнопка голоса: системный помощник клавишей KEYCODE_ASSIST (как долгое нажатие питания), см. createDesktopHost
        holdSessionWake()
        CarLifeState.running = true
        carStateChanged()
        stopRequested = false

        val sref = arrayOfNulls<CarLifeSession>(1)
        val s = CarLifeSession(transport, cfg, owner.core, PhoneThermal(this), CallStateSource.NONE, onHuSize = { w, hh -> aaPrefs.saveHuSize(w, hh) }) { reason -> main.post { onSessionClosed(sref[0]!!, reason) } }
        sref[0] = s
        session = s
        // tcp-debug есть только в debug/smoke (эмулятор ГУ): для звука считаем его USB, чтобы проверять захват на стенде
        val audioUsb = isUsb || transport.caps === TransportCaps.TCP_DEBUG
        // HOG (ADR 0085): и по воздуху - пауза плеера при закрытии сессии, продолжение, когда рабочий стол вернулся
        DesktopMusicPlayback.attach(applicationContext, this, s, audioUsb || transport.caps.kind == TransportCaps.TCP6.kind,
            ready = { session === s && DexState.running && s.hasFreshDesktopVideo() },
            audioReady = { !DexPrefs(this).usbPlaybackAudio || !owner.core.audioViaUsb || DesktopAudioState.running })
        // h658: по Wi-Fi (tcp6) звук CarLife в режиме AA ходит, а BT A2DP ГУ рвёт сама — захват рабочего стола тоже пускаем в tcp6
        val desktopAudioLink = audioUsb || transport.caps === TransportCaps.TCP6
        desktopAudio.attach(owner.core, desktopAudioLink) { session === s && s.canCaptureDesktopAudio() }
        s.start()
        owner.onUsbSessionStarted()
    }

    /** Режим DESKTOP использует видеоконвейер CarLife; сертификаты Android Auto не нужны. */
    private fun createDesktopHost(
        aaPrefs: AaPrefs, mode: VideoGeometry, densityOverride: Int, previous: BridgeHost?, recoveredCore: AaBridgeCore? = null,
    ): BridgeHost? {
        return try {
            AaState.setupError = null
            AaState.reset()
            AaState.cert = getString(R.string.desk_cert_na)
            AaState.status = "рабочий стол: подключение"
            val log = { line: String, ui: Boolean -> AppLog.i(line, ui) }
            val core = recoveredCore ?: AaBridgeCore(
                log,
                clockUs = { SystemClock.elapsedRealtimeNanos() / 1_000 },
                connectingText = getString(R.string.desk_connecting),
                waitingText = getString(R.string.desk_waiting_frame),
                disconnectedText = getString(R.string.desk_disconnected),
            )
            core.micModeProvider = { MicMode.CAR }
            core.onFirstCarlifeStart = { main.post { resumeQuranAfterClose() } }      // HOG (ADR 0085): обрыв посреди поездки
            core.phoneMic = null
            core.usbAudioEnabled = false
            core.mapHomeKey = true
            core.desktopInputEnabled = true
            core.volumeSwipeProvider = { aaPrefs.volumeSwipe }
            DesktopNavHints.target = core   // подсказки навигатора рабочего стола (свой хост Car App, теневая AA) в MetaRelay
            // в машине adb нет: стартуем вместе с рабочим столом; у навигатора выключены подсказки на приборке - AA не трогаем (h800).
            // Действующий навигатор как у лаунчера: сохранённый, пока установлен, иначе первый известный (LauncherModel.init
            // зовётся один раз на процесс - на вторую сессию рабочего стола его applyShadowNav не придёт)
            val lp = com.yegorkapomidorka.headswap.launcher.LauncherPrefs(this)
            val pick = com.yegorkapomidorka.headswap.launcher.NavigatorPick
            val installed = pick.KNOWN.filterTo(HashSet()) { packageManager.getLaunchIntentForPackage(it) != null }
            if (pick.shadowWanted(aaPrefs.metaNavi, pick.effective(lp.navigator, installed), lp::navHints)) AaShadowNav.start(this)
            else if (aaPrefs.metaNavi) AppLog.i("SHADOWNAV не стартую: у навигатора выключены подсказки на приборке", false)
            core.touchDecimationProvider = { aaPrefs.touchDecimation }
            core.dupDownFilterProvider = { aaPrefs.dupDownFilter }
            core.transcodeEnabled = true
            core.refDecoderFactory = { sink -> RefDecoder(sink) { AppLog.i(it, false) } }
            core.videoMode = mode
            core.densityOverride = densityOverride
            core.marginsAtBottom = false
            core.spliceMs = 0L
            core.expectFeatureConfig = false
            val ref = arrayOfNulls<BridgeHost>(1)
            val conn = DelegatedDexConnector(applicationContext, core) { reason ->
                main.post { ref[0]?.let { onDesktopSourceFailed(it, reason) } }
            }
            // кнопка голоса: панель Алисы в своём лаунчере (DesktopKeys); лаунчер не на экране или чужой - Алиса на весь
            // дисплей рабочего стола (dex/PhoneAssistant, ADR 0026). Лямбда зовётся не с главного потока
            core.phoneAssistant = {
                if (DesktopKeys.sink?.voice() != true) {
                    AppLog.i("ASSIST панель не взята лаунчером, Алиса на весь дисплей")
                    main.post { PhoneAssistant.launch(applicationContext, DexState.displayId) }
                }
            }
            DesktopKeys.voiceStatus = { on -> core.desktopVoiceStatus(on) }
            AppLog.i("DEX: видео ${mode.outW}x${mode.outH} через CarLife; звук по USB по настройке; микрофон CarLife не передаётся")
            val h = BridgeHost(core, conn, scheduler, log, previous = previous, onTornDown = {
                main.post { ref[0]?.let(::onDesktopHostTornDown) }
            })
            ref[0] = h
            h
        } catch (e: Exception) {
            AppLog.e("DEX: мост не стартовал", e)
            DexState.error = "${e.javaClass.simpleName}: ${e.message}"
            AaState.setupError = DexState.error
            AaState.status = "ошибка: рабочий стол не стартовал"
            null
        }
    }

    /** Всё состояние восстановления принадлежит сервису, а не Activity. */
    private fun canRecoverDesktop(current: CarLifeSession): Boolean = runCatching {
        alive && !stopRequested && session === current &&
            current.transportKind == TransportCaps.USB_AOA.kind && DesktopAccess.isReady(this) &&
            getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isDeviceLocked &&
            getSystemService(UsbManager::class.java).let { usb ->
                usb.accessoryList.orEmpty().any { usb.hasPermission(it) }
            }
    }.getOrDefault(false)

    private fun onDesktopSourceFailed(owner: BridgeHost, reason: DesktopFailure) {
        if (host !== owner) {
            // переподключение могло уже заменить завершённый хост: закрываем только защёлку старого, её может ждать преемник
            owner.shutdown("завершение предыдущего источника")
            return
        }
        val current = session
        val attempt = desktopRecovery.begin(reason == DesktopFailure.HELPER_UNAVAILABLE && current != null && canRecoverDesktop(current))
        if (attempt != null && current != null) {
            pendingDesktopRecovery = Recovery(attempt, current, owner)
            AppLog.i("DESKTOP recovery planned attempt=${attempt.number}/2; server ready, keep CarLife transport", false)
        }
        // TerminalSource не даёт переиспользовать хост в grace ещё до этого колбэка
        owner.shutdown("источник рабочего стола завершился")
    }

    private fun onDesktopHostTornDown(owner: BridgeHost) {
        if (host === owner) host = null
        AppLog.i("DEX: источник закрыт")
        AaShadowNav.stop()
        CarAppHost.stop()
        DesktopNavHints.target = null
        val recovery = pendingDesktopRecovery
        if (recovery != null && recovery.owner === owner && desktopRecovery.isCurrent(recovery.attempt)) {
            // колбэк подтверждает закрытие и привилегированного производителя, и энкодера с Surface
            DexState.error = null
            DexState.status = getString(R.string.desk_recovering, recovery.attempt.number)
            main.postDelayed({ recoverDesktop(recovery) }, recovery.attempt.delayMs)
        }
        if (session == null && host == null && !linkWaiting && !wifiBMode && !usbToAirPending) finish()
    }

    private fun recoverDesktop(recovery: Recovery) {
        if (pendingDesktopRecovery !== recovery || !desktopRecovery.consume(recovery.attempt)) return
        pendingDesktopRecovery = null
        if (host != null || session !== recovery.session || !recovery.owner.isTornDown) return
        // после паузы проверяем заново: Стоп, отключение, отозванный доступ, смерть сервера или блокировка отменяют восстановление
        if (!canRecoverDesktop(recovery.session)) {
            DexState.error = getString(R.string.desk_recovery_stopped)
            AppLog.i("DESKTOP recovery cancelled: current session/access no longer eligible", false)
            return
        }
        val core = recovery.owner.core
        if (!core.rearmDesktopSurfaceAfterStop()) {
            DexState.error = getString(R.string.desk_recovery_screen_busy)
            return
        }
        val replacement = createDesktopHost(AaPrefs(this), core.videoMode, core.densityOverride,
            previous = recovery.owner, recoveredCore = core) ?: return
        host = replacement
        AppLog.i("DESKTOP recovery bind attempt=${recovery.attempt.number}/2; fresh producer and encoder generation", false)
        replacement.onUsbSessionStarted()
    }

    private fun cancelDesktopRecovery() {
        pendingDesktopRecovery = null
        desktopRecovery.cancel()
    }

    /** Закрытие сессии режима DESKTOP: физический detach USB, звук, музыка, восстановление. */
    private fun onDesktopSessionClosing(s: CarLifeSession) {
        if (!stopRequested && s.transportKind == TransportCaps.USB_AOA.kind) {
            observePhysicalUsbDetach("USB session closed and accessory absent")
        }
        desktopAudioImpl?.detach()
        DesktopMusicPlayback.linkClosed(s)
        cancelDesktopRecovery()
    }

    /** Новый AA-хост: ядро, коннектор, сертификаты. null = мост не поднялся (причина в AaState.setupError). */
    private fun createHost(aaPrefs: AaPrefs, chosen: VideoGeometry, mode: VideoGeometry, densityOverride: Int, previous: BridgeHost?): BridgeHost? {
        return try {
            AaShadowNav.stop()      // ПРОБНИК: одноразовый сервер 5277 нужен самому мосту AA
            val loaded = AaCreds.load(this, aaPrefs.certSet)
            AaState.setupError = null
            AaState.reset()
            AaState.cert = loaded.creds.certSet + if (loaded.error != null) " (ОТКАТ с ${loaded.requested})" else ""
            AaState.status = "мост: старт"
            val log = { line: String, ui: Boolean -> AppLog.i(line, ui) }
            val core = AaBridgeCore(log, clockUs = { SystemClock.elapsedRealtimeNanos() / 1_000 })
            core.micModeProvider = { aaPrefs.micMode }
            core.mushafWhileDriving = { com.yegorkapomidorka.headswap.prayer.QuranPrefs(this).mushafDriving }
            core.onCarMedia = { main.post { checkBtMedia("AA MEDIA START") } }
            core.onFirstCarlifeStart = { main.post {
                resumeQuranAfterClose()      // HOG (ADR 0085): раньше автопродолжения - оно не перебивает загруженную суру
                scheduleQuranResume()
                com.yegorkapomidorka.headswap.prayer.PrayerLocation.refreshIfMoved(this)      // HOG: время намаза после поездки
            } }
            core.onServerDown = { down -> main.post { aaServerNotice(down) } }
            core.huMicMemo = com.yegorkapomidorka.headswap.aa.HuMicMemo({ aaPrefs.huMicSilent }, { aaPrefs.huMicSilent = it })
            val audio = getSystemService(AudioManager::class.java)
            // HOG: мусхаф на экране машины (только на стоянке, решает core по скорости от ГУ)
            com.yegorkapomidorka.headswap.quran.CarMushaf.init(this)
            core.mushafScene = { c, w, h -> com.yegorkapomidorka.headswap.quran.CarMushaf.draw(c, w, h) }
            core.mushafTouch = { a, x, y, w, h -> com.yegorkapomidorka.headswap.quran.CarMushaf.onTouch(a, x, y, w, h) }
            // HOG: при перекодировании мусхаф крупно, карта AA полосой сбоку (вариант «أ», 2026-12-09)
            core.mushafFrame = { w, h -> com.yegorkapomidorka.headswap.quran.CarMushaf.frame(w, h) }
            core.mushafVersion = { com.yegorkapomidorka.headswap.quran.CarMushaf.version }
            core.mushafSplitAllowed = { com.yegorkapomidorka.headswap.prayer.QuranPrefs(this).mushafSplit }
            com.yegorkapomidorka.headswap.quran.CarMushaf.onEnter = { core.enterMushaf() }
            com.yegorkapomidorka.headswap.quran.CarMushaf.onExit = { core.exitMushaf("кнопка «خروج»") }
            com.yegorkapomidorka.headswap.aa.PhoneSpeed.onUpdate = { kmh -> core.onPhoneSpeed(kmh) }
            com.yegorkapomidorka.headswap.aa.PhoneSpeed.start(this)
            core.gpsNeeded = { on -> main.post { com.yegorkapomidorka.headswap.aa.PhoneSpeed.setGps(on) } }
            core.phoneCallProvider = {
                when (audio?.mode) {
                    AudioManager.MODE_RINGTONE -> PhoneCall.RINGING
                    AudioManager.MODE_IN_CALL -> PhoneCall.ACTIVE
                    else -> PhoneCall.IDLE                  // IN_COMMUNICATION не берём: так же выглядит голос ассистента
                }
            }
            core.musicRateProvider = { aaPrefs.musicRate }
            core.systemToCarProvider = { aaPrefs.systemToCar }
            core.mediaChunkProvider = { aaPrefs.mediaChunk }
            core.voiceChunkProvider = { aaPrefs.voiceChunk }
            core.ttsPrerollProvider = { aaPrefs.ttsPreroll }
            core.touchDecimationProvider = { aaPrefs.touchDecimation }
            core.dupDownFilterProvider = { aaPrefs.dupDownFilter }
            core.phoneMic = PhoneMicCapture(applicationContext)
            core.usbAudioEnabled = aaPrefs.usbAudio
            EqLive.settings = aaPrefs.eq
            core.transcodeEnabled = aaPrefs.transcode
            core.refDecoderFactory = { sink -> RefDecoder(sink) { AppLog.i(it, false) } }
            core.videoMode = mode
            core.densityOverride = densityOverride
            // h529: поля справа/снизу только для SPS-кропа в прямом проброске; транскодер режет центр
            val bottom = !aaPrefs.transcode && mode.spsCropable
            core.marginsAtBottom = bottom
            if (bottom) AppLog.i("BRIDGE SPS-кроп: поля ${mode.marginW} px справа и ${mode.marginH} px снизу (ui_config.margins), интерфейс в левом верхнем углу")
            core.expectFeatureConfig = true
            if (chosen != mode) AppLog.i("BRIDGE видео-режим ${chosen.label} недоступен без перекодирования, использую ${mode.label}")
            // аудио-синки (MEDIA/SPEECH) объявляются в момент запроса телефона, когда уже известно решение по звуку
            val conn = AaConnector(
                core, loaded.creds, log,
                options = { AapOptions(sdProvider = { mode.sdOptions(fullAudio = core.audioViaUsb, densityOverride = densityOverride, carMake = aaPrefs.carMake, marginsAtBottom = bottom) },
                    livenessMs = AA_LIVENESS_MS) },
                // HOG: телефон отвергает сертификат ГУ - переходим на другой встроенный набор и запоминаем выбор
                failover = CertFailover(AapCerts.SETS, loaded.creds.certSet),
                credsFor = { set -> try { AapCerts.load({ assets.open(it) }, set) } catch (e: Exception) { null } },
                onCertSwitched = { set ->
                    aaPrefs.certSet = set
                    AaState.cert = "$set (تبديل تلقائي)"
                },
            )
            AppLog.i("BRIDGE звук по USB: ${if (aaPrefs.usbAudio) "включён (решение по FEATURE_CONFIG ГУ)" else "выключен в UI"}")
            AppLog.i("BRIDGE: AA cert=${loaded.creds.certSet}, grace=${BridgeHost.GRACE_MS} мс")
            val ref = arrayOfNulls<BridgeHost>(1)
            val h = BridgeHost(core, conn, scheduler, log, previous = previous, onTornDown = {
                main.post {
                    if (host === ref[0]) host = null
                    AppLog.i("BRIDGE: AA закрыта полностью")
                    if (session == null && host == null && !linkWaiting && !wifiBMode && !usbToAirPending) finish()
                }
            })
            ref[0] = h
            h
        } catch (e: AaCertsMissingException) {
            AppLog.e("BRIDGE не стартовал: нет сертификата head unit", e)
            AaState.setupError = e.message
            AaState.status = "ошибка: нет сертификата"
            null
        } catch (e: Throwable) {
            AppLog.e("BRIDGE не стартовал (сертификаты AA)", e)
            // HOG: на главном экране - понятный текст и следующий шаг; класс и текст исключения - только в журнал выше
            // (ревью 2026-12-03, п.52: водитель видел «IllegalStateException: …»)
            AaState.setupError = getString(R.string.svc_bridge_failed_user)
            AaState.status = "ошибка: мост не стартовал"
            null
        }
    }

    /**
     * Foreground-тип connectedDevice; microphone добавляем, только если есть RECORD_AUDIO и микрофон телефона
     * вообще может понадобиться (режим не «машина»): иначе SecurityException. Из фона Android 14+ тип microphone
     * не даёт (while-in-use) - тогда остаёмся на connectedDevice.
     */
    private fun startForegroundTyped(n: Notification) {
        if (foregroundMode() == BridgeMode.DESKTOP) {
            // Headswap Desktop не снимает микрофон ни телефона, ни ГУ: только connectedDevice
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            micTyped = false
            return
        }
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        val micWanted = AaPrefs(this).micMode != MicMode.CAR &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micWanted) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            startForeground(NOTIF_ID, n, type)
            if (micWanted && !micTyped) AppLog.i("сервис: foreground-тип connectedDevice|microphone", true)
            micTyped = micWanted
        } catch (e: Exception) {      // SecurityException или ForegroundServiceStartNotAllowedException
            AppLog.i("сервис: тип microphone из фона не дали (${e.javaClass.simpleName}), " +
                "микрофон телефона будет немым, пока приложение не откроют", true)
            micTyped = false
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
    }

    /** Старт не удался: если жив AA-хост (идёт grace), сервис не гасим, иначе finish. */
    private fun failStart() {
        if (linkWaiting) return      // идёт ожидание машины по воздуху: сервис нужен
        val h = host
        if (h != null && !h.isDead) return
        if (h == null) finish()
    }

    private fun onSessionClosed(s: CarLifeSession, reason: String) {
        AppLog.i("сервис: сессия завершена ($reason)")
        if (session !== s) return
        // HOG: с новой ГУ не дошло до видео - отчёт владельцу (один раз на ГУ и версию, с согласия)
        val carKey = com.yegorkapomidorka.headswap.support.AutoReport.carKey(s.transportLabel, s.transportKind)
        if (s.everStarted) com.yegorkapomidorka.headswap.support.AutoReport.markCarOk(this, carKey)
        else if (!stopRequested) com.yegorkapomidorka.headswap.support.AutoReport.linkFailed(this, carKey, "${s.transportKind}: $reason")
        recognizedPrint = null
        quranResumeDone = false
        // HOG: сессии нет - процессор не держим (ожидание машины по Wi-Fi может идти часами)
        wakeLock?.let { if (it.isHeld) it.release() }
        btMediaHinted = false
        // HOG (ADR 0085): до снятия захвата звука, иначе плеер машины уже звучит из динамика телефона
        val wireless = s.transportKind == TransportCaps.TCP6.kind
        if (wifiBMode && wireless && s.everStarted) wifiBHadSession = true
        if (CarExitAudio.pauseOnClose(wireless, s.everStarted, stopRequested)) pauseCarAudio(desktop = sessionMode == BridgeMode.DESKTOP)
        if (sessionMode == BridgeMode.DESKTOP) onDesktopSessionClosing(s)
        session = null
        markCarSeen()
        // HOG (ревью 09 R12, ADR 0063): конец поездки - проверка обновления и уведомление; ничего не качает и не ставит
        if (s.everStarted) com.yegorkapomidorka.headswap.update.Updater.onCarSessionEnd(this)
        CarLifeState.wirelessSession = false
        if (wifiBMode && AutoOffPolicy.stopAfterSession(autoStarted, autoMode, wifiBHadSession, btLeftDuringSession) && !stopRequested) {
            // машина ушла по Bluetooth, пока шла беспроводная сессия (ГУ держала Wi-Fi): ожидание заново не начинаем
            // (ADR 0085: и после ручного запуска, если сессия была; поставленное на паузу не продолжаем)
            forgetCarAudioResume("машина ушла во время сессии")
            wifiBMode = false
            autoStarted = false
            wifiBHadSession = false
            btLeftDuringSession = false
            CarLifeState.wireless = null
            btProbe.stop("машина ушла")
            stopCarNet(CarNetEvent.AUTO_OFF, "auto-off")
            WLog.ev(WLog.TRIGGER, "auto-off", "after" to "session")
        }
        if (!wifiBMode && autoMode && !stopRequested && BuildConfig.WIRELESS_BETA && s.transportKind == TransportCaps.USB_AOA.kind) {
            // кабель выдернули, а машина рядом по Bluetooth: новый ACL не придёт, ждать по воздуху начнём сами (h214)
            usbToAirPending = true
            main.removeCallbacks(usbToAirTick)
            main.postDelayed(usbToAirTick, USB_TO_AIR_MS)
            WLog.ev(WLog.LINK, "usb-to-air-armed", "ms" to USB_TO_AIR_MS)
        }
        val h = host
        if (h == null) {
            if ((!wifiBMode && !usbToAirPending) || stopRequested) finish()
        } else {
            // обрыв USB: CarLife закрыт, AA держим graceMs (или закрываем сразу, если Стоп)
            h.onUsbSessionClosed(immediate = stopRequested)
            if (sessionMode == BridgeMode.DESKTOP && !stopRequested && s.transportKind == TransportCaps.USB_AOA.kind) {
                // часть прошивок обновляет accessoryList чуть позже сообщения об ошибке чтения
                for (delay in longArrayOf(250, 1000)) main.postDelayed({
                    if (!stopRequested && session == null && host === h) observePhysicalUsbDetach("post-close USB absence check")
                }, delay)
            }
        }
        if (wifiBMode && !stopRequested) {
            // беспровод: ГУ ушла (обрыв Wi-Fi, выключили машину) - снова маяк и ожидание, AA пока тёплая (grace)
            CarLifeState.wireless = getString(R.string.wl_state_lost)
            WLog.ev(WLog.LINK, "rearm", "after" to reason)
            main.postDelayed({
                if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
            }, WIFI_B_REARM_MS)
        }
    }

    private fun finish() {
        if (desktopUsed) cancelDesktopRecovery()
        getSystemService(NotificationManager::class.java).cancel(AA_SERVER_NOTIF_ID)      // HOG: машины нет - подсказка не нужна
        // HOG: машина была на связи, а сура/план/книга ещё звучат - пауза с сохранением места, иначе чтение шло из
        // динамика телефона в кармане или в мечети (ревью 2026-12-03, п.41). Продолжить - кнопкой в уведомлении.
        if (carSeenAt != 0L && com.yegorkapomidorka.headswap.prayer.PrayerPlayer.quranActive &&
            !com.yegorkapomidorka.headswap.prayer.PrayerPlayer.quranPausedNow) {
            AppLog.i("сервис: машины нет - чтение на паузу", true)
            com.yegorkapomidorka.headswap.prayer.PrayerPlayer.control(this, com.yegorkapomidorka.headswap.prayer.PrayerPlayer.ACTION_Q_PAUSE)
        }
        stopCarNet(CarNetEvent.STOP, "finish")
        CarLifeState.running = false
        carStateChanged()
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        releaseWaitWake("finish", close = true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private var waitWake: PowerManager.WakeLock? = null
    @Volatile private var waitWakeAt = 0L
    @Volatile private var waitWakeMs = 0L
    /** Общий бюджет удержания на одно появление машины (WaitBudget); под synchronized(this). */
    private val waitBudget = WaitBudget()
    /** Сервис закрывается (finish/onDestroy): новых блокировок ожидания не брать, даже если поток ожидания ещё в open(). */
    private var waitWakeClosed = false

    /** HOG (01 R8): суточный учёт удержания (DailyWaitCap) в своих настройках: переживает смерть процесса. */
    private fun dailyPrefs() = getSharedPreferences("hog_wait_wake", MODE_PRIVATE)

    private fun today(): Long = java.time.LocalDate.now().toEpochDay()

    private fun dailyWaitLeft(): Long = try {
        val p = dailyPrefs()
        DailyWaitCap.remaining(today(), p.getLong("day", -1L), p.getLong("used_ms", 0L))
    } catch (_: Exception) {
        WaitWake.DAILY_MS
    }

    private fun dailyWaitSpent(heldMs: Long) {
        try {
            val p = dailyPrefs()
            val t = today()
            val used = DailyWaitCap.used(t, p.getLong("day", -1L), p.getLong("used_ms", 0L), heldMs)
            p.edit().putLong("day", t).putLong("used_ms", used).apply()
            if (used >= WaitWake.DAILY_MS) WLog.ev(WLog.LINK, "wait-wake-daily", "usedMs" to used, "capMs" to WaitWake.DAILY_MS)
        } catch (_: Exception) {
        }
    }

    /** HOG: процессор не спит, пока в сети машины ждём ГУ; срок - не дольше одного круга ожидания (WaitWake.timeoutMs). */
    private fun holdWaitWake(waitMs: Long) {
        try {
            synchronized(this) {
                // ревью: Стоп или onDestroy, пока поток был в open() - pendingTcp6 ещё null, abort его не достал
                if (waitWakeClosed || !alive) return
                val now = SystemClock.elapsedRealtime()
                val perCar = waitBudget.remaining(now)
                if (perCar <= 0L) {
                    WLog.ev(WLog.LINK, "wait-wake-skip", "why" to "budget", "capMs" to WaitWake.BUDGET_MS)
                    return
                }
                // HOG (01 R8): и суточный предел поверх бюджета на появление
                val daily = dailyWaitLeft()
                if (daily <= 0L) {
                    WLog.ev(WLog.LINK, "wait-wake-skip", "why" to "daily", "capMs" to WaitWake.DAILY_MS)
                    return
                }
                val left = minOf(perCar, daily)
                val ms = minOf(WaitWake.timeoutMs(waitMs), left)
                val w = waitWake ?: getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "headswap:wait-car")
                    .apply { setReferenceCounted(false) }
                    .also { waitWake = it }
                w.acquire(ms)
                waitWakeAt = now
                waitWakeMs = ms
            }
            WLog.ev(WLog.LINK, "wait-wake", "ms" to waitWakeMs)
        } catch (e: Exception) {
            WLog.ev(WLog.LINK, "wait-wake-fail", "err" to e.javaClass.simpleName)
        }
    }

    private fun releaseWaitWake(why: String = "wait-end", close: Boolean = false) {
        try {
            var heldMs = -1L
            synchronized(this) {
                if (close) waitWakeClosed = true
                val w = waitWake
                val now = SystemClock.elapsedRealtime()
                // ревью: блокировка могла истечь сама (isHeld=false) - время всё равно идёт в бюджет
                if (waitWakeAt != 0L) {
                    heldMs = minOf(now - waitWakeAt, waitWakeMs)
                    waitBudget.spent(heldMs, now)
                    dailyWaitSpent(heldMs)
                    waitWakeAt = 0L
                }
                if (w != null && w.isHeld) w.release()
            }
            if (heldMs >= 0) WLog.ev(WLog.LINK, "wait-wake-off", "why" to why, "heldMs" to heldMs)
        } catch (e: Exception) {
            WLog.ev(WLog.LINK, "wait-wake-fail", "err" to e.javaClass.simpleName)
        }
    }

    /**
     * Держать процессор, пока идёт сессия. HOG: проверка isHeld, а не null - после 4 ч тайм-аута или отпуска
     * при закрытии сессии блокировка берётся заново (раньше поле оставалось и следующая сессия шла без неё).
     */
    private fun holdSessionWake() {
        synchronized(this) { waitBudget.reset() }      // сессия пошла: следующее появление машины с полным бюджетом
        val w = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "headswap:session")
            .apply { setReferenceCounted(false) }      // HOG: повторный acquire продлевает, а не копит счётчик
            .also { wakeLock = it }
        if (!w.isHeld) w.acquire(SESSION_WAKE_MS)
        main.removeCallbacks(renewSessionWake)
        main.postDelayed(renewSessionWake, SESSION_WAKE_RENEW_MS)
    }

    /**
     * HOG: поездка дольше [SESSION_WAKE_MS] - блокировку продлеваем, пока идёт сессия; иначе через 4 ч процессор мог
     * уснуть посреди сессии (ревью 2026-12-03, п.6). Сессии нет - не продлеваем.
     */
    private val renewSessionWake: Runnable = object : Runnable {
        override fun run() {
            val w = wakeLock ?: return
            if (session == null) return
            try {
                w.acquire(SESSION_WAKE_MS)
            } catch (e: Exception) {
                WLog.ev(WLog.LINK, "session-wake-fail", "err" to e.javaClass.simpleName)      // HOG: ревью п.96
            }
            main.postDelayed(this, SESSION_WAKE_RENEW_MS)
        }
    }

    /**
     * HOG: сервер ГУ Android Auto остановлен (его убивает система, см. [com.yegorkapomidorka.headswap.aa.AaBridgeCore.onServerDown]) -
     * заметное уведомление на телефоне: нажатие открывает настройки AA, где «⋮ → Запустить сервер ГУ». Сервер снова
     * принял сессию или сервис закрывается - уведомление убираем. Только главная нить.
     */
    private fun aaServerNotice(down: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        if (!down || stopRequested) {
            nm.cancel(AA_SERVER_NOTIF_ID)
            if (!down) AppLog.i("сервис: сервер ГУ AA снова отвечает, уведомление убрано")
            return
        }
        nm.createNotificationChannel(
            NotificationChannel(AA_SERVER_CHANNEL, getString(R.string.aa_srv_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            this, 11,
            Intent().setComponent(ComponentName(AA_PACKAGE, AA_SETTINGS_ACTIVITY)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // HOG: AA не в списке исключений батареи - главная причина остановок сервера (exit-info 2026-11-26: iAware
        // SmartClean, нехватка памяти). Подсказка и вторая кнопка - страница AA в настройках (ревью 2026-12-03, п.31)
        val aaOptimized = try {
            !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(AA_PACKAGE)
        } catch (_: Exception) {
            false
        }
        val text = getString(R.string.aa_srv_text) + if (aaOptimized) "\n\n" + getString(R.string.aa_srv_battery_hint) else ""
        val b = Notification.Builder(this, AA_SERVER_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setColor(0xFF0B5D3B.toInt())
            .setContentTitle(getString(R.string.aa_srv_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ERROR)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_open), getString(R.string.aa_srv_action), open).build())
            .setAutoCancel(true)
        if (aaOptimized) {
            val details = PendingIntent.getActivity(
                this, 12,
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$AA_PACKAGE"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_open), getString(R.string.aa_srv_action_battery), details).build())
        }
        val n = b.build()
        try {
            nm.notify(AA_SERVER_NOTIF_ID, n)
            AppLog.i("сервис: сервер ГУ AA остановлен - уведомление с кнопкой в настройки AA (AA в оптимизации батареи: $aaOptimized)", true)
        } catch (e: SecurityException) {      // нет разрешения на уведомления
            AppLog.i("сервис: уведомление о сервере ГУ не показано: ${e.message}")
        }
    }

    /** HOG: какую машину уже опознали в этой сессии (отпечаток копится в два приёма - не повторять). */
    private var recognizedPrint: com.yegorkapomidorka.headswap.aa.CarPrint? = null

    /**
     * HOG CarLink: ГУ прислала отпечаток - опознать машину по таблице [com.yegorkapomidorka.headswap.aa.CarRecognizer]
     * и, если человек машину сам не выбирал, поставить её настройки (действуют со следующего подключения).
     */
    private fun recognizeCar(p: com.yegorkapomidorka.headswap.aa.CarPrint) {
        if (p == recognizedPrint) return
        recognizedPrint = p
        com.yegorkapomidorka.headswap.support.UsageSeen.mark(this)     // HOG: машина подключена - отметка дня
        if (com.yegorkapomidorka.headswap.aa.CarRecognizer.isId6(p)) return
        val preset = com.yegorkapomidorka.headswap.aa.CarRecognizer.match(p)
        if (preset == null) {
            // HU_INFO и канал приходят порознь: «не знаем» пишем, когда есть оба
            if (p.complete()) {
                AppLog.i("BRIDGE машина не опознана: ${p.label()}", true)
                // HOG: в общую базу (отправка - только с согласия, вне сессии); ручной выбор машины - подсказка владельцу
                val prefs = AaPrefs(this)
                val chosen = prefs.carPreset?.takeIf { !prefs.carPresetAuto }?.name
                try {
                    com.yegorkapomidorka.headswap.support.CarPrints.record(this, p, chosen)
                } catch (e: Exception) {
                    AppLog.i("CARPRINT не запомнен: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            return
        }
        val name = getString(preset.titleRes)
        val aaPrefs = AaPrefs(this)
        if (!aaPrefs.recognizeCar(preset)) {
            if (aaPrefs.carPreset != preset) AppLog.i("BRIDGE ГУ похожа на ${preset.name}, но машина выбрана вручную (${aaPrefs.carPreset?.name}) - не меняю", true)
            return
        }
        AppLog.i("BRIDGE машина опознана: ${preset.name} (${p.label()}) - её настройки со следующего подключения", true)
        val open = PendingIntent.getActivity(
            this, 9, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = getString(R.string.car_recognized_text, name)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(getString(R.string.car_recognized_title, name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(CAR_NOTIF_ID, n)
    }

    /** HOG: телефон сел в машину или вышел - будильники намаза ставятся только в машине (PrayerAlarms). */
    private fun carStateChanged() {
        try {
            // HOG: «в машине» и на диск - переживает убийство процесса посреди поездки (ревью п.46)
            com.yegorkapomidorka.headswap.prayer.PrayerAlarms.rememberCar(this, CarLifeState.running || CarLifeState.carAuto)
            com.yegorkapomidorka.headswap.prayer.PrayerAlarms.reschedule(this)
        } catch (e: Exception) {
            AppLog.i("намаз: пересчёт будильников не прошёл: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * HOG (ADR 0085): сессия по воздуху закрылась - захват звука снимается, и всё, что играло в машине, ушло бы в динамик
     * телефона. Чужой плеер - через DesktopMusicPlayback (пауза и продолжение, когда рабочий стол вернулся), свой Коран и
     * азкары - здесь. Продолжаем только Коран и только если машина вернулась за [CarExitAudio.RESUME_WINDOW_MS].
     */
    private fun pauseCarAudio(desktop: Boolean) {
        if (desktop) {
            DesktopMusicPlayback.linkLost(this)
            // машина не вернулась за окно и отбой по Bluetooth не пришёл - продолжение чужого плеера тоже снимаем
            carAudioResumeUntil = SystemClock.elapsedRealtime() + CarExitAudio.RESUME_WINDOW_MS
            main.removeCallbacks(carAudioResumeExpiry)
            main.postDelayed(carAudioResumeExpiry, CarExitAudio.RESUME_WINDOW_MS)
        }
        val pp = com.yegorkapomidorka.headswap.prayer.PrayerPlayer
        if (pp.quranActive && !pp.quranPausedNow) {
            quranPausedByCloseAt = SystemClock.elapsedRealtime()
            AppLog.i("CAREXIT pause: сессия по воздуху закрылась - Коран на паузу", true)
            pp.control(this, pp.ACTION_Q_PAUSE)
        } else if (pp.adhkarActive) {
            AppLog.i("CAREXIT pause: сессия по воздуху закрылась - азкары на паузу", true)
            pp.control(this, pp.ACTION_Q_PAUSE)      // азкары короткие: после обрыва сами не продолжаем
        }
    }

    /**
     * Конец окна продолжения чужого плеера (elapsedRealtime). Handler считает uptime: в глубоком сне срок может опоздать,
     * зато по пробуждении он сработает сразу и только снимет продолжение (вреда нет). Повтор - если Handler поспешил.
     */
    private var carAudioResumeUntil = 0L
    private val carAudioResumeExpiry: Runnable = object : Runnable {
        override fun run() {
            if (!alive || session != null || carAudioResumeUntil == 0L) return
            val left = carAudioResumeUntil - SystemClock.elapsedRealtime()
            if (left > 0L) main.postDelayed(this, left) else forgetCarAudioResume("окно продолжения вышло")
        }
    }

    /** HOG (ADR 0085): машина снова приняла экран - продолжить Коран, который мы поставили на паузу при обрыве. */
    private fun resumeQuranAfterClose() {
        val at = quranPausedByCloseAt
        if (at == 0L) return
        quranPausedByCloseAt = 0L
        val pp = com.yegorkapomidorka.headswap.prayer.PrayerPlayer
        if (!CarExitAudio.resumeQuran(at, SystemClock.elapsedRealtime(), pp.quranActive, pp.quranPausedNow)) {
            AppLog.i("CAREXIT resume: Коран не продолжаю (окно вышло или сура уже не на паузе)", false)
            return
        }
        quranResumeDone = true      // автопродолжение с сохранённого места в этой сессии уже не нужно
        main.postDelayed({
            if (session != null && pp.quranActive && pp.quranPausedNow) {
                AppLog.i("CAREXIT resume: машина вернулась - Коран продолжаю", true)
                pp.control(this, pp.ACTION_Q_RESUME)
            }
        }, QURAN_RESUME_DELAY_MS)
    }

    /** HOG (ADR 0085): машина ушла по Bluetooth (отбой сработал) - поставленное нами на паузу больше не продолжаем. */
    private fun forgetCarAudioResume(why: String) {
        if (quranPausedByCloseAt != 0L) AppLog.i("CAREXIT car-gone: Коран остаётся на паузе ($why)", false)
        quranPausedByCloseAt = 0L
        carAudioResumeUntil = 0L
        main.removeCallbacks(carAudioResumeExpiry)
        if (!lastSessionWasUsb) DesktopMusicPlayback.cancelOwned(this, why)      // у кабеля своё продолжение после переподключения
    }

    /** HOG: Коран в этой сессии уже продолжали (или решили не продолжать). */
    private var quranResumeDone = false

    /** HOG: машина приняла экран - через несколько секунд продолжить Коран с места остановки (раз за сессию). */
    private fun scheduleQuranResume() {
        if (quranResumeDone) return
        quranResumeDone = true
        main.postDelayed({ resumeQuran() }, QURAN_RESUME_DELAY_MS)
    }

    private fun resumeQuran() {
        if (session == null) return
        val q = com.yegorkapomidorka.headswap.prayer.QuranPrefs(this)
        if (!q.autoResume) return
        if (com.yegorkapomidorka.headswap.prayer.PrayerPlayer.busy) {
            AppLog.i("Коран: при подключении уже что-то звучит - не продолжаю", true)
            return
        }
        if (q.lastKind == "HIFZ") {
            val page = com.yegorkapomidorka.headswap.prayer.HifzPrefs(this).page
            AppLog.i("Коран: при подключении продолжаю план заучивания со страницы $page", true)
            // только звук: мусхаф сам на экран не выходит, иначе прячет карту в начале поездки (лог 2026-11-22)
            com.yegorkapomidorka.headswap.prayer.PrayerPlayer.hifz(this, page, showOnCar = false)
        } else if (q.lastSurah in 1..com.yegorkapomidorka.headswap.quran.Quran.SURAHS) {
            AppLog.i("Коран: при подключении продолжаю суру ${q.lastSurah} с ${q.lastPosMs / 1000} с", true)
            com.yegorkapomidorka.headswap.prayer.PrayerPlayer.quran(this, q.lastSurah, q.lastPosMs, showOnCar = false)
        }
    }

    /** HOG: система просит память - в журнал (уровень и идёт ли сессия) и сброс буфера лога: следующим может быть убийство (ревью п.89). */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        WLog.ev(WLog.LINK, "trim-memory", "level" to level, "session" to (session != null))
        AppLog.flushNow()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(detachReceiver)
        } catch (_: Exception) {
        }
        stopRequested = true
        alive = false
        main.removeCallbacks(carAudioResumeExpiry)      // HOG (ADR 0085): старый срок не снимает состояние нового сервиса
        carbitProbe?.cancel()
        carbitProbe = null
        com.yegorkapomidorka.headswap.aa.PhoneSpeed.stop()
        autoMode = false
        cancelAutoOff()
        cancelHint()
        stopCarNet(CarNetEvent.DESTROY, "destroy")
        pendingTcp6?.abort()
        releaseWaitWake("destroy", close = true)
        btProbe.stop("сервис уничтожен")
        audioDiag.stop()
        if (desktopUsed) {
            cancelDesktopRecovery()
            desktopAudioImpl?.close()
            // HOG (ADR 0085): продолжение по воздуху не переживает сервис (иначе PLAY в поездке на следующий день)
            if (!lastSessionWasUsb) forgetCarAudioResume("сервис остановлен")
            DesktopMusicPlayback.serviceDestroyed(this, physicalUsbDetached)
        }
        session?.close("сервис уничтожен")
        host?.shutdown("сервис уничтожен")
        // HOG: мусхаф не должен звать ядро мёртвого моста (и держать его в памяти)
        com.yegorkapomidorka.headswap.quran.CarMushaf.onEnter = null
        com.yegorkapomidorka.headswap.quran.CarMushaf.onExit = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.yegorkapomidorka.headswap.STOP"
        /** Режим DESKTOP: показать рабочий стол (кнопка HOME для идущей сессии). Только к живой сессии, сервис сам не поднимает. */
        const val ACTION_DESKTOP_HOME = "com.yegorkapomidorka.headswap.DESKTOP_HOME"
        /** adb shell am startservice -a com.yegorkapomidorka.headswap.LAUNCHER_DEBUG --es area settings --es page music --es theme light --es map left */
        const val ACTION_LAUNCHER_DEBUG = "com.yegorkapomidorka.headswap.LAUNCHER_DEBUG"
        /** Беспровод (бета): ждать машину по Wi-Fi, ветка B (хотспот телефона + маяк). */
        const val ACTION_WIFI_B = "com.yegorkapomidorka.headswap.WIFI_B"
        /** Выбранная машина подключилась по Bluetooth (ACL_CONNECTED): ждать по Wi-Fi, пока она рядом. */
        const val ACTION_WIFI_B_AUTO = "com.yegorkapomidorka.headswap.WIFI_B_AUTO"
        /** Машина отключилась по Bluetooth (ACL_DISCONNECTED): через debounce снять ожидание. */
        const val ACTION_WIFI_B_AUTO_OFF = "com.yegorkapomidorka.headswap.WIFI_B_AUTO_OFF"
        /** HOG CarLink: экран «Подключаюсь к машине» на виду - запросить сеть машины сейчас. */
        const val ACTION_CAR_NET_FG = "com.hog.carlink.CAR_NET_FG"
        /** Отказ быстрее этого - не «сети нет», а «приложение не на экране». */
        private const val CAR_NET_INSTANT_MS = 2000L
        private const val CHANNEL = "bridge"
        private const val IDR_SPLICE_MS = 2000L             // период своего IDR в passthrough
        private const val NOTIF_ID = 1
        private const val HINT_NOTIF_ID = 2
        private const val USB_TO_AIR_NOTIF_ID = 5
        /** Пауза после конца USB-сессии перед ожиданием по воздуху: успеть увидеть переподключение аксессуара. */
        private const val USB_TO_AIR_MS = 3_000L
        private const val USB_TO_AIR_NOTIF_MS = 60_000L
        private const val BT_HINT_NOTIF_ID = 3
        private const val WIFI_OFF_NOTIF_ID = 4
        private const val DESKTOP_NOT_ACTIVATED_NOTIF_ID = 6

        /** Из UI (приложение на экране): startService, не startForegroundService, чтобы не требовать startForeground для команды без сессии. */
        fun requestDesktopHome(ctx: Context) {
            ctx.startService(Intent(ctx, BridgeService::class.java).setAction(ACTION_DESKTOP_HOME))
        }

        /** HOG: приложение на экране - запросить тип microphone (fallback AA-микрофона на телефон слышит не тишину). */
        const val ACTION_MIC_FG = "com.hog.carlink.MIC_FG"
        private const val MIC_NOTIF_ID = 7
        private const val BT_MEDIA_NOTIF_ID = 8
        private const val CAR_NOTIF_ID = 9
        private const val AA_SERVER_NOTIF_ID = 12
        /** HOG: сторож зависания AA - тишина дольше этого после ответа на Ping закрывает сессию (AapSession.liveness). */
        private const val AA_LIVENESS_MS = 10_000L
        private const val AA_SERVER_CHANNEL = "aa_server"
        private const val AA_PACKAGE = "com.google.android.projection.gearhead"
        private const val AA_SETTINGS_ACTIVITY = "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity"
        /** Пауза после START машины: AA успевает поднять звук, ГУ - переключиться на CarLife. */
        private const val QURAN_RESUME_DELAY_MS = 6_000L

        /** Сервис идёт с типом microphone: микрофон телефона в фоне не глушится. */
        @Volatile var micTyped = false
            private set

        /** MainActivity.onResume: мост жив, а типа microphone нет - запросить сейчас, пока приложение на экране. */
        fun requestMicType(ctx: Context) {
            if (!alive || micTyped) return
            if (AaPrefs(ctx).micMode == MicMode.CAR) return
            if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try {
                ctx.startService(Intent(ctx, BridgeService::class.java).setAction(ACTION_MIC_FG))
            } catch (e: Exception) {
                AppLog.e("сервис: запрос типа microphone", e)
            }
        }

        /** HOG (01 R10): ACTION_MIC_FG пришёл с кнопки уведомления (startForegroundService), а не из MainActivity. */
        private const val EXTRA_FROM_NOTIF = "from_notif"

        /**
         * AA просит микрофон, ГУ не шлёт звук, а телефонный заглушен системой: сказать, как включить.
         * HOG (обзор 12-12, 01 R10): кнопка «تفعيل الميكروفون» - нажатие на уведомление само даёт право на тип microphone
         * (исключение while-in-use), открывать приложение за рулём не нужно. Касание текста по-прежнему открывает приложение.
         */
        fun micMutedHint(ctx: Context) {
            if (micTyped) return
            val open = PendingIntent.getActivity(
                ctx, 7, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val enable = PendingIntent.getForegroundService(
                ctx, 17, Intent(ctx, BridgeService::class.java).setAction(ACTION_MIC_FG).putExtra(EXTRA_FROM_NOTIF, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_headswap)
                .setContentTitle(ctx.getString(R.string.mic_muted_title))
                .setContentText(ctx.getString(R.string.mic_muted_text))
                .setStyle(Notification.BigTextStyle().bigText(ctx.getString(R.string.mic_muted_text)))
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.mic_enable_action), enable).build())
                .setAutoCancel(true)
                .build()
            ctx.getSystemService(NotificationManager::class.java).notify(MIC_NOTIF_ID, n)
        }

        /** Сервис создан и не уничтожен (один процесс): ресиверу ACL незачем будить пустой сервис ради отбоя. */
        @Volatile var alive = false
            private set
        /** debug tcp6: сколько ждать все 6 сокетов ГУ. */
        private const val TCP6_WAIT_MS = 60_000L
        /** Ветка B: сколько маячить и ждать ГУ (человек включает хотспот и открывает CarLife на ГУ). */
        private const val WIFI_B_WAIT_MS = 10 * 60_000L
        /** HOG: как часто пересматривать хотспот телефона для маяка, пока телефон в сети машины. */
        private const val HOSTED_CACHE_MS = 10_000L
        /** Пауза перед новым ожиданием после обрыва беспроводной сессии. */
        private const val WIFI_B_REARM_MS = 1_500L
        /** Повторное ожидание машины, пока активация с телефона ещё идёт (ADR 0071). */
        private const val ACTIVATION_REARM_MS = 10_000L
        /** ADR 0081: доступ не активирован в новой сети машины - ждём человека с телефоном, машину не дёргаем. */
        private const val NEW_NET_REARM_MS = 60_000L
        /** Авторежим: сколько ждать нового ACL_CONNECTED после ACL_DISCONNECTED, прежде чем гасить ожидание. */
        private const val AUTO_OFF_RECHECK_MS = 1_000L
        /** HOG: запас wake lock сверх срока отбоя ([AutoOffPolicy.debounceMs] или откладывания). */
        private const val AUTO_OFF_WAKE_MARGIN_MS = 10_000L
        private const val SESSION_WAKE_MS = 4 * 60 * 60 * 1000L
        private const val SESSION_WAKE_RENEW_MS = 60 * 60 * 1000L
        /** Авторежим: через сколько ожидания без 6/6 показать подсказку про Wi-Fi. */
        private const val AUTO_HINT_MS = 30_000L
    }
}
