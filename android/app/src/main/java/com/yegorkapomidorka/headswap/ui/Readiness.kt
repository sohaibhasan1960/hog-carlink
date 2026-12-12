package com.yegorkapomidorka.headswap.ui

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.link.car.CarProfile
import com.yegorkapomidorka.headswap.link.car.CarWifi
import com.yegorkapomidorka.headswap.dex.DelegatedDesktopAccess

/** Всё, что надо включить перед поездкой: порядок, тексты, автоопределение «уже сделано». Общее для онбординга и чеклиста. */
enum class StepId(val key: String) {
    /** Первый шаг: Android Auto или свой лаунчер. Дальше путь зависит от выбора (OnboardingPath). */
    MODE("mode"),

    /** Только для своего лаунчера: режим разработчика Android (нужен «Отладке по Wi-Fi»). */
    DEVMODE("devmode"),

    /** Только для своего лаунчера: активация Headswap через «Отладку по Wi-Fi» (PhoneActivationBlock). */
    ACTIVATE("activate"),
    AA_DEV("aa_dev"),
    AA_UNKNOWN("aa_unknown"),
    AUTOSTART("autostart"),
    NOTIF("notif"),
    BACKGROUND("background"),
    MIC("mic"),
    BLUETOOTH("bluetooth"),
    LOCATION("location"),
    FIRST("first"),

    /** Выбор машины: проверенные сообществом настройки (CarPreset). Последний шаг; опытные пропускают. */
    CAR("car"),

    /** HOG CarLink: Wi-Fi машины (SSID и пароль): телефон входит в её точку доступа сам. */
    CAR_WIFI("car_wifi"),

    /** HOG CarLink: машина по Bluetooth (CDM) и «Устройства поблизости»: автозапуск, когда машина включилась. */
    CAR_PICK("car_pick"),

    /** HOG CarLink (03 R4): как машина подключается - сеть машины, хотспот телефона, Wi-Fi Direct или кабель (ConnKind). */
    CONN("conn"),

    /** HOG CarLink (03 R5): ACCESS_LOCAL_NETWORK на Android 17+, до шага сети машины. */
    LOCAL_NET("local_net"),

    /** HOG CarLink (01 R5 / 03 R6 м2): проверка пробуждения в режиме установки - экран погашен, Bluetooth переподключён, приложение встало само. */
    WAKE("wake"),

    /** HOG CarLink (03 R1): «Проверить подключение» - полное рукопожатие с сервером ГУ (AaServerCheck, ADR 0003). */
    TRY("try"),
}

/**
 * Тексты шага - id ресурсов (hint/extra могут отсутствовать). Тело шага - либо пронумерованный список (string-array [list]),
 * либо абзац ([body], шаг выбора машины). В строки превращает UI: ctx.getString, список - через [listItems].
 */
class StepInfo(
    val id: StepId,
    val title: Int,
    val list: Int?,
    val body: Int?,
    val hint: Int?,
    val primary: Int,
    val extra: Int?,
    val skip: Int,
    /** Короткое название для чеклиста. */
    val short: Int,
) {
    /** Пункты списка; на шаге фона пункты про «Автозапуск» (3-4) есть только на Xiaomi, на Honor - свои про «Запуск приложений». */
    fun listItems(ctx: Context, xiaomi: Boolean = Readiness.isXiaomi()): List<String> {
        val all = list?.let { ctx.resources.getStringArray(it).toList() } ?: return emptyList()
        if (id == StepId.BACKGROUND && Readiness.isHonor()) return all.take(2) + ctx.resources.getStringArray(R.array.step_background_honor_list)
        if (id == StepId.BACKGROUND && Readiness.isSamsung()) return all.take(2) + ctx.resources.getStringArray(R.array.step_background_samsung_list)
        return if (id == StepId.BACKGROUND && !xiaomi) all.take(2) else all
    }
}

