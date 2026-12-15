package com.yegorkapomidorka.headswap.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import android.widget.LinearLayout
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.desktop.DesktopAppCatalog
import com.yegorkapomidorka.headswap.launcher.AppRef
import com.yegorkapomidorka.headswap.launcher.HiddenApps
import com.yegorkapomidorka.headswap.launcher.LauncherModel
import com.yegorkapomidorka.headswap.launcher.LauncherPrefs
import com.yegorkapomidorka.headswap.launcher.NavigatorPick

/**
 * HOG (ADR 0087): «تطبيقات شاشة السيارة» в режиме рабочего стола - что видно на экране машины. По строке на
 * приложение телефона (тот же каталог, что у «كل التطبيقات» в машине) с переключателем «يظهر في السيارة».
 * Источник один - [LauncherPrefs.hiddenApps]: то же, что долгий тап в машине и «التطبيقات المخفية» её настроек.
 * Приложения HOG и выбранный навигатор скрыть нельзя ([HiddenApps.isProtected]) - строка неактивна.
 */
internal class CarScreenApps(private val ctx: Context) {
    val view: LinearLayout = ctx.vbox(6)
    private var loading = false

    /** Каталог и иконки - в фоне (PackageManager), строки - на главной нити. Повторный вызов во время загрузки - пропуск. */
    fun refresh() {
        if (loading) return
        loading = true
        Thread({
            val entries = LauncherModel.queryCatalog(ctx)
            val pm = ctx.packageManager
            val icons = entries.associate { e ->
                e.key to runCatching<Drawable?> { pm.getActivityIcon(ComponentName(e.packageName, e.className)) }.getOrNull()
            }
            Handler(Looper.getMainLooper()).post {
                loading = false
                render(entries, icons)
            }
        }, "car-screen-apps").apply { isDaemon = true; start() }
    }

    private fun render(entries: List<DesktopAppCatalog.Entry>, icons: Map<String, Drawable?>) {
        val c = ctx
        view.removeAllViews()
        val prefs = LauncherPrefs(c)
        val hidden = prefs.hiddenApps
        val navPkg = NavigatorPick.effective(prefs.navigator, entries.mapTo(HashSet()) { it.packageName })
        view.addView(c.text(c.getString(R.string.capps_desk_note), 14f, 400, c.clr(R.color.on2)).apply { lineHeightSp(20) },
            lp(MATCH, WRAP).apply { bottomMargin = c.dp(8) })
        fun countText(h: List<AppRef>) =
            c.getString(R.string.capps_desk_count, entries.count { AppRef(it.packageName, it.className) !in h }, entries.size)
        val title = c.sectionTitle(countText(hidden)).also { view.addView(it) }
        val card = c.card()
        for ((i, e) in entries.withIndex()) {
            if (i > 0) card.addView(c.divider())
            val ref = AppRef(e.packageName, e.className)
            val locked = HiddenApps.isProtected(ref, c.packageName, navPkg)
            val row = ToggleRow(c, e.label, if (locked) c.getString(R.string.capps_desk_always) else null,
                checked = locked || ref !in hidden, minHeightDp = 56, standalone = false) { on ->
                LauncherModel.setHiddenFromPhone(c, ref, hide = !on)
                title.text = countText(LauncherPrefs(c).hiddenApps)
            }
            icons[e.key]?.let { d -> row.view.addView(ImageView(c).apply { setImageDrawable(d) }, 0, c.lpDp(c.dp(32), 32)) }
            if (locked) row.setEnabled(false)
            card.addView(row.view, lp(MATCH, WRAP))
        }
        view.addView(card, lp(MATCH, WRAP))
    }
}
