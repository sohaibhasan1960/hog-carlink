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
 * отладку, войдёт по сохранённому ключу и выключит её ([WirelessDebugAuto]). Без нажатия отладку не открываем.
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
        if (show) post(app) else cancel(app)
    }

    fun cancel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(ID)

    private fun post(ctx: Context) {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.pa_prompt_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        // явный intent только нашему неэкспортированному сервису; нажатие в шторке разрешает запуск сервиса переднего плана
        val start = PendingIntent.getForegroundService(ctx, ID, PhoneActivationService.intent(ctx, PhoneActivationService.ACTION_START), immutable)
        val open = PendingIntent.getActivity(ctx, ID,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), immutable)
        val text = ctx.getString(R.string.pa_prompt_text)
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
