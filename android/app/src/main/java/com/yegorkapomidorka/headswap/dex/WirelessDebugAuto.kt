package com.yegorkapomidorka.headswap.dex

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import com.yegorkapomidorka.headswap.AppLog

/**
 * HOG CarLink (ADR 0071): «Свой лаунчер» сам включает беспроводную отладку на время активации и выключает её, когда
 * доступ получен и лаунчер дорабатывает, или попытка кончилась. Сопряжение по-прежнему одно, с кодом от человека.
 *
 * Право WRITE_SECURE_SETTINGS выдаёт adb shell активации с телефона ([PhoneActivationPolicy.grantCommand]). Android не
 * сужает его до одной настройки: ограничение только здесь - пишем один ключ [KEY] и выключаем только то, что включили сами
 * (отметка [PREF_OURS_AT] на диске: активация перезапускает процесс). Первое сопряжение: отладку включил человек по
 * нашей просьбе - она тоже наша. На Android 17 при готовом доступе отладка нужна хосту VDM для перезапуска
 * ([VdmHostRestart.blocker], ADR 0033) - там её не выключаем, пока не выключат переключатель.
 * Из машины ([autoStart]) кода не просим и о сбое не шумим; после [MAX_AUTO_FAILS] сбоев подряд - только вручную.
 */
internal object WirelessDebugAuto {
    const val KEY = "adb_wifi_enabled"
    /** Между автозапусками активации из машины: петля «машина - отказ - активация» не крутится чаще. */
    const val COOLDOWN_MS = 2 * 60_000L
    /**
     * Окно отметки: включили мы, а система сбросила (диалог «разрешить в этой сети») - если человек разрешит позже, в окне
     * это всё ещё наше. Дальше отметка «протухла»: выключаем, если включено, и забываем.
     */
    const val STALE_MS = 3 * 60_000L
    /**
     * Запускатель ещё живёт в группе adbd после READY (до ~29 с: ожидание, проверка живучести, хост VDM, права
     * уведомлений) и после отказа (дочитывает причину). Без кабеля и USB-отладки выключение гасит adbd вместе с ним.
     */
    const val OFF_DELAY_MS = 35_000L
    /** Сбоев автозапуска подряд, после которых машина его больше не запускает - до ручной активации или успеха. */
    const val MAX_AUTO_FAILS = 3
    /** Сколько живёт просьба «включите беспроводную отладку» с кнопки активации. */
    const val REQUEST_MS = 10 * 60_000L

    /** Окно возобновления беспроводного ожидания после активации из него: процесс перезапускается за секунды. */
    const val RESUME_MS = 5 * 60_000L
    /** HOG (2026-12-22): было 8 - дом, машина, точка доступа телефона и их смены вытесняли сеть машины. */
    private const val MAX_NETS = 16

    enum class Off { TURN_OFF, NOT_OURS, KEEP_REQUIRED, NO_PERMISSION, ALREADY_OFF }

    // --- чистые правила (тесты) ---

    fun shouldTurnOn(enabled: Boolean, canWrite: Boolean, debugOn: Boolean, wifi: Boolean): Boolean =
        enabled && canWrite && !debugOn && wifi

    fun offDecision(ours: Boolean, canWrite: Boolean, debugOn: Boolean, keepRequired: Boolean): Off = when {
        !ours -> Off.NOT_OURS
        !debugOn -> Off.ALREADY_OFF
        keepRequired -> Off.KEEP_REQUIRED
        !canWrite -> Off.NO_PERMISSION
        else -> Off.TURN_OFF
    }

    /** Отметку забываем только когда выключено и окно позднего включения прошло (или выключение сделано нами). */
    fun forgetMark(decision: Off, oursAt: Long, now: Long): Boolean =
        decision == Off.ALREADY_OFF && (now - oursAt >= STALE_MS || now < oursAt)

