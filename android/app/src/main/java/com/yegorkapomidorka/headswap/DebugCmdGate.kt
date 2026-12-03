package com.yegorkapomidorka.headswap

import android.content.Context

/**
 * HOG CarLink: допуск управляющих команд `cmd` у экспортированной MainActivity (тапы, сеть, мост, микрофон).
 * Раньше хватало включённой отладки по USB, а у владельца она включена всегда - любое установленное приложение могло
 * слать команды (ревью 2026-12-03, п.66). Теперь в release нужна отладка по USB И открытый вручную экран
 * «Для разработчиков» не раньше [WINDOW_MS] назад. Безопасные команды (экраны, разрешения) - всегда.
 */
object DebugCmdGate {
    const val WINDOW_MS = 60 * 60_000L
    private const val PREFS = "debug_cmd"
    private const val K_OPENED = "dev_opened_at"

    /** Чистое решение (под тест). [devOpenedAgoMs] < 0 - экран не открывали или часы ушли назад. */
    fun allowed(safe: Boolean, debugBuild: Boolean, adbOn: Boolean, devOpenedAgoMs: Long): Boolean =
        safe || debugBuild || (adbOn && devOpenedAgoMs in 0..WINDOW_MS)

    /** Экран «Для разработчиков» открыт человеком: окно команд на час. */
    fun markDevOpened(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(K_OPENED, System.currentTimeMillis()).apply()
    }

    fun devOpenedAgoMs(ctx: Context): Long {
        val at = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_OPENED, 0L)
        return if (at <= 0L) -1L else System.currentTimeMillis() - at
    }
}
