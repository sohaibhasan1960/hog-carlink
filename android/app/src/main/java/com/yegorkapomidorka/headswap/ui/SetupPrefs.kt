package com.yegorkapomidorka.headswap.ui

import android.content.Context
import android.os.Build
import com.yegorkapomidorka.headswap.AppLog

/**
 * HOG CarLink (обзор 12-12, 03 R4, ADR 0045): как машина подключается к телефону. Ответ человека на шаге «كيف تتصل سيارتك؟»;
 * от него зависит хвост онбординга (OnboardingPath). Хранится отдельно от CarProfile.connMode: тот выучивается сам по
 * поведению ГУ и управляет запросом сети машины, этот - только выбор шагов.
 */
enum class ConnKind(val key: String) {
    /** Своя сеть Wi-Fi машины (ID.6): телефон входит в неё сам. Значение по умолчанию: прежний путь онбординга. */
    CAR_WIFI("car_wifi"),

    /** Хотспот телефона: машина входит в сеть телефона. */
    HOTSPOT("hotspot"),

    /** Bluetooth и Wi-Fi Direct (Mazda и др.): ГУ сама присылает данные своей группы. */
    WIFI_DIRECT("wifi_direct"),

    /** Кабель USB. */
    CABLE("cable");

    val wireless: Boolean get() = this != CABLE

    companion object {
        val DEFAULT = CAR_WIFI
        fun parse(s: String?): ConnKind = values().firstOrNull { it.key == s } ?: DEFAULT
    }
}

/**
 * HOG CarLink: состояние онбординга, которого нет в UiPrefs: ответ «как подключается машина», «пропущено» отдельно от
 * «сделано» (03 R2), итог «Проверить подключение» (03 R1) и проверки пробуждения (01 R5 / 03 R6 м2). Ручные отметки
 * manual_* остаются в UiPrefs как были.
 */
class SetupPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("hog_setup", Context.MODE_PRIVATE)

    var conn: ConnKind
        get() = ConnKind.parse(sp.getString("conn", null))
        set(v) = sp.edit().putString("conn", v.key).apply()

    /** Ответ на вопрос о подключении уже дан (иначе действует [ConnKind.DEFAULT], но шаг не выполнен). */
    val connAnswered: Boolean get() = sp.contains("conn")

    fun isSkipped(key: String): Boolean = sp.getBoolean("skipped_$key", false)

    fun setSkipped(key: String, v: Boolean) = sp.edit().putBoolean("skipped_$key", v).apply()

    /** Шаг Android Auto открыт хотя бы раз: после возврата кнопка «Сделал». */
    fun isOpened(key: String): Boolean = sp.getBoolean("opened_$key", false)

    fun setOpened(key: String) = sp.edit().putBoolean("opened_$key", true).apply()

    /** Итог последней «Проверки подключения»: ProbeResult.name или отказ; null - не проверяли. */
    var tryResult: String?
        get() = sp.getString("try_result", null)
        set(v) = sp.edit().putString("try_result", v).putLong("try_at", System.currentTimeMillis()).apply()

    val tryOk: Boolean get() = tryResult == "ALIVE"

    /** Проверка пробуждения: начата (мс, wall clock), машина появилась (мс) и служба поднялась ли. */
    var wakeArmedAt: Long
        get() = sp.getLong("wake_armed", 0L)
        set(v) = sp.edit().putLong("wake_armed", v).apply()

    val wakeOk: Boolean get() = sp.getBoolean("wake_ok", false)

    fun setWakeResult(ok: Boolean) = sp.edit().putBoolean("wake_ok", ok).apply()

    val lastNearAt: Long get() = sp.getLong("near_at", 0L)
    val lastNearStarted: Boolean get() = sp.getBoolean("near_started", false)
    val lastNearSource: String? get() = sp.getString("near_src", null)

    companion object {
        /**
         * CarTrigger.near: машина рядом и служба запущена (или нет). Для проверки пробуждения: человек гасит экран,
         * переподключает Bluetooth, и приложение должно подняться само.
         */
        fun noteCarNear(ctx: Context, source: String, started: Boolean) {
            try {
                ctx.applicationContext.getSharedPreferences("hog_setup", Context.MODE_PRIVATE).edit()
                    .putLong("near_at", System.currentTimeMillis()).putBoolean("near_started", started).putString("near_src", source).apply()
            } catch (e: Exception) {
                AppLog.e("онбординг: отметка появления машины", e)
            }
        }
    }
}

/**
 * HOG CarLink (обзор 12-12, 03 R11): локальный учёт онбординга. Строка журнала на вход в шаг и выход из него (как
 * пройден, сколько секунд), и сводка, которую человек отправляет сам (кнопка в чеклисте). Наружу ничего не уходит само.
 * В сводке нет имени сети, MAC, почты: только шаги, их состояние, марка телефона, версия Android и приложения.
 */
class OnboardingLog(private val clock: () -> Long = { System.currentTimeMillis() }) {
    private var current: StepId? = null
    private var enteredAt = 0L
    private val startedAt = clock()

    /** Шаг [id] на экране (null - чеклист). [how] - как ушли с прежнего: next, skip, back, done, auto. */
    fun show(id: StepId?, how: String, sink: (String) -> Unit = { AppLog.i(it) }) {
        if (id == current) return
        val now = clock()
        current?.let { sink("онбординг: шаг ${it.key} выход how=$how sec=${(now - enteredAt) / 1000}") }
        id?.let { sink("онбординг: шаг ${it.key} вход") } ?: sink("онбординг: чеклист, всего sec=${(now - startedAt) / 1000}")
        current = id
        enteredAt = now
    }

    companion object {
        /** Состояние шага для сводки: auto, manual, skipped, off, unmarked. Чистая логика. */
        fun status(done: Boolean, auto: Boolean?, skipped: Boolean): String = when {
            done -> if (auto == null) "manual" else "auto"
            skipped -> "skipped"
            auto == null -> "unmarked"
            else -> "off"
        }

        fun phone(): String = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

        /** Сводка онбординга (или отчёт установки): строки «ключ: значение», без личных данных. */
        fun summary(
            title: String,
            appVersion: String,
            phone: String,
            mode: String,
            conn: ConnKind,
            steps: List<Pair<StepId, String>>,
            tryResult: String?,
            wake: String?,
        ): String = buildString {
            appendLine(title)
            appendLine("app: $appVersion")
            appendLine("phone: $phone")
            appendLine("mode: $mode")
            appendLine("conn: ${conn.key}")
            for ((id, st) in steps) appendLine("${id.key}: $st")
            appendLine("try: ${tryResult ?: "-"}")
            if (wake != null) appendLine("wake: $wake")
        }
    }
}
