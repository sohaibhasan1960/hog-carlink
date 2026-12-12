package com.yegorkapomidorka.headswap.ui

import com.yegorkapomidorka.headswap.tesla.TeslaLan
import androidx.core.view.isNotEmpty
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.prayer.HifzPrefs
import com.yegorkapomidorka.headswap.prayer.PrayerPlayer
import com.yegorkapomidorka.headswap.prayer.QuranPrefs
import com.yegorkapomidorka.headswap.quran.Quran
import com.yegorkapomidorka.headswap.quran.QuranPages

/**
 * HOG CarLink: القرآن الكريم. 114 сур: нажатие - слушать (поток выбранного чтеца, ничего не хранится), «قراءة» - текст
 * суры (Tanzil). Тот же звук и в машине: «الصلاة والأذكار» -> «القرآن الكريم» в Android Auto.
 */
class QuranScreen(host: MainActivity) : Screen(host) {
    override val view: View
    private val prefs = QuranPrefs(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val topBox: LinearLayout
    private val hifz = HifzPrefs(ctx)
    private val hifzBox: LinearLayout

    init {
        val c = ctx
        val body = c.vbox(10).apply { pad(c, 16, 4, 16, 24) }
        topBox = c.vbox(8)
        body.addView(topBox, lp(MATCH, WRAP))
        buildTop()

        // HOG: план заучивания по страницам мусхафа (604), с повтором страницы
        body.addView(c.sectionTitle(c.getString(R.string.hf_title)))
        hifzBox = c.vbox(8)
        body.addView(hifzBox, lp(MATCH, WRAP))
        buildHifz()

        body.addView(c.sectionTitle(c.getString(R.string.qr_surahs)))
        val list = c.card()
        for (n in 1..Quran.SURAHS) {
            if (n > 1) list.addView(c.divider())
            list.addView(surahRow(n))
        }
        body.addView(list, lp(MATCH, WRAP))
        body.addView(c.text(c.getString(R.string.qr_credits), 12f, 400, c.clr(R.color.on2)).apply {
            gravity = Gravity.CENTER
            pad(c, 0, 12, 0, 0)
            setOnClickListener { try { host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://tanzil.net"))) } catch (_: Exception) {} }
        }, lp(MATCH, WRAP))
        view = scaffold(c, c.getString(R.string.qr_title), { host.back() }, body)
    }

    override fun onShow() {
        buildTop()
        buildHifz()
    }

    private fun valueRow(title: String, value: String, onClick: () -> Unit): View {
        val c = ctx
        return c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 16, 10, 16, 10)
            gravity = Gravity.CENTER_VERTICAL
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 16), 16)
            isClickable = true
            setOnClickListener { onClick() }
            addView(c.text(title, 16f, 500), lp(0, WRAP, 1f))
            addView(c.text(value, 15f, 600, c.clr(R.color.acc)))
        }
    }

    private fun voiceName(v: QuranPages.Voice) = if (ctx.resources.configuration.locales[0].language == "ar") v.nameAr else v.nameEn

    private fun repeatLabel(r: Int) = if (r == 0) ctx.getString(R.string.hf_repeat_inf) else ctx.getString(R.string.hf_times, r)

    private fun pageNames(page: Int) = QuranPages.surahs(page).joinToString("، ") { Quran.name(it) }

    /** Вернулись из запроса «Локальной сети» (11 R7) - перерисовать подсказку. */
    override fun onPermissionResult() { if (hifzBox.isNotEmpty()) buildHifz() }

    private fun buildHifz() {
        val c = ctx
        hifzBox.removeAllViews()
        val page = hifz.page
        // HOG: الحفظ من المصحف نفسه - هناك التكرار وعدد الصفحات وتكرار الآية و«استمع»؛ هنا الصفحة الحالية وإعدادات القارئ
        hifzBox.addView(c.primaryButton(c.getString(R.string.hf_open_mushaf, page), heightDp = 56, sp = 17f).apply {
            setOnClickListener { com.yegorkapomidorka.headswap.quran.MushafActivity.open(c, hifz.page) }
        }, lp(MATCH, WRAP))
        hifzBox.addView(c.text(c.getString(R.string.hf_page_sum, page, pageNames(page), QuranPages.juzOf(page)) + "\n" +
            c.getString(R.string.hf_plan_sum, repeatLabel(hifz.repeat), hifz.pagesPerSession), 14f, 500, c.clr(R.color.on2)).apply {
            pad(c, 16, 0, 16, 0)
        }, lp(MATCH, WRAP))
        hifzBox.addView(valueRow(c.getString(R.string.hf_speed), Quran.speedLabel(QuranPrefs(c).speed)) {
            QuranPrefs(c).speed = Quran.nextSpeed(QuranPrefs(c).speed)
            if (PrayerPlayer.quranActive) PrayerPlayer.control(c, PrayerPlayer.ACTION_Q_SPEED_SET)
            buildHifz()
        }, lp(MATCH, WRAP))
        hifzBox.addView(valueRow(c.getString(R.string.hf_voice), voiceName(hifz.voice)) { pickVoice() }, lp(MATCH, WRAP))
        // HOG (05 R12): повторение предыдущих страниц перед новой, по одному разу; по умолчанию выключено
        hifzBox.addView(valueRow(c.getString(R.string.hf_review), reviewLabel(hifz.reviewPages)) { pickReview() }, lp(MATCH, WRAP))
        // HOG: продолжать Коран сам при подключении к машине
        hifzBox.addView(ToggleRow(c, c.getString(R.string.qr_auto_resume), c.getString(R.string.qr_auto_resume_sub), QuranPrefs(c).autoResume) {
            QuranPrefs(c).autoResume = it
        }.view, lp(MATCH, WRAP))
        // HOG (ревью G4): обрезка файла суры по времени аятов - экспериментально, по умолчанию выключено
        hifzBox.addView(ToggleRow(c, c.getString(R.string.hf_timed), c.getString(R.string.hf_timed_sub), hifz.surahTimed) {
            hifz.surahTimed = it
        }.view, lp(MATCH, WRAP))
        hifzBox.addView(ToggleRow(c, c.getString(R.string.hf_trim), c.getString(R.string.hf_trim_sub), hifz.trimPauses) {
            hifz.trimPauses = it
            // играет - сразу, тем же действием, что и скорость
            if (PrayerPlayer.quranActive) PrayerPlayer.control(c, PrayerPlayer.ACTION_Q_SPEED_SET)
        }.view, lp(MATCH, WRAP))
        // HOG: мусхаф на экране машины - только на стоянке (скорость от ГУ)
        hifzBox.addView(c.tonalButton(c.getString(R.string.mf_car)).apply {
            setOnClickListener {
                if (!QuranPrefs(c).mushafDriving && !com.yegorkapomidorka.headswap.aa.PhoneSpeed.permitted(c)) {
                    // без «Разрешить всегда» GPS в фоне молчит, а ID.6 своей скорости не шлёт
                    AlertDialog.Builder(host).setTitle(R.string.mf_car).setMessage(R.string.mf_loc_why)
                        .setPositiveButton(R.string.mf_loc_open) { _, _ -> Readiness.appDetails(c) }
                        .setNegativeButton(android.R.string.cancel, null).show()
                    return@setOnClickListener
                }
                // 06 R4 (G1): «مخصّص للراكب» один раз до первого показа - тем, кто не включал режим пассажира сам
                if (QuranPrefs(c).mushafDriving && !com.yegorkapomidorka.headswap.quran.CarMushaf.driveWarnSeen(c)) {
                    AlertDialog.Builder(host).setTitle(R.string.mf_drive).setMessage(R.string.mf_drive_warn)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            com.yegorkapomidorka.headswap.quran.CarMushaf.markDriveWarnSeen(c)    // «إلغاء» - покажем снова
                            performClick()
                        }
                        .setNegativeButton(android.R.string.cancel, null).show()
                    return@setOnClickListener
                }
                val why = com.yegorkapomidorka.headswap.quran.CarMushaf.open(hifz.page)
                val msg = when (why) {
                    null -> null
                    "moving" -> R.string.mf_car_moving
                    "nospeed" -> R.string.mf_car_nospeed
                    "transcode" -> R.string.mf_car_transcode
                    "passthrough" -> R.string.mf_car_passthrough   // 06 R13б (G1)
                    else -> R.string.mf_car_off
                }
                if (msg != null) android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show()
            }
        }, lp(MATCH, c.dp(48)))
        // HOG: и в движении - для пассажира; включение только с предупреждением
        hifzBox.addView(ToggleRow(c, c.getString(R.string.mf_drive), c.getString(R.string.mf_drive_sub), QuranPrefs(c).mushafDriving) { on ->
            if (!on) {
                QuranPrefs(c).mushafDriving = false
                return@ToggleRow
            }
            AlertDialog.Builder(host).setTitle(R.string.mf_drive).setMessage(R.string.mf_drive_warn)
                .setPositiveButton(R.string.mf_drive_ok) { _, _ -> QuranPrefs(c).mushafDriving = true; com.yegorkapomidorka.headswap.quran.CarMushaf.markDriveWarnSeen(c); buildHifz() }
                .setNegativeButton(android.R.string.cancel) { _, _ -> buildHifz() }
                .setOnCancelListener { buildHifz() }
                .show()
        }.view, lp(MATCH, WRAP))
        if (hifz.done > 0) hifzBox.addView(c.text(c.getString(R.string.hf_progress, hifz.done), 14f, 500, c.clr(R.color.on2)).apply {
            pad(c, 16, 0, 16, 0)
        }, lp(MATCH, WRAP))
        // HOG: «شاشة تسلا» - мусхаф и план в браузере Tesla (у неё нет CarLife / Android Auto)
        val tesla = com.yegorkapomidorka.headswap.tesla.TeslaWeb
        hifzBox.addView(ToggleRow(c, c.getString(R.string.tesla_title), c.getString(R.string.tesla_sub), tesla.enabled(c)) { on ->
            // 11 R7: Android 17+ - без «Локальной сети» Tesla до страницы не достучится; спрашиваем с объяснением
            if (on && TeslaLan.needsAsk(android.os.Build.VERSION.SDK_INT, TeslaLan.granted(c))) {
                AlertDialog.Builder(host).setTitle(R.string.tesla_title).setMessage(R.string.tesla_lan_why)
                    .setPositiveButton(R.string.tesla_lan_ok) { _, _ -> TeslaLan.request(host) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            tesla.setEnabled(c, on)
            com.yegorkapomidorka.headswap.tesla.TeslaWebService.apply(c)
            hifzBox.postDelayed({ buildHifz() }, 400)
        }.view, lp(MATCH, WRAP))
        if (tesla.enabled(c)) {
            val ips = tesla.addresses()
            val text = if (ips.isEmpty()) c.getString(R.string.tesla_no_ip)
                else c.getString(R.string.tesla_steps) + "\n" + ips.joinToString("\n") { tesla.url(c, it) }
            hifzBox.addView(c.text(text, 15f, 500).apply {
                pad(c, 16, 0, 16, 0)
                lineHeight = c.dp(22)
                setTextIsSelectable(true)
            }, lp(MATCH, WRAP))
            if (TeslaLan.needsAsk(android.os.Build.VERSION.SDK_INT, TeslaLan.granted(c))) {
                hifzBox.addView(c.text(c.getString(R.string.tesla_lan_denied), 14f, 500, c.clr(R.color.warn)).apply { pad(c, 16, 0, 16, 0) }, lp(MATCH, WRAP))
                hifzBox.addView(c.linkButton(c.getString(R.string.tesla_lan_ok)).apply { setOnClickListener { TeslaLan.request(host) } }, lp(MATCH, WRAP))
            }
            // 11 R5 (д): новый ключ - старый адрес (в чужом браузере, на снимке экрана) больше не откроет страницу
            hifzBox.addView(c.linkButton(c.getString(R.string.tesla_new_key)).apply {
                setOnClickListener {
                    AlertDialog.Builder(host).setTitle(R.string.tesla_new_key).setMessage(R.string.tesla_new_key_warn)
                        .setPositiveButton(R.string.tesla_new_key) { _, _ -> tesla.newKey(c); buildHifz() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                }
            }, lp(MATCH, WRAP))
        }
        hifzBox.addView(c.text(c.getString(R.string.hf_note), 13f, 400, c.clr(R.color.on2)).apply { lineHeight = c.dp(19) })
    }






    private fun reviewLabel(n: Int) = if (n == 0) ctx.getString(R.string.hf_review_off) else ctx.getString(R.string.hf_review_n, n)

    private fun pickReview() {
        val all = HifzPrefs.REVIEW_PAGES
        AlertDialog.Builder(host).setTitle(R.string.hf_review)
            .setSingleChoiceItems(all.map { reviewLabel(it) }.toTypedArray(), all.indexOf(hifz.reviewPages)) { d, i ->
                hifz.reviewPages = all[i]
                d.dismiss()
                buildHifz()
            }.show()
    }

    private fun pickVoice() {
        val all = QuranPages.Voice.values()
        AlertDialog.Builder(host).setTitle(R.string.hf_voice)
            .setSingleChoiceItems(all.map { voiceName(it) }.toTypedArray(), all.indexOf(hifz.voice)) { d, i ->
                hifz.voice = all[i]
                d.dismiss()
                buildHifz()
            }.show()
    }

    private fun buildTop() {
        val c = ctx
        topBox.removeAllViews()
        val r = prefs.reciter
        topBox.addView(c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 16, 10, 16, 10)
            gravity = Gravity.CENTER_VERTICAL
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 16), 16)
            isClickable = true
            setOnClickListener { pickReciter() }
            addView(c.text(c.getString(R.string.qr_reciter), 16f, 500), lp(0, WRAP, 1f))
            addView(c.text(reciterName(r), 15f, 600, c.clr(R.color.acc)))
        }, lp(MATCH, WRAP))
        topBox.addView(ToggleRow(c, c.getString(R.string.qr_continuous), c.getString(R.string.qr_continuous_sub), prefs.continuous) {
            prefs.continuous = it
        }.view, lp(MATCH, WRAP))
        // скорость ×1 / ×1.5 / ×2: та же настройка, что и кнопка на экране машины
        topBox.addView(c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 16, 10, 16, 10)
            gravity = Gravity.CENTER_VERTICAL
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 16), 16)
            isClickable = true
            setOnClickListener { pickSpeed() }
            addView(c.text(c.getString(R.string.qr_speed), 16f, 500), lp(0, WRAP, 1f))
            addView(c.text(Quran.speedLabel(prefs.speed), 15f, 600, c.clr(R.color.acc)))
        }, lp(MATCH, WRAP))
        val last = prefs.lastSurah
        if (last in 1..Quran.SURAHS) {
            val pos = prefs.lastPosMs / 1000
            topBox.addView(c.primaryButton(c.getString(R.string.qr_continue, Quran.name(last)) + if (pos > 0) "  %d:%02d".format(pos / 60, pos % 60) else "",
                heightDp = 56, sp = 17f).apply { setOnClickListener { PrayerPlayer.quran(c, last, prefs.lastPosMs) } }, lp(MATCH, WRAP))
        }
        topBox.addView(c.tonalButton(c.getString(R.string.pr_stop)).apply {
            setOnClickListener { c.startService(Intent(c, PrayerPlayer::class.java).setAction(PrayerPlayer.ACTION_STOP)) }
        }, lp(MATCH, c.dp(48)))
        // «Тадарус» (com.tadarose_quran): мусхаф с тафсирами - открыть; нет - страница в магазине
        val tadarus = c.packageManager.getLaunchIntentForPackage(TADARUS)
        topBox.addView(c.containerButton(c.getString(if (tadarus != null) R.string.qr_tadarus_open else R.string.qr_tadarus_get)).apply {
            setOnClickListener {
                try {
                    host.startActivity(tadarus ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$TADARUS")))
                } catch (_: Exception) {
                    try {
                        host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$TADARUS")))
                    } catch (_: Exception) {
                    }
                }
            }
        }, lp(MATCH, WRAP))
        topBox.addView(c.text(c.getString(R.string.qr_data_note), 13f, 400, c.clr(R.color.on2)).apply { lineHeight = c.dp(19) })
    }

    private fun reciterName(r: Quran.Reciter) = if (ctx.resources.configuration.locales[0].language == "ar") r.nameAr else r.nameEn

    private fun pickReciter() {
        val all = Quran.Reciter.values()
        AlertDialog.Builder(host).setTitle(R.string.qr_reciter)
            .setSingleChoiceItems(all.map { reciterName(it) }.toTypedArray(), all.indexOf(prefs.reciter)) { d, i ->
                prefs.reciter = all[i]
                d.dismiss()
                buildTop()
            }.show()
    }

    private fun pickSpeed() {
        val all = Quran.SPEEDS
        AlertDialog.Builder(host).setTitle(R.string.qr_speed)
            .setSingleChoiceItems(all.map { Quran.speedLabel(it) }.toTypedArray(), all.indexOfFirst { it == prefs.speed }) { d, i ->
                prefs.speed = all[i]
                // играет сура - применить сразу
                if (PrayerPlayer.quranActive) PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_SPEED_SET)
                d.dismiss()
                buildTop()
            }.show()
    }

    private fun surahRow(n: Int): View {
        val c = ctx
        return c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 16, 6, 8, 6)
            gravity = Gravity.CENTER_VERTICAL
            background = c.rippleBg(null, 0)
            isClickable = true
            contentDescription = Quran.name(n)
            setOnClickListener { PrayerPlayer.quran(c, n) }
            addView(c.text("$n", 14f, 600, c.clr(R.color.on2)).apply { gravity = Gravity.CENTER }, lp(c.dp(32), WRAP))
            addView(c.vbox(0).apply {
                addView(c.text(Quran.name(n), 17f, 600))
                addView(c.text(c.getString(if (Quran.makki(n)) R.string.qr_makki else R.string.qr_madani), 12f, 400, c.clr(R.color.on2)))
            }, lp(0, WRAP, 1f))
            addView(c.linkButton(c.getString(R.string.qr_read), heightDp = 44, sp = 15f).apply {
                setOnClickListener { read(n) }
            }, LinearLayout.LayoutParams(WRAP, c.dp(44)))
        }
    }

    /** Текст суры: чтение файла на своей нити, показ в окне с прокруткой. */
    private fun read(n: Int) {
        val c = ctx
        Thread({
            var fatiha1 = ""
            val ayat = try {
                c.resources.openRawResource(R.raw.quran_uthmani).bufferedReader(Charsets.UTF_8).useLines { seq ->
                    // одним проходом: 1:1 (образец басмалы) и аяты суры
                    val wanted = "$n|"
                    val lines = seq.filter { it.startsWith("1|1|") || it.startsWith(wanted) }.toList()
                    fatiha1 = lines.firstOrNull { it.startsWith("1|1|") }?.substringAfter("1|1|") ?: ""
                    Quran.ayat(lines.asSequence(), n)
                }
            } catch (e: Exception) {
                AppLog.e("Коран: текст не прочитан", e)
                emptyList()
            }
            val (basmala, rest) = Quran.splitBasmala(n, ayat, fatiha1)
            val body = rest.withIndex().joinToString(" ") { (i, a) -> "$a ﴿${arabicDigits(i + 1)}﴾" }
            val text = if (basmala != null) "$basmala\n\n$body" else body
            main.post {
                val builder = AlertDialog.Builder(host)
                val tv = TextView(c).apply {
                    setText(text)
                    textSize = 22f
                    setLineSpacing(0f, 1.6f)
                    setTextColor(c.dialogTextColor(builder.context))
                    textDirection = View.TEXT_DIRECTION_RTL
                    setTextIsSelectable(true)
                    pad(c, 20, 12, 20, 12)
                }
                builder.setTitle(c.getString(R.string.qr_surah_title, Quran.name(n)))
                    .setView(ScrollView(c).apply { addView(tv) })
                    .setPositiveButton(R.string.qr_listen) { _, _ -> PrayerPlayer.quran(c, n) }
                    .setNegativeButton(android.R.string.ok, null)
                    .show()
            }
        }, "quran-text").start()
    }

    private companion object {
        const val TADARUS = "com.tadarose_quran"
    }

    private fun arabicDigits(n: Int): String = n.toString().map { '٠' + (it - '0') }.joinToString("")
}