object Readiness {
    val STEPS: List<StepInfo> = listOf(
        StepInfo(
            StepId.AA_DEV, R.string.step_aa_dev_title, R.array.step_aa_dev_list, null, null,
            R.string.step_aa_dev_primary, null, R.string.onb_skip, R.string.step_aa_dev_short,
        ),
        StepInfo(
            StepId.AA_UNKNOWN, R.string.step_aa_unknown_title, R.array.step_aa_unknown_list, null, R.string.step_aa_unknown_hint,
            R.string.step_aa_unknown_primary, null, R.string.onb_skip, R.string.step_aa_unknown_short,
        ),
        StepInfo(
            StepId.AUTOSTART, R.string.step_autostart_title, R.array.step_autostart_list, null, R.string.step_autostart_hint,
            R.string.step_autostart_primary, null, R.string.onb_skip, R.string.step_autostart_short,
        ),
        StepInfo(
            StepId.NOTIF, R.string.step_notif_title, R.array.step_notif_list, null, R.string.step_notif_hint,
            R.string.onb_allow, null, R.string.onb_later, R.string.step_notif_short,
        ),
        StepInfo(
            StepId.BACKGROUND, R.string.step_background_title, R.array.step_background_list, null, null,
            R.string.step_background_primary, R.string.step_background_extra, R.string.onb_already_done, R.string.step_background_short,
        ),
        StepInfo(
            StepId.MIC, R.string.step_mic_title, R.array.step_mic_list, null, R.string.step_mic_hint,
            R.string.onb_allow, null, R.string.onb_later, R.string.step_mic_short,
        ),
        StepInfo(
            StepId.BLUETOOTH, R.string.step_bluetooth_title, R.array.step_bluetooth_list, null, R.string.step_bluetooth_hint,
            R.string.step_bluetooth_primary, null, R.string.onb_already_done, R.string.step_bluetooth_short,
        ),
        StepInfo(
            StepId.LOCATION, R.string.step_location_title, R.array.step_location_list, null, R.string.step_location_hint,
            R.string.step_location_primary, null, R.string.onb_already_done, R.string.step_location_short,
        ),
        // HOG CarLink (обзор 12-12, 03 R4, ADR 0045): вопрос «как подключается машина» и шаги этого способа. Кабель снова
        // со своим шагом «Первое подключение по USB»; «Какая у вас машина» - в Настройках › Дополнительно (03 R3).
        // Видео по умолчанию - под ГУ ID.6 (ADR 0018), а не 800x480, как было написано здесь раньше.
        StepInfo(
            StepId.CONN, R.string.step_conn_title, null, R.string.step_conn_body, R.string.step_conn_hint,
            R.string.onb_next, null, R.string.onb_back, R.string.step_conn_short,
        ),
        StepInfo(
            StepId.LOCAL_NET, R.string.step_local_net_title, R.array.step_local_net_list, null, R.string.step_local_net_hint,
            R.string.onb_allow, null, R.string.onb_later, R.string.step_local_net_short,
        ),
        StepInfo(
            StepId.CAR_WIFI, R.string.step_car_wifi_title, null, R.string.step_car_wifi_body, R.string.step_car_wifi_hint,
            R.string.step_car_wifi_primary, null, R.string.onb_later, R.string.step_car_wifi_short,
        ),
        StepInfo(
            StepId.CAR_PICK, R.string.step_car_pick_title, R.array.step_car_pick_list, null, R.string.step_car_pick_hint,
            R.string.step_car_pick_primary, null, R.string.onb_later, R.string.step_car_pick_short,
        ),
        StepInfo(
            StepId.FIRST, R.string.step_first_title, R.array.step_first_list, null, R.string.step_first_hint,
            R.string.step_first_primary, null, R.string.onb_back, R.string.step_first_short,
        ),
        StepInfo(
            StepId.WAKE, R.string.step_wake_title, R.array.step_wake_list, null, R.string.step_wake_hint,
            R.string.step_wake_primary, null, R.string.onb_later, R.string.step_wake_short,
        ),
        StepInfo(
            StepId.TRY, R.string.step_try_title, null, R.string.step_try_body, null,
            R.string.step_try_primary, null, R.string.onb_later, R.string.step_try_short,
        ),
    )

