package com.yegorkapomidorka.headswap.aa

import android.content.Context
import com.yegorkapomidorka.headswap.AppLog
import java.io.File

/**
 * HOG CarLink 02 R9, только debug/smoke: сбои видео задаются файлом `video_faults.txt` (`drop=N delay=MS`) в папке
 * external files приложения (туда же пишется лог; adb пишет туда без run-as) или в files (через run-as).
 * Пример: `adb shell "echo drop=60 delay=0 > /sdcard/Android/data/com.hog.carlink.smoke/files/video_faults.txt"`.
 * Файл перечитывается раз в 5 с из tick сессии CarLife; удалили файл - сбои выключены.
 */
object VideoFaultControl {
    const val FILE = "video_faults.txt"
    private const val POLL_MS = 5_000L
    @Volatile private var dirs: List<File> = emptyList()
    private var lastPollMs = Long.MIN_VALUE
    private var lastText: String? = null

    fun attach(ctx: Context) {
        val app = ctx.applicationContext
        dirs = listOfNotNull(app.getExternalFilesDir(null), app.filesDir)
    }

    @Synchronized
    fun poll(nowMs: Long) {
        if (lastPollMs != Long.MIN_VALUE && nowMs - lastPollMs < POLL_MS) return
        lastPollMs = nowMs
        val text = try {
            dirs.map { File(it, FILE) }.firstOrNull { it.isFile }?.readText()?.trim()
        } catch (_: Exception) {
            null
        }
        if (text == lastText) return
        lastText = text
        val (drop, delay) = VideoFaults.parse(text)
        VideoFaults.set(drop, delay)
        AppLog.i("СБОИ ВИДЕО (стенд): drop=$drop delay=$delay мс" + if (text == null) " (файла нет - выключено)" else "", true)
    }
}