    fun mayAutoStart(enabled: Boolean, canWrite: Boolean, paired: Boolean, busy: Boolean, now: Long, lastAuto: Long,
                     fails: Int = 0, knownNet: Boolean = true): Boolean =
        enabled && canWrite && paired && !busy && knownNet && fails < MAX_AUTO_FAILS &&
            (lastAuto <= 0 || now - lastAuto >= COOLDOWN_MS || now < lastAuto)

    /**
     * Человек включил отладку по нашей просьбе - отметить как нашу: первое сопряжение (или после сброса ключа), либо
     * мы недавно ([REQUEST_MS]) показали «включите беспроводную отладку».
     */
    fun claim(enabled: Boolean, debugOn: Boolean, firstPairing: Boolean, alreadyOurs: Boolean, requested: Boolean = false): Boolean =
        enabled && debugOn && (firstPairing || requested) && !alreadyOurs

    fun requestedRecently(requestedAt: Long, now: Long): Boolean = requestedAt > 0 && now >= requestedAt && now - requestedAt < REQUEST_MS

    fun stale(oursAt: Long, now: Long): Boolean = oursAt > 0 && (now - oursAt >= STALE_MS || now < oursAt)

    /**
     * Напоминание «выключите отладку» на главном экране, и в режиме лаунчера, и после «скрыть»: отладка открыта по нашей
     * отметке вне попытки - значит, выключить не вышло (нет права, сбой записи). Свою, включённую человеком, не трогаем.
     */
    fun offExpected(ours: Boolean, keepRequired: Boolean, busy: Boolean, stale: Boolean = true): Boolean =
        ours && !keepRequired && !busy && stale

    // --- телефон ---

    fun canWrite(ctx: Context): Boolean =
        ctx.checkSelfPermission(PhoneActivationPolicy.SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun debugOn(ctx: Context): Boolean = runCatching { Settings.Global.getInt(ctx.contentResolver, KEY, 0) == 1 }.getOrDefault(false)

    /** Android 17: хост рабочего стола перезапускается только при включённой беспроводной отладке (ADR 0033). Для подписи. */
    fun keepRequired(): Boolean = VdmDesktop.supported

    /** Держать включённой сейчас: Android 17 и доступ готов. Активация не удалась - держать нечего. */
    fun keepNow(ctx: Context): Boolean = keepRequired() && runCatching { DelegatedDesktopAccess.isReady(ctx) }.getOrDefault(false)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(PREF_ENABLED, true)

    /** С экрана настроек: запись в Settings - не на главном потоке. Выключение переключателя гасит и на Android 17. */
    fun setEnabled(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        prefs(app).edit { putBoolean(PREF_ENABLED, on) }
        AppLog.i("WDA auto=${if (on) "on" else "off"}")
        if (!on) Thread({ turnOffIfOurs(app, "switch-off", force = true) }, "wda-off").start()
    }

    /** Кнопка «Активировать» может не вести в настройки: отладку включит сама активация. */
    fun selfSwitch(ctx: Context): Boolean = enabled(ctx) && canWrite(ctx)

    /** Кнопка показала «включите беспроводную отладку»: включённое в ответ - наше. */
    fun requested(ctx: Context) = prefs(ctx).edit { putLong(PREF_REQUESTED_AT, System.currentTimeMillis()) }

    /** Отладка уже включена ради нас (сопряжение прошло): отметить как нашу, если ещё не отмечена. */
    fun claimNow(ctx: Context, why: String) {
        if (!claim(enabled(ctx), debugOn(ctx), firstPairing = true, alreadyOurs = ours(ctx))) return
        prefs(ctx).edit(commit = true) { putLong(PREF_OURS_AT, System.currentTimeMillis()) }
        scheduleSweep(ctx)
        AppLog.i("WDA claimed why=$why")
    }

    /**
     * Сеть Wi-Fi без имени и без геолокации: хеш шлюза и своего префикса. Нужен только чтобы автозапуск из машины шёл
     * в сети, где активация с телефона уже удалась: в новой сети Android спрашивает «разрешить отладку в этой сети».
     * Совпадение хешей у разных сетей возможно - тогда диалог покажется один раз, и счётчик остановит повторы.
     */
    private fun netKey(ctx: Context): String? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        fun wifi(n: android.net.Network?) = n != null && cm.getNetworkCapabilities(n)?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
        // сеть по умолчанию, если она Wi-Fi; иначе единственная Wi-Fi. Две разные Wi-Fi сразу - не угадываем
        val net = cm.activeNetwork?.takeIf { wifi(it) } ?: cm.allNetworks.filter { wifi(it) }.singleOrNull() ?: return null
        val lp = cm.getLinkProperties(net) ?: return null
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway != null }?.gateway?.hostAddress
        val own = lp.linkAddresses.firstOrNull { it.address is java.net.Inet4Address }?.let { "${it.address.hostAddress}/${it.prefixLength}" }
        val raw = "wda|$gw|${own?.substringBeforeLast('.')}|${own?.substringAfter('/')}"
        if (gw == null && own == null) null
        else java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun knownNet(ctx: Context): Boolean = netKey(ctx)?.let { it in nets(ctx) } ?: false

