package com.yegorkapomidorka.headswap.support

import android.content.Context

/**
 * HOG: ограничение попыток кода владельца в приложении (ревью 2026-12-03, п.68). Первые [FREE_TRIES] ошибок - без
 * паузы, дальше пауза 1 мин и удваивается до часа. Это не защита сервера (прямой запрос к Firestore её обходит), но
 * перебор через само приложение становится бессмысленным.
 */
object OwnerCodeGate {
    const val FREE_TRIES = 3
    const val FIRST_WAIT_MS = 60_000L
    const val MAX_WAIT_MS = 60 * 60_000L

    /** Сколько ещё ждать до следующей попытки; 0 - можно. */
    fun waitMs(fails: Int, lastFailAt: Long, now: Long): Long {
        if (fails < FREE_TRIES) return 0
        val step = (fails - FREE_TRIES).coerceAtMost(10)
        val wait = (FIRST_WAIT_MS shl step).coerceAtMost(MAX_WAIT_MS)
        return (lastFailAt + wait - now).coerceAtLeast(0)
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("owner_gate", Context.MODE_PRIVATE)

    fun waitMs(ctx: Context): Long = prefs(ctx).let { waitMs(it.getInt("fails", 0), it.getLong("at", 0L), System.currentTimeMillis()) }

    fun onResult(ctx: Context, ok: Boolean) {
        val p = prefs(ctx)
        if (ok) p.edit().clear().apply()
        else p.edit().putInt("fails", p.getInt("fails", 0) + 1).putLong("at", System.currentTimeMillis()).apply()
    }
}
