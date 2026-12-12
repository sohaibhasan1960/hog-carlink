package com.yegorkapomidorka.headswap.aa

import android.content.Context

/** В release сбоев видео нет: файл не читается, [VideoFaults] остаётся нулевым (02 R9, только debug/smoke). */
object VideoFaultControl {
    fun attach(ctx: Context) {}

    fun poll(nowMs: Long) {}
}