    /** Для тихой активации дома ([ActivationPrompt]). */
    fun knownNetNow(ctx: Context): Boolean = knownNet(ctx)

    /**
     * HOG (2026-12-22): короткая метка ключа сети для журнала - понять, почему сеть машины «unknown» (ключ сменился
     * или вытеснен из списка). Это уже хеш шлюза и префикса, имени сети и адресов в нём нет.
     */
    fun netTag(ctx: Context): String = netKey(ctx)?.take(6)?.let { key ->
        val i = nets(ctx).indexOf(key)
        if (i >= 0) "$key#$i" else "$key-new"
    } ?: "none"

    private fun nets(ctx: Context): List<String> = prefs(ctx).getString(PREF_NETS, "").orEmpty().split(',').filter { it.isNotEmpty() }

    private fun oursAt(ctx: Context): Long = prefs(ctx).getLong(PREF_OURS_AT, 0L)

    fun ours(ctx: Context): Boolean = oursAt(ctx) > 0

    /** Перед поиском портов активации (рабочая нить). Отметку пишем до самой записи: процесс может смениться в любой момент. */
    fun turnOnForActivation(ctx: Context, firstPairing: Boolean = false): Boolean {
        val debugOn = debugOn(ctx)
        val requested = requestedRecently(prefs(ctx).getLong(PREF_REQUESTED_AT, 0L), System.currentTimeMillis())
        if (claim(enabled(ctx), debugOn, firstPairing, ours(ctx), requested)) {
            prefs(ctx).edit(commit = true) { putLong(PREF_OURS_AT, System.currentTimeMillis()); remove(PREF_REQUESTED_AT) }
            scheduleSweep(ctx)
            AppLog.i("WDA claimed firstPairing=$firstPairing requested=$requested")
            return true
        }
        if (!shouldTurnOn(enabled(ctx), canWrite(ctx), debugOn, PhoneAdb.wifiAvailable(ctx))) {
            AppLog.i("WDA on skipped enabled=${enabled(ctx)} canWrite=${canWrite(ctx)} debugOn=$debugOn")
            return false
        }
        prefs(ctx).edit(commit = true) { putLong(PREF_OURS_AT, System.currentTimeMillis()) }
        scheduleSweep(ctx)
        val written = runCatching { Settings.Global.putInt(ctx.contentResolver, KEY, 1) }
            .onFailure { AppLog.i("WDA on failed ${it.javaClass.simpleName}") }.getOrDefault(false)
        // система может сразу вернуть 0 (нет Wi-Fi, сеть ещё не разрешена): отметку держим окно STALE_MS - позднее «разрешить» наше
        val on = written && debugOn(ctx)
        if (!written) prefs(ctx).edit { remove(PREF_OURS_AT) }
        AppLog.i("WDA on written=$written on=$on")
        return on
    }

