package com.yegorkapomidorka.headswap.ui

import android.view.View
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R

/**
 * HOG G6 (07 R9, ADR 0057): один экран «Конфиденциальность» - что уходит с телефона, зачем, куда, сколько хранится и
 * как выключить. Описывает только то, что приложение делает сейчас. Входы: «О приложении» и экран аккаунта
 * (после слияния G2 и G4, см. builds/G6.md).
 */
class PrivacyScreen(host: MainActivity) : Screen(host) {
    override val view: View

    init {
        val c = ctx
        val body = c.vbox(12).apply { pad(c, 16, 4, 16, 24) }
        body.addView(c.text(c.getString(R.string.priv_lead), 15f, 400, c.clr(R.color.on2)).apply { lineHeightSp(22) }, lp(MATCH, WRAP))
        for ((title, text) in sections()) {
            body.addView(c.sectionTitle(c.getString(title)))
            body.addView(c.card().apply {
                pad(c, 16, 14, 16, 14)
                addView(c.text(text, 15f, 400).apply { lineHeightSp(22) }, lp(MATCH, WRAP))
            }, lp(MATCH, WRAP))
        }
        view = scaffold(c, c.getString(R.string.priv_title), { host.back() }, body)
    }

    private fun sections(): List<Pair<Int, String>> {
        val c = ctx
        val hosts = c.getString(R.string.priv_hosts) + hostsFromAbout()?.let { "\n\n$it" }.orEmpty()
        return listOf(
            R.string.priv_account_t to com.yegorkapomidorka.headswap.AppBrand.sellerNote(
                c.getString(R.string.priv_account), c.getString(R.string.priv_account_seller)),
            R.string.priv_support_t to c.getString(R.string.priv_support),
            R.string.priv_reports_t to c.getString(R.string.priv_reports),
            R.string.priv_share_t to c.getString(R.string.priv_share),
            R.string.priv_prints_t to c.getString(R.string.priv_prints),
            R.string.priv_where_t to c.getString(R.string.priv_where),
            R.string.priv_hosts_t to hosts,
            R.string.priv_controls_t to c.getString(R.string.priv_controls),
        )
    }

    /**
     * Сайты звука и намаза описывает «О приложении» (G4, `about_hosts_body`); здесь тот же текст, без копии.
     */
    private fun hostsFromAbout(): String? = ctx.getString(R.string.about_hosts_body)
}
