package com.yegorkapomidorka.headswap.prayer

import android.content.Context

/**
 * HOG CarLink (04 R7): «صحة التنبيه» - видно ли с экрана, что будильник намаза поставлен и сработает. Раньше неудача
 * была немой (только строка в логе). Чистая часть - [items]; запись итогов - [PrayerAlarms.reschedule].
 */
object PrayerAlarmHealth {
    /** Итог последней попытки поставить будильник. */
    enum class Last { NONE, SET, FAILED, OUTSIDE }

    data class Status(
        val last: Last,
        val kind: PrayerPlan.Kind? = null,
        val prayer: Prayer? = null,
        /** Когда событие (SET) или когда была попытка (FAILED, OUTSIDE), мс. */
        val at: Long = 0L,
        /** Разрешение на точные будильники; null - не требуется (Android 11 и ниже или USE_EXACT_ALARM). */
        val exactAllowed: Boolean?,
        val notificationsAllowed: Boolean,
        val soundAlways: Boolean,
        val mediaVolume: Int,
    )

    enum class Key { LAST_SET, LAST_FAILED, LAST_OUTSIDE, LAST_NONE, EXACT_OK, EXACT_NO, NOTIF_OK, NOTIF_NO, OUTSIDE_NONE, OUTSIDE_SOUND, MEDIA_MUTED }

    data class Item(val key: Key, val ok: Boolean)

    /** Строки по порядку: последний будильник, точные будильники, уведомления, поведение вне машины. */
    fun items(s: Status): List<Item> {
        val out = ArrayList<Item>()
        out += when (s.last) {
            Last.SET -> Item(Key.LAST_SET, true)
            Last.FAILED -> Item(Key.LAST_FAILED, false)
            Last.OUTSIDE -> Item(Key.LAST_OUTSIDE, true)
            Last.NONE -> Item(Key.LAST_NONE, false)
        }
        when (s.exactAllowed) {
            true -> out += Item(Key.EXACT_OK, true)
            false -> out += Item(Key.EXACT_NO, false)
            null -> {}
        }
        out += if (s.notificationsAllowed) Item(Key.NOTIF_OK, true) else Item(Key.NOTIF_NO, false)
        out += if (s.soundAlways) Item(Key.OUTSIDE_SOUND, true) else Item(Key.OUTSIDE_NONE, true)
        if (mutedOutside(false, s.soundAlways, s.mediaVolume)) out += Item(Key.MEDIA_MUTED, false)
        return out
    }

    /** 04 R11: вне машины с «звук всегда» и громкостью медиа 0 азан не услышат. [volume] < 0 - неизвестно. */
    fun mutedOutside(inCar: Boolean, soundAlways: Boolean, volume: Int): Boolean = !inCar && soundAlways && volume == 0

    // ---- запись итогов (PrayerAlarms) ----

    private const val PREFS = "prayer_health"

    fun record(ctx: Context, last: Last, kind: PrayerPlan.Kind? = null, prayer: Prayer? = null, at: Long = System.currentTimeMillis()) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("last", last.name).putString("kind", kind?.name).putString("prayer", prayer?.name).putLong("at", at).apply()
    }

    fun read(ctx: Context, exactAllowed: Boolean?, notificationsAllowed: Boolean, soundAlways: Boolean, mediaVolume: Int): Status {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = sp.getString("last", null)?.let { n -> Last.values().firstOrNull { it.name == n } } ?: Last.NONE
        return Status(
            last = last,
            kind = sp.getString("kind", null)?.let { n -> PrayerPlan.Kind.values().firstOrNull { it.name == n } },
            prayer = sp.getString("prayer", null)?.let { n -> Prayer.values().firstOrNull { it.name == n } },
            at = sp.getLong("at", 0L),
            exactAllowed = exactAllowed,
            notificationsAllowed = notificationsAllowed,
            soundAlways = soundAlways,
            mediaVolume = mediaVolume,
        )
    }
}