    /**
     * Доступ получен, попытка кончилась, отметка протухла или выключили переключатель: гасим, только если включали сами.
     * [force] - и на Android 17 (человек сам выключил автоуправление).
     */
    fun turnOffIfOurs(ctx: Context, why: String, force: Boolean = false) {
        val at = oursAt(ctx)
        if (at <= 0) return
        val now = System.currentTimeMillis()
        val decision = offDecision(true, canWrite(ctx), debugOn(ctx), !force && keepNow(ctx))
        when (decision) {
            Off.TURN_OFF -> {
                runCatching { Settings.Global.putInt(ctx.contentResolver, KEY, 0) }
                    .onFailure { AppLog.i("WDA off failed ${it.javaClass.simpleName}") }
                if (!debugOn(ctx)) prefs(ctx).edit { remove(PREF_OURS_AT) }   // не вышло - отметка остаётся: напоминание и sweep
            }
            Off.ALREADY_OFF -> if (force || forgetMark(decision, at, now)) prefs(ctx).edit { remove(PREF_OURS_AT) }
            else -> Unit   // KEEP_REQUIRED, NO_PERMISSION: отметка остаётся - переключатель и напоминание её видят
        }
        AppLog.i("WDA off why=$why decision=$decision on=${debugOn(ctx)} ours=${ours(ctx)}")
    }

    /** Доступ получен (новый процесс): сбросить счётчик сбоев, выключить, когда запускатель доработает. */
    fun accessReady(ctx: Context) {
        runCatching { ActivationPrompt.cancel(ctx) }
        prefs(ctx).edit { putInt(PREF_AUTO_FAILS, 0) }
        if (debugOn(ctx)) rememberNet(ctx)
        turnOffLater(ctx, "ready")
    }

    /**
     * Беспроводная отладка в этой сети поднялась - значит, Android её здесь разрешил: сеть известна. Зовётся и в старом
     * процессе, как только найден порт (фикс «фп 3»): сеть машины - запрос приложения, в новом процессе её уже нет.
     */
    fun rememberNet(ctx: Context) {
        netKey(ctx)?.let { key ->
            val list = (listOf(key) + nets(ctx).filter { it != key }).take(MAX_NETS)
            // HOG: commit, не apply - в старом процессе сразу за этим `am instrument` с force-stop, и apply не успевал
            // дойти до диска: сеть машины так и не запоминалась (лог 2026-12-15: «new network» в 15:21 и 19:29 после
            // ручной активации в той же сети в 15:22)
            prefs(ctx).edit(commit = true) { putString(PREF_NETS, list.joinToString(",")) }
            AppLog.i("WDA net remembered n=${list.size} net=${key.take(6)}")
        }
    }

    /**
     * Активация, начатая из беспроводного ожидания машины, перезапускает процесс (`am instrument`), и ожидание умирает
     * с ним (фп 1). Отметка до запуска; новый процесс с доступом возобновляет ожидание, пока отметка свежая.
     */
    fun markResume(ctx: Context) = prefs(ctx).edit(commit = true) {
        putLong(PREF_RESUME_AT, System.currentTimeMillis()); remove(PREF_RESUME_MANUAL)
    }

    /**
     * HOG (ADR 0083): отметка от ручной активации с экрана телефона. Машины в этот момент может и не быть рядом, поэтому
     * [com.yegorkapomidorka.headswap.dex.PhoneActivationService.resumeWireless] сначала проверяет её по Bluetooth.
     */
    fun markResumeManual(ctx: Context) = prefs(ctx).edit(commit = true) {
        putLong(PREF_RESUME_AT, System.currentTimeMillis()); putBoolean(PREF_RESUME_MANUAL, true)
    }

