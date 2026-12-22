package com.yegorkapomidorka.headswap.dex

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.aa.BridgeMode

/**
 * HOG CarLink (ADR 0071): активация слетает после перезагрузки телефона и обновления приложения, а узнаёт об этом
 * человек только в машине. Здесь - уведомление с одной кнопкой «Активировать»: приложение само включит беспроводную
 * отладку, войдёт по сохранённому ключу и выключит её ([WirelessDebugAuto]). С поправки 2026-12-22 после загрузки и
 * обновления сначала пробуем то же самое тихо, в знакомой сети ([silentStart]); кнопка - запасной путь.
 */
internal object ActivationPrompt {
    private const val CHANNEL = "phone_activation_prompt"
    private const val ID = 7106

    /** Показываем, только когда одно нажатие действительно доведёт до конца: без кода и без похода в настройки. */
    fun shouldPrompt(desktopMode: Boolean, ready: Boolean, paired: Boolean, selfSwitch: Boolean, busy: Boolean): Boolean =
        desktopMode && !ready && paired && selfSwitch && !busy

    fun check(ctx: Context, why: String) {
        val app = ctx.applicationContext
        val desktop = BridgeMode.effective(AaPrefs(app).bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP
        val paired = PhoneActivationState(app).paired && PhoneAdb.hasIdentity(app)
        val show = shouldPrompt(desktop, DelegatedDesktopAccess.isReady(app), paired, WirelessDebugAuto.selfSwitch(app), PhoneActivation.busy)
        AppLog.i("PHONE prompt why=$why show=$show desktop=$desktop paired=$paired")
        if (!show) return cancel(app)
        // HOG (ADR 0071, поправка 2026-12-22): сначала тихо сами, в знакомой сети и пока телефон не в машине.
        // Уведомление - только если тихая попытка не пошла или не удалась (PhoneActivationService.homeFailed)
        if (why == "boot" || why == "update") {
            waitWifi(app)
            if (silentStart(app, why)) return
        }
        post(app)
    }

    /**
     * Тихая активация дома: та же, что из машины, но без счётчика машины и без возобновления ожидания машины.
     * Не трогаем идущую сессию с машиной и звучащий азан/Коран: активация перезапускает процесс.
     */
    fun silentAllowed(desktop: Boolean, ready: Boolean, paired: Boolean, selfSwitch: Boolean, busy: Boolean,
                      knownNet: Boolean, wifi: Boolean, carSession: Boolean, playing: Boolean): Boolean =
        shouldPrompt(desktop, ready, paired, selfSwitch, busy) && knownNet && wifi && !carSession && !playing

    private fun silentStart(app: Context, why: String): Boolean {
        val desktop = BridgeMode.effective(AaPrefs(app).bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP
        val paired = PhoneActivationState(app).paired && PhoneAdb.hasIdentity(app)
        val known = WirelessDebugAuto.knownNetNow(app)
        val wifi = PhoneAdb.wifiAvailable(app)
        // сессия может ещё не подняться в свежем процессе: машина рядом по Bluetooth - тоже «в машине» (ревью 74, ж2)
        val car = com.yegorkapomidorka.headswap.BridgeService.alive || carNear(app)
        val playing = com.yegorkapomidorka.headswap.prayer.PrayerPlayer.busy
        val ok = silentAllowed(desktop, DelegatedDesktopAccess.isReady(app), paired, WirelessDebugAuto.selfSwitch(app),
            PhoneActivation.busy, known, wifi, car, playing)
        AppLog.i("PHONE silent why=$why ok=$ok known=$known wifi=$wifi car=$car playing=$playing net=${WirelessDebugAuto.netTag(app)}")
        if (!ok) return false
        prefs(app).edit().putLong(PREF_HOME_AT, System.currentTimeMillis()).commit()
        return runCatching { PhoneActivation.start(app, auto = true, home = true); true }
            .onFailure { AppLog.i("PHONE silent start failed ${it.javaClass.simpleName}") }.getOrDefault(false)
    }

    /** После загрузки Wi-Fi поднимается через секунды: ждём до [WIFI_WAIT_MS] внутри окна приёмника. */
    private fun waitWifi(app: Context) {
        val until = android.os.SystemClock.elapsedRealtime() + WIFI_WAIT_MS
        while (!PhoneAdb.wifiAvailable(app) && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(1_000)
    }

    // окно запуска сервиса из BOOT_COMPLETED/MY_PACKAGE_REPLACED короткое: долго ждать Wi-Fi нельзя (ревью 74, н3)
    private const val WIFI_WAIT_MS = 10_000L
    private const val PREF_HOME_AT = "home_at"
    /** Запускатель дорабатывает до ~29 с после перезапуска (WirelessDebugAuto.OFF_DELAY_MS): ждём чуть дольше. */
    private const val AFTER_RESTART_MS = 45_000L
    private const val HOME_FRESH_MS = 3 * 60_000L

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("activation_prompt", Context.MODE_PRIVATE)

    private fun carNear(app: Context): Boolean {
        val mac = com.yegorkapomidorka.headswap.link.car.CarProfile(app).btMac ?: return false
        val latch = java.util.concurrent.CountDownLatch(1)
        var near = false
        runCatching { com.yegorkapomidorka.headswap.link.bt.CarBtState.check(app, mac) { near = it; latch.countDown() } }
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return near
    }

    /**
     * Новый процесс после тихой попытки (ревью 74, ж1): `am instrument` убивает старый процесс вместе с уведомлениями,
     * и неудача запускателя иначе осталась бы без следа. Доступа нет через [AFTER_RESTART_MS] - одна кнопка.
     */
    fun afterRestart(ctx: Context) {
        val app = ctx.applicationContext
        val at = prefs(app).getLong(PREF_HOME_AT, 0L)
        val now = System.currentTimeMillis()
        if (at <= 0) return
        if (now < at || now - at > HOME_FRESH_MS) { prefs(app).edit().remove(PREF_HOME_AT).apply(); return }
        Thread({
            runCatching { Thread.sleep(AFTER_RESTART_MS) }
            prefs(app).edit().remove(PREF_HOME_AT).apply()
            val ready = runCatching { DelegatedDesktopAccess.isReady(app) }.getOrDefault(false)
            AppLog.i("PHONE silent after-restart ready=$ready")
            if (!ready && !PhoneActivation.busy) post(app)
        }, "pa-after-restart").start()
    }

    /** Тихая попытка дома не удалась: одна кнопка, как раньше; [allowNet] - Android не доверяет этой сети. */
    fun homeFailed(ctx: Context, allowNet: Boolean) {
        AppLog.i("PHONE silent failed allowNet=$allowNet")
        prefs(ctx).edit().remove(PREF_HOME_AT).apply()
        post(ctx.applicationContext, allowNet)
    }

    fun cancel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(ID)

    private fun post(ctx: Context, allowNet: Boolean = false) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.pa_prompt_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        // явный intent только нашему неэкспортированному сервису; нажатие в шторке разрешает запуск сервиса переднего плана
        val start = PendingIntent.getForegroundService(ctx, ID, PhoneActivationService.intent(ctx, PhoneActivationService.ACTION_START), immutable)
        val open = PendingIntent.getActivity(ctx, ID,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), immutable)
        val text = ctx.getString(if (allowNet) R.string.pa_prompt_allow_net else R.string.pa_prompt_text)
        manager.notify(ID, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(ctx.getString(R.string.pa_prompt_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat_headswap),
                ctx.getString(R.string.pa_prompt_action), start).build())
            .build())
    }

    /** Перезагрузка телефона и обновление приложения. Не экспортирован: системные рассылки доходят и так. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            val pending = goAsync()
            Thread({
                try { runCatching { check(context, if (intent.action == Intent.ACTION_BOOT_COMPLETED) "boot" else "update") } }
                finally { pending.finish() }
            }, "pa-prompt").start()
        }
    }
}