    /** Шаги выбора режима и пути лаунчера: в [STEPS] их нет, чтобы чеклист и путь Android Auto остались прежними. */
    val EXTRA_STEPS: List<StepInfo> = listOf(
        StepInfo(
            StepId.MODE, R.string.step_mode_title, null, R.string.step_mode_subtitle, null,
            R.string.step_mode_primary, null, R.string.onb_back, R.string.step_mode_short,
        ),
        StepInfo(
            StepId.DEVMODE, R.string.step_devmode_title, R.array.step_devmode_list, null, R.string.step_devmode_hint,
            R.string.step_devmode_primary, null, R.string.onb_already_done, R.string.step_devmode_short,
        ),
        // заголовок и кнопки рисует PhoneActivationBlock; список и подсказку блок берёт отсюда
        StepInfo(
            StepId.ACTIVATE, R.string.pa_title, R.array.step_activate_list, null, R.string.step_activate_hint,
            R.string.pa_button, null, R.string.onb_later, R.string.step_activate_short,
        ),
        // HOG CarLink (03 R3): выбор машины вручную - только из Настроек (не в пути онбординга)
        StepInfo(
            StepId.CAR, R.string.step_car_title, null, R.string.step_car_body, null,
            R.string.step_car_apply, null, R.string.onb_back, R.string.step_car_short,
        ),
    )

    fun info(id: StepId): StepInfo = STEPS.firstOrNull { it.id == id } ?: EXTRA_STEPS.first { it.id == id }

    /** Honor/Huawei (MagicOS, EMUI): «Запуск приложений» вручную, иначе система гасит фон и автозапуск. */
    fun isHonor(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        return m.contains("honor") || m.contains("huawei")
    }

    /** HOG CarLink: Samsung (One UI) усыпляет фон сам, нужен список «Приложения, которые никогда не спят». */
    fun isSamsung(): Boolean = Build.MANUFACTURER.lowercase().contains("samsung")

    /** У прошивки свой экран фона, который вручную не проверить: Xiaomi, Honor/Huawei, Samsung. */
    fun needsVendorBackground(): Boolean = isXiaomi() || isHonor() || isSamsung()

    fun isXiaomi(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
    }

    /** true/false - определено автоматически; null - определить нельзя (только ручная отметка «Уже сделано»). */
    fun auto(ctx: Context, id: StepId): Boolean? = when (id) {
        StepId.NOTIF -> ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        StepId.MIC -> ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        StepId.BACKGROUND -> batteryOk(ctx)
        StepId.CAR -> if (AaPrefs(ctx).carPreset != null) true else null      // пропуск - ручная отметка
        StepId.CAR_WIFI -> CarWifi(ctx).isSet
        StepId.CAR_PICK -> CarProfile(ctx).isSet && carBtGranted(ctx)
        StepId.LOCAL_NET -> localNetGranted(ctx)
        StepId.TRY -> SetupPrefs(ctx).tryOk.takeIf { it }      // не проверяли или не прошло - отметки вручную нет, только проверка
        StepId.WAKE -> SetupPrefs(ctx).wakeOk.takeIf { it }
        StepId.CONN -> SetupPrefs(ctx).connAnswered.takeIf { it }
        StepId.DEVMODE -> devSettingsEnabled(ctx)
        StepId.ACTIVATE -> DelegatedDesktopAccess.isReady(ctx)
        StepId.LOCATION -> try {
            ctx.getSystemService(LocationManager::class.java).isLocationEnabled
        } catch (_: Exception) {
            null
        }
        else -> null
    }