    fun resumeManual(ctx: Context): Boolean = prefs(ctx).getBoolean(PREF_RESUME_MANUAL, false)

    fun clearResume(ctx: Context) = prefs(ctx).edit { remove(PREF_RESUME_AT); remove(PREF_RESUME_MANUAL) }

    fun resumeFresh(at: Long, now: Long): Boolean = at > 0 && now >= at && now - at < RESUME_MS

    fun resumePending(ctx: Context): Boolean = resumeFresh(prefs(ctx).getLong(PREF_RESUME_AT, 0L), System.currentTimeMillis())

    /** Почему автозапуск не пошёл - для честного текста водителю (фп 5). */
    enum class Auto { STARTED, BUSY, COOLDOWN, NO_WIFI, STOPPED, NEW_NET, OFF }

    /** Сколько осталось до конца паузы между автопопытками (0 - пауза прошла). */
    fun cooldownLeftMs(ctx: Context): Long {
        val last = prefs(ctx).getLong(PREF_LAST_AUTO, 0L)
        val now = System.currentTimeMillis()
        return if (last <= 0 || now < last) 0L else (COOLDOWN_MS - (now - last)).coerceAtLeast(0L)
    }

    /**
     * Выключить через [OFF_DELAY_MS] на своей нити. Новая попытка в этом процессе за это время - не трогаем, её закроет
     * она сама. Будильник ставим заново: force-stop при `am instrument` снимает будильник старого процесса.
     */
    fun turnOffLater(ctx: Context, why: String) {
        if (!ours(ctx)) return
        val app = ctx.applicationContext
        scheduleSweep(app)
        Thread({
            runCatching { Thread.sleep(OFF_DELAY_MS) }
            if (PhoneActivation.busy) AppLog.i("WDA off why=$why skipped: attempt running")
            else turnOffIfOurs(app, why)
        }, "wda-off-later").start()
    }

    /** Отметка протухла (попытка оборвалась вместе с процессом, отказ инструментирования): не оставлять отладку открытой. */
    fun sweep(ctx: Context) {
        if (PhoneActivation.busy) return   // повторное сопряжение до 5 мин - закроет finishWork
        if (stale(oursAt(ctx), System.currentTimeMillis())) turnOffIfOurs(ctx, "stale")
    }

    /** Ручная активация снимает запрет автозапуска после сбоев. */
    fun manualAttempt(ctx: Context) = prefs(ctx).edit { putInt(PREF_AUTO_FAILS, 0) }

    /** Запускателю: при неудаче выключить отладку самому - она наша, и не Android 17 с живым доступом. */
    fun offOnFailure(ctx: Context): Boolean = ours(ctx) && !keepNow(ctx)

    /**
     * Автопопытка: мы записали 1, а через полторы секунды стоит 0 - система не разрешила (новая точка доступа той же
     * сети, «разрешить» без «всегда»). Больше из машины не пробуем, пока человек не активирует сам.
     */
    fun revertedBySystem(ctx: Context, countForCar: Boolean = true): Boolean {
        if (!ours(ctx)) return false
        runCatching { Thread.sleep(1_500) }
        if (debugOn(ctx)) return false
        // HOG (2026-12-22): тихая попытка дома не выключает автозапуск машины
        if (countForCar) prefs(ctx).edit(commit = true) { putInt(PREF_AUTO_FAILS, MAX_AUTO_FAILS) }
        AppLog.i("WDA system kept wireless debugging off (network not allowed) countForCar=$countForCar net=${netTag(ctx)}")
        return true
    }

    /** Только для подписи в журнале: попыток автозапуска без успеха подряд. */
    fun autoAttempts(ctx: Context): Int = prefs(ctx).getInt(PREF_AUTO_FAILS, 0)

    /** Машина пришла, а доступа нет: запустить активацию самим. true - запущена, человеку писать «подождите». */
    fun autoStart(ctx: Context, why: String): Boolean = autoStartResult(ctx, why) == Auto.STARTED

