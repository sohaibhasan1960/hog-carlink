package com.yegorkapomidorka.headswap.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.about.About
import com.yegorkapomidorka.headswap.about.OpenSource

/** «О приложении»: авторы (имя и ник в Telegram, без ссылки) и сторонние открытые лицензии (тап открывает полный текст). Данные - [About]. */
class AboutScreen(host: MainActivity) : Screen(host) {
    override val view: View

    init {
        val c = ctx
        val body = c.vbox(6).apply { pad(c, 16, 4, 16, 24) }

        body.addView(c.sectionTitle(c.getString(R.string.about_authors)))
        val authors = c.card()
        for ((i, a) in About.authors.withIndex()) {
            if (i > 0) authors.addView(c.divider())
            authors.addView(row(c.getString(a.nameRes), a.handle, null, null))
        }
        body.addView(authors, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.about_opensource)))
        val licenses = c.card()
        for ((i, lic) in About.licenses.withIndex()) {
            if (i > 0) licenses.addView(c.divider())
            licenses.addView(row(lic.title, "${lic.license} · ${lic.holder}", R.drawable.ic_chevron) { showLicense(lic) })
        }
        body.addView(licenses, lp(MATCH, WRAP))

        // HOG (05 R11): откуда текст Корана, страницы, шрифт и звук; нажатие - условия источника
        body.addView(c.sectionTitle(c.getString(R.string.about_sources)))
        val sources = c.card()
        for ((i, src) in About.contentSources.withIndex()) {
            if (i > 0) sources.addView(c.divider())
            sources.addView(row(src.name, "${c.getString(src.whatRes)} · ${src.status}", R.drawable.ic_chevron) {
                showLicense(OpenSource(src.name, null, c.getString(src.whatRes), src.status, src.url, src.asset))
            })
        }
        body.addView(sources, lp(MATCH, WRAP))

        // HOG (05 R16, 04 R14): какие сайты видят запросы телефона (IP), без идентификатора устройства
        body.addView(c.sectionTitle(c.getString(R.string.about_hosts_title)))
        body.addView(c.card().apply {
            addView(c.text(c.getString(R.string.about_hosts_body), 14f, 400, c.clr(R.color.on2)).apply {
                pad(c, 16, 12, 16, 12)
                lineHeightSp(21)
            })
        }, lp(MATCH, WRAP))
        // HOG 09 R6(ج): отпечаток подписи этого APK (сверка с опубликованным в заметках выпуска), слева направо
        com.yegorkapomidorka.headswap.about.About.signingFingerprint(c)?.let { fp ->
            body.addView(c.sectionTitle(c.getString(R.string.about_cert_title)))
            body.addView(c.card().apply {
                addView(c.text(c.getString(R.string.about_cert_note), 14f, 400, c.clr(R.color.on2)).apply {
                    pad(c, 16, 12, 16, 4)
                })
                addView(c.text(fp, 12f, 400, monospace = true).apply {
                    pad(c, 16, 4, 16, 12)
                    textDirection = android.view.View.TEXT_DIRECTION_LTR
                    textAlignment = android.view.View.TEXT_ALIGNMENT_VIEW_START
                    layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
                    setTextIsSelectable(true)
                })
            }, lp(MATCH, WRAP))
        }
        // HOG (07 R9): подробно - экран «الخصوصية»
        body.addView(c.containerButton(c.getString(R.string.priv_title)).apply { setOnClickListener { host.showPrivacy() } },
            lp(MATCH, WRAP).apply { topMargin = c.dp(8) })

        // HOG: кнопка поддержки автора Headswap - здесь, рядом с авторами (раньше внизу настроек)
        body.addView(donateButton(), android.widget.LinearLayout.LayoutParams(WRAP, c.dp(56)).apply {
            topMargin = c.dp(16)
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        })

        view = scaffold(c, c.getString(R.string.about_title), { host.back() }, body)
    }

    /** Строка карточки: название и подпись слева, значок справа; нажатие на всю строку. Без [onClick] строка не нажимается. */
    private fun row(title: String, sub: String, iconRes: Int?, onClick: (() -> Unit)?): View {
        val c = ctx
        return c.hbox(14).apply {
            pad(c, 16, 12, 14, 12)
            minimumHeight = c.dp(64)
            if (onClick != null) {
                background = c.rippleBg(null, 0)
                isClickable = true
                setOnClickListener { onClick() }
            }
            addView(c.vbox(2).apply {
                addView(c.text(title, 16f, 500))
                addView(c.text(sub, 13f, 400, c.clr(R.color.on2)))
            }, lp(0, WRAP, 1f))
            if (iconRes != null) addView(c.icon(iconRes, 20, c.clr(R.color.on2)))
        }
    }

    /** Полный текст лицензии в окне с прокруткой; «Страница проекта» открывает проект в браузере. */
    private fun showLicense(lic: OpenSource) {
        val c = ctx
        val text = About.reflow(About.readText(c, lic.asset)).ifEmpty { c.getString(R.string.about_license_unavailable) }
        val content = c.vbox(8).apply {
            pad(c, 20, 8, 20, 8)
            addView(c.text("${lic.license} · ${lic.holder}", 14f, 600))
            addView(c.text(lic.url, 12f, 400, c.clr(R.color.on2), monospace = true).apply { setTextIsSelectable(true) })
            addView(c.text(text, 12f, 400, c.clr(R.color.on2), monospace = true).apply {
                lineHeightSp(18)
                setTextIsSelectable(true)
            })
        }
        AlertDialog.Builder(c, R.style.Theme_Headswap_Dialog)
            .setTitle(lic.title)
            .setView(ScrollView(c).apply { addView(content) })
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.about_open_project) { _, _ -> openUrl(lic.url) }
            .show()
    }

    private fun openUrl(url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            AppLog.e("о приложении: ссылка не открылась: ${e.message}")
        }
    }

    private fun donateButton(): View {
        val c = ctx
        val fg = c.clr(R.color.acc)
        return c.hbox(8).apply {
            gravity = android.view.Gravity.CENTER
            pad(c, 20, 0, 20, 0)
            background = c.rippleBg(c.shape(0, 28, fg, 1.5f), 28)
            isClickable = true
            isFocusable = true
            addView(c.icon(R.drawable.ic_heart, 18, fg))
            addView(c.text(c.getString(R.string.set_support), 16f, 600, fg))
            setOnClickListener {
                try {
                    c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.getString(R.string.set_support_url))))
                } catch (e: Exception) {
                    AppLog.e("поддержка: браузер не открылся: ${e.message}")
                }
            }
        }
    }
}