    /** ACCESS_LOCAL_NETWORK (Android 17+); ниже - разрешения нет, сеть открыта. */
    fun localNetGranted(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < OnboardingPath.LOCAL_NET_SDK ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    /** Шаги Android Auto, у которых «Пропустить» - не «Сделано» (03 R2): их выполнение проверить нельзя. */
    val AA_MANUAL = setOf(StepId.AA_DEV, StepId.AA_UNKNOWN, StepId.AUTOSTART)

    fun carBtGranted(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    /** Режим разработчика включён (семь нажатий на «Номер сборки»). */
    fun devSettingsEnabled(ctx: Context): Boolean =
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    fun batteryOk(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    /** Выполнено: автоопределение, а где его нет - ручная отметка. Фон на Xiaomi требует ещё и ручной отметки. */
    fun isDone(ctx: Context, id: StepId): Boolean {
        val ui = UiPrefs(ctx)
        if (id == StepId.BACKGROUND) return batteryOk(ctx) && (!needsVendorBackground() || ui.isManualDone(id.key))
        return auto(ctx, id) ?: ui.isManualDone(id.key)
    }

    // --- действия кнопок ---

    fun appDetails(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun requestIgnoreBattery(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            AppLog.e("не открыть запрос исключения из оптимизации батареи", e)
            try {
                ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                appDetails(ctx)
            }
        }
    }

    /** Автозапуск Xiaomi (Безопасность); не вышло - карточка приложения. */
    fun openXiaomiAutostart(ctx: Context) {
        try {
            ctx.startActivity(
                Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            AppLog.i("автозапуск Xiaomi не открылся (${e.javaClass.simpleName}), открываю карточку приложения")
            try {
                appDetails(ctx)
            } catch (e2: Exception) {
                AppLog.e("не открыть карточку приложения", e2)
            }
        }
    }

    /**
     * HOG CarLink: «Запуск приложений» Honor/Huawei (ручное управление: автозапуск, вторичный запуск, работа в фоне).
     * Экран у прошивок разный: пробуем известные, иначе карточка приложения.
     */
    fun openHonorLaunch(ctx: Context) {
        val known = listOf(
            "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
        )
        for ((pkg, cls) in known) {
            try {
                ctx.startActivity(Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
        AppLog.i("«Запуск приложений» Honor не открылся, открываю карточку приложения")
        appDetails(ctx)
    }

    /**
     * HOG CarLink: батарея Samsung («Обслуживание устройства» › «Батарея»), оттуда «Ограничения фона» ›
     * «Приложения, которые никогда не спят». Экран у версий One UI разный: пробуем известные, иначе карточка приложения.
     */
    fun openSamsungBattery(ctx: Context) {
        val known = listOf(
            "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
            "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
            "com.samsung.android.sm" to "com.samsung.android.sm.ui.battery.BatteryActivity",
        )
        for ((pkg, cls) in known) {
            try {
                ctx.startActivity(Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
        AppLog.i("батарея Samsung не открылась, открываю карточку приложения")
        appDetails(ctx)
    }

    /** Экран фона своей прошивки (кнопка после снятия ограничения батареи). */
    fun openVendorBackground(ctx: Context) = when {
        isHonor() -> openHonorLaunch(ctx)
        isSamsung() -> openSamsungBattery(ctx)
        else -> openXiaomiAutostart(ctx)
    }

    fun openLocationSettings(ctx: Context) = openSettings(ctx, Settings.ACTION_LOCATION_SOURCE_SETTINGS)

    fun openBluetoothSettings(ctx: Context) = openSettings(ctx, Settings.ACTION_BLUETOOTH_SETTINGS)

    /** «О телефоне»: там «Номер сборки». */
    fun openDeviceInfo(ctx: Context) = openSettings(ctx, Settings.ACTION_DEVICE_INFO_SETTINGS)

    private fun openSettings(ctx: Context, action: String) {
        try {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            AppLog.e("не открыть $action", e)
        }
    }
}

/**
 * HOG CarLink (обзор 12-12, 01 R4): проверка готовности при каждом появлении машины ([com.yegorkapomidorka.headswap.link.car.CarTrigger.near]).
 * Состояние «Ограничено» в батарее (isBackgroundRestricted) не даёт поднять основную службу из фона, будильники и
 * BOOT_COMPLETED - а приложение его не видело. Строка `WL trigger readiness …` на каждое появление (не чаще раза в
 * [MIN_GAP_MS]: ACL и CDM приходят вместе), и одно уведомление, пока приложение ограничено.
 */
object BackgroundCheck {
    /** android.app.usage.UsageStatsManager.STANDBY_BUCKET_RESTRICTED. */
    const val BUCKET_RESTRICTED = 45
    const val MIN_GAP_MS = 60_000L
    const val NOTIF_ID = 7330

    class State(val batteryExempt: Boolean, val restricted: Boolean, val bucket: Int, val cdm: Boolean?)

    /** «Ограничено»: сам флаг или корзина RESTRICTED. Чистая логика. */
    fun limited(s: State): Boolean = s.restricted || s.bucket >= BUCKET_RESTRICTED

    /** Имя корзины для WL. */
    fun bucketName(b: Int): String = when {
        b <= 0 -> "unknown"
        b <= 5 -> "exempted"
        b <= 10 -> "active"
        b <= 20 -> "working"
        b <= 30 -> "frequent"
        b <= 40 -> "rare"
        b <= 45 -> "restricted"
        else -> "never"
    }

    /** Уведомлять ли: ограничено и в этот раз ещё не уведомляли ([notified] сбрасывается, когда ограничение снято). */
    fun shouldNotify(s: State, notified: Boolean): Boolean = limited(s) && !notified

    @Volatile private var lastAt = 0L

    fun read(ctx: android.content.Context): State {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        val usm = ctx.getSystemService(android.app.usage.UsageStatsManager::class.java)
        val cdm: Boolean? = try {
            val m = ctx.getSystemService(android.companion.CompanionDeviceManager::class.java)
            if (Build.VERSION.SDK_INT >= 33) m.myAssociations.isNotEmpty() else @Suppress("DEPRECATION") m.associations.isNotEmpty()
        } catch (_: Exception) {
            null
        }
        return State(
            batteryExempt = try { Readiness.batteryOk(ctx) } catch (_: Exception) { false },
            restricted = try { am.isBackgroundRestricted } catch (_: Exception) { false },
            bucket = try { usm.appStandbyBucket } catch (_: Exception) { 0 },
            cdm = cdm,
        )
    }

    /** Машина рядом: записать в WL и, если ограничено, один раз сказать человеку. */
    fun onCarNear(ctx: android.content.Context, source: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastAt != 0L && now - lastAt < MIN_GAP_MS) return
        lastAt = now
        try {
            val s = read(ctx)
            com.yegorkapomidorka.headswap.link.diag.WLog.ev(
                com.yegorkapomidorka.headswap.link.diag.WLog.TRIGGER, "readiness", "src" to source,
                "battery" to if (s.batteryExempt) "exempt" else "optimized", "restricted" to s.restricted,
                "bucket" to bucketName(s.bucket), "cdm" to (s.cdm?.toString() ?: "?"),
            )
            // HOG (ADR 0040): та же готовность в формате сводки поездки (только числа и 0/1)
            com.yegorkapomidorka.headswap.link.diag.WLog.ev(
                "trip", "ready", "batOpt" to if (s.batteryExempt) 0 else 1, "bgRestricted" to if (s.restricted) 1 else 0,
                "bucket" to s.bucket, "cdm" to if (s.cdm == true) 1 else 0,
            )
            val sp = ctx.applicationContext.getSharedPreferences("hog_readiness", android.content.Context.MODE_PRIVATE)
            val notified = sp.getBoolean("restricted_notified", false)
            if (!limited(s)) {
                if (notified) sp.edit().putBoolean("restricted_notified", false).apply()
                return
            }
            if (!shouldNotify(s, notified)) return
            notifyRestricted(ctx)
            sp.edit().putBoolean("restricted_notified", true).apply()
        } catch (e: Exception) {
            AppLog.e("проверка готовности при появлении машины", e)
        }
    }

    private fun notifyRestricted(ctx: android.content.Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // тот же канал, что у службы моста: служба могла ни разу не подняться (ограничение как раз мешает)
        nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel_bridge), NotificationManager.IMPORTANCE_LOW))
        val open = android.app.PendingIntent.getActivity(
            ctx, NOTIF_ID,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = ctx.getString(R.string.ready_restricted_text)
        val n = android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(ctx.getString(R.string.ready_restricted_title))
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(android.app.Notification.Action.Builder(null, ctx.getString(R.string.ready_restricted_open), open).build())
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, n)
        com.yegorkapomidorka.headswap.link.diag.WLog.ev(com.yegorkapomidorka.headswap.link.diag.WLog.TRIGGER, "readiness-notify", "why" to "restricted")
    }

    private const val CHANNEL = "bridge"
}