    fun autoStartResult(ctx: Context, why: String): Auto {
        val now = System.currentTimeMillis()
        val state = PhoneActivationState(ctx)
        val paired = state.paired && PhoneAdb.hasIdentity(ctx)
        val fails = prefs(ctx).getInt(PREF_AUTO_FAILS, 0)
        val known = knownNet(ctx)
        if (PhoneActivation.busy) return Auto.BUSY
        if (!mayAutoStart(enabled(ctx), canWrite(ctx), paired, false, now, prefs(ctx).getLong(PREF_LAST_AUTO, 0L), fails, known)) {
            if (fails >= MAX_AUTO_FAILS) AppLog.i("WDA auto-start off: $fails attempts without success, manual activation needed")
            else if (!known) AppLog.i("WDA auto-start off: new network, activate once by hand here " +
                "(key=${netTag(ctx)} saved=${nets(ctx).size})")
            return when {
                !(enabled(ctx) && canWrite(ctx) && paired) -> Auto.OFF
                fails >= MAX_AUTO_FAILS -> Auto.STOPPED
                !known -> Auto.NEW_NET
                else -> Auto.COOLDOWN      // пауза между попытками: прошлая только что была (ревью 2, ж1)
            }
        }
        if (!PhoneAdb.wifiAvailable(ctx)) {
            AppLog.i("WDA auto-start skipped why=$why: no Wi-Fi")
            return Auto.NO_WIFI
        }
        // считаем до запуска и на диск: сбой после отправки команды случается уже в другом процессе и сам себя не посчитает.
        // Успех (accessReady) и ручная активация обнуляют.
        prefs(ctx).edit(commit = true) { putInt(PREF_AUTO_FAILS, fails + 1); putLong(PREF_LAST_AUTO, now) }
        val started = runCatching { PhoneActivation.start(ctx, auto = true) }
            .onFailure { AppLog.i("WDA auto-start failed ${it.javaClass.simpleName}") }.isSuccess
        AppLog.i("WDA auto-start why=$why started=$started")
        return if (started) Auto.STARTED else Auto.OFF
    }

    /** Счётчик дошёл до предела: автозапуск стоит до ручной активации (для подписи переключателя, фп 6). */
    fun autoStopped(ctx: Context): Boolean = prefs(ctx).getInt(PREF_AUTO_FAILS, 0) >= MAX_AUTO_FAILS

    /** Карточка только для протухшей отметки: окно задержки после успешной активации не пугает. */
    fun offExpected(ctx: Context): Boolean =
        offExpected(ours(ctx), keepNow(ctx), PhoneActivation.busy, stale(oursAt(ctx), System.currentTimeMillis()))

    /** Подстраховка вне процесса: через окно отметки - sweep, даже если ни сервис, ни экран не поднимутся. */
    private fun scheduleSweep(ctx: Context) {
        runCatching {
            val pi = PendingIntent.getBroadcast(ctx, 71, Intent(ctx, SweepReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ctx.getSystemService(AlarmManager::class.java)
                .set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + STALE_MS + 15_000L, pi)
        }.onFailure { AppLog.i("WDA sweep alarm failed ${it.javaClass.simpleName}") }
    }

    /** Будильник окна отметки. Не экспортирован. */
    class SweepReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            Thread({ try { sweep(context.applicationContext) } finally { pending.finish() } }, "wda-sweep").start()
        }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "wireless_debug_auto"
    private const val PREF_ENABLED = "enabled"
    private const val PREF_OURS_AT = "ours_at"
    private const val PREF_LAST_AUTO = "last_auto"
    private const val PREF_AUTO_FAILS = "auto_fails"
    private const val PREF_REQUESTED_AT = "requested_at"
    private const val PREF_NETS = "nets"
    private const val PREF_RESUME_AT = "resume_wait_at"
    private const val PREF_RESUME_MANUAL = "resumeManual"
}
