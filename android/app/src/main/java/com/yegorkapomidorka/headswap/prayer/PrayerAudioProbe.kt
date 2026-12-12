package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.link.diag.WLog

/**
 * HOG CarLink (04 R2, 04 R5 - сначала измерение): строки `WL prayer ...` о звуке намаза в машине, без изменения
 * поведения. Одна строка на начало и конец азана/икамы и одна на каждую потерю фокуса звука (общая с Кораном и
 * заучиванием, 05): вид потери, сколько звучало, последняя клавиша ГУ и пауза AA из-за ухода ГУ на своё радио.
 * Повтора после потери фокуса здесь нет и не будет без решения по этим цифрам (ADR 0050).
 *
 * [huPausedAa] и [lastHuKey] пишут мост (aa/AaBridge, G1) и сессия CarLife (CarLifeSession, G5) - пока они не
 * подключены, в строке стоит «?»: значения неизвестны, а не «нет».
 */
object PrayerAudioProbe {
    /** Плеер AA на паузе после ухода ГУ на свой источник (MODULE_CONTROL MUSIC=0); null - мост не сообщает. */
    @Volatile var huPausedAa: Boolean? = null
    /** Последняя клавиша ГУ (HARD KEY keycode) и когда, мс эпохи; null - сессия не сообщает. */
    @Volatile var lastHuKey: Int? = null
    @Volatile var lastHuKeyAt: Long = 0L

    fun noteHuKey(code: Int, at: Long = System.currentTimeMillis()) {
        lastHuKey = code
        lastHuKeyAt = at
    }

    /** Имя изменения фокуса (AudioManager.AUDIOFOCUS_*), как в документации. */
    fun focusName(change: Int): String = when (change) {
        1 -> "gain"
        2 -> "gain_transient"
        3 -> "gain_transient_may_duck"
        4 -> "gain_transient_exclusive"
        -1 -> "loss"
        -2 -> "loss_transient"
        -3 -> "loss_transient_can_duck"
        else -> "c$change"
    }

    /** Канал звука (AudioAttributes.USAGE_*): media / nav / alarm. */
    fun usageName(usage: Int): String = when (usage) {
        1 -> "media"
        4 -> "alarm"
        12 -> "nav"
        else -> "u$usage"
    }

    /** Поля строки потери фокуса (чистая функция под тест). */
    fun focusFields(change: Int, what: PrayerPlayer.What?, playedMs: Long, now: Long, inCar: Boolean): List<Pair<String, Any?>> = listOf(
        "type" to focusName(change),
        "what" to (what?.name?.lowercase() ?: "-"),
        "durMs" to playedMs.coerceAtLeast(0),
        "car" to inCar,
        "lastKey" to (lastHuKey ?: "?"),
        "keyAgoMs" to (lastHuKey?.let { (now - lastHuKeyAt).coerceAtLeast(0) } ?: "?"),
        "huPausedAa" to (huPausedAa ?: "?"),
    )

    /** Изменение фокуса, о котором пишем: любая потеря (приглушение под навигацию - тоже, для счёта). */
    fun isLoss(change: Int): Boolean = change < 0

    fun focusLoss(change: Int, what: PrayerPlayer.What?, playedMs: Long, inCar: Boolean) {
        val now = System.currentTimeMillis()
        WLog.ev(TAG, "focus-loss", *focusFields(change, what, playedMs, now, inCar).toTypedArray())
    }

    /** Начало азана, икамы или короткого звука: канал и запрошенный фокус (04 R5 - сравнение каналов на столе). */
    fun start(what: PrayerPlayer.What?, usage: Int, gain: Int, granted: Boolean, inCar: Boolean) {
        val now = System.currentTimeMillis()
        WLog.ev(TAG, "sound-start", "what" to (what?.name?.lowercase() ?: "-"), "usage" to usageName(usage),
            "gain" to focusName(gain), "granted" to granted, "car" to inCar,
            "lastKey" to (lastHuKey ?: "?"), "keyAgoMs" to (lastHuKey?.let { (now - lastHuKeyAt).coerceAtLeast(0) } ?: "?"),
            "huPausedAa" to (huPausedAa ?: "?"))
    }

    /** Конец азана: доиграл / ошибка, сколько звучал. */
    fun end(what: PrayerPlayer.What?, why: String, playedMs: Long) {
        WLog.ev(TAG, "sound-end", "what" to (what?.name?.lowercase() ?: "-"), "why" to why, "durMs" to playedMs.coerceAtLeast(0))
    }

    // ---- сводка поездки (ADR 0040, строка «Азан»): WL trip adhan ev=… kind=… loss=… huPaused=0/1 ----

    /** Вид для сводки: только азан и икама по расписанию (пробный азан не считается); null - строки нет. */
    fun tripKind(what: PrayerPlayer.What?): String? = when (what) {
        PrayerPlayer.What.ADHAN -> "adhan"
        PrayerPlayer.What.IQAMA -> "iqama"
        else -> null
    }

    /** Вид потери для сводки: постоянная (LOSS) или временная (LOSS_TRANSIENT); приглушение - не обрыв, null. */
    fun tripLoss(change: Int): String? = when (change) {
        -1 -> "permanent"
        -2 -> "transient"
        else -> null
    }

    /** Поля строки `WL trip adhan` (чистая, под тест); null - не азан и не икама. huPaused - только если мост сообщил. */
    fun tripFields(ev: String, what: PrayerPlayer.What?, loss: String = "none"): List<Pair<String, Any?>>? {
        val kind = tripKind(what) ?: return null
        val out = arrayListOf<Pair<String, Any?>>("kind" to kind, "loss" to loss)
        huPausedAa?.let { out += "huPaused" to (if (it) 1 else 0) }
        return out
    }

    /** ev: start | blocked | done | cut (aa-start пишет мост - он видит «AA audio START»). */
    fun trip(ev: String, what: PrayerPlayer.What?, loss: String = "none") {
        val f = tripFields(ev, what, loss) ?: return
        WLog.ev(TRIP, "adhan", *(listOf<Pair<String, Any?>>("ev" to ev) + f).toTypedArray())
    }

    const val TAG = "prayer"
    /** Фаза сводки поездки - строковым литералом, как требует ADR 0040. */
    const val TRIP = "trip"
}
