package com.yegorkapomidorka.headswap.ui

import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.dex.AdbExposure

/**
 * HOG CarLink, 10 R5 (ADR 0068): карточка на главном экране, пока отладка по сети открыта ([AdbExposure]).
 * Проверка - на своей нити (проба порта), карточка - на главной.
 */
internal object AdbNotice {
    fun render(box: LinearLayout, desktopMode: Boolean) {
        val c = box.context
        val main = Handler(Looper.getMainLooper())
        Thread({
            val n = AdbExposure.current(c, desktopMode)
            main.post {
                box.removeAllViews()
                if (n == AdbExposure.Notice.NONE) return@post
                val tcp = n == AdbExposure.Notice.TCP_OPEN
                val card = c.card(24, c.clr(R.color.warnc)).apply {
                    pad(c, 16, 14, 16, if (tcp) 14 else 8)
                    addView(c.text(c.getString(if (tcp) R.string.adb_tcp_title else R.string.adb_wifi_title), 16f, 600, c.clr(R.color.onwarnc)),
                        lp(MATCH, WRAP))
                    addView(c.text(c.getString(if (tcp) R.string.adb_tcp_text else R.string.adb_wifi_text), 14f, 400, c.clr(R.color.onwarnc)),
                        lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))
                    if (!tcp) addView(c.linkButton(c.getString(R.string.adb_wifi_ok)).apply {
                        setOnClickListener { AdbExposure.dismissReminder(c); box.removeAllViews() }
                    }, lp(MATCH, WRAP))
                }
                box.addView(card, lp(MATCH, WRAP))
            }
        }, "adb-exposure").apply { isDaemon = true }.start()
    }
}
