package com.yegorkapomidorka.headswap.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.prayer.Adhkar
import com.yegorkapomidorka.headswap.prayer.CalcMethod
import com.yegorkapomidorka.headswap.prayer.Madhab
import com.yegorkapomidorka.headswap.prayer.Prayer
import com.yegorkapomidorka.headswap.prayer.PrayerAlarmHealth
import com.yegorkapomidorka.headswap.prayer.PrayerAlarms
import com.yegorkapomidorka.headswap.prayer.AwqafSync
import com.yegorkapomidorka.headswap.prayer.PrayerLocation
import com.yegorkapomidorka.headswap.prayer.PrayerPlan
import com.yegorkapomidorka.headswap.prayer.PrayerPlayer
import com.yegorkapomidorka.headswap.prayer.PrayerPrefs
import com.yegorkapomidorka.headswap.prayer.PrayerTimes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * HOG CarLink: «Намаз и азкары». Время на сегодня по месту телефона, азан и икама по местному времени,
 * азкары утра и вечера (синтез речи) и напоминания зикра. Звук - в машине, вне машины - уведомления.
 */
class PrayerScreen(host: MainActivity) : Screen(host) {
    override val view: View
    private val prefs = PrayerPrefs(ctx)
    private val hm = DateTimeFormatter.ofPattern("HH:mm")
    private val timesBox: LinearLayout
    private val nextText: TextView
    private val placeText: TextView
    /** HOG (ADR 0048): откуда времена - таблица министерства или расчёт на телефоне (с указанием источника). */
    private val sourceText: TextView
    /** HOG (04 R7): «صحة التنبيه» - последний будильник, разрешения, поведение вне машины. */
    private val healthBox: LinearLayout
    private val voiceHint: View
    private val settingsBox: LinearLayout
    private var awaitingLocation = false
    private var lastMinute = -1L

    init {
        val c = ctx
        val body = c.vbox(12).apply { pad(c, 16, 4, 16, 24) }

        // --- сегодня ---
        val today = c.card().apply { pad(c, 16, 16, 16, 16) }
        val tbox = c.vbox(6)
        placeText = c.text("", 14f, 400, c.clr(R.color.on2))
        nextText = c.text("", 18f, 600, c.clr(R.color.acc))
        timesBox = c.vbox(2)
        sourceText = c.text("", 12f, 400, c.clr(R.color.on2))
        tbox.addView(placeText)
        tbox.addView(nextText)
        tbox.addView(timesBox, lp(MATCH, WRAP))
        tbox.addView(sourceText, lp(MATCH, WRAP))
        tbox.addView(c.tonalButton(c.getString(R.string.pr_locate)).apply { setOnClickListener { locate() } }, lp(MATCH, c.dp(48)))
        tbox.addView(c.linkButton(c.getString(R.string.pr_city)).apply { setOnClickListener { askCity() } }, lp(MATCH, c.dp(48)))
        today.addView(tbox, lp(MATCH, WRAP))
        body.addView(today, lp(MATCH, WRAP))

        // --- صحة التنبيه (04 R7) ---
        healthBox = c.card().apply { pad(c, 16, 12, 16, 12) }
        body.addView(healthBox, lp(MATCH, WRAP))

        body.addView(ToggleRow(c, c.getString(R.string.pr_enable), c.getString(R.string.pr_enable_sub), prefs.enabled) {
            prefs.enabled = it
            if (it && !prefs.hasLocation) locate()
            PrayerAlarms.reschedule(c)
            refresh()
        }.view, lp(MATCH, WRAP))

        // --- слушать сейчас ---
        body.addView(c.sectionTitle(c.getString(R.string.pr_listen_now)))
        val listen = c.vbox(8)
        // HOG (ADR 0072): азкары приостановлены - кнопок утра, вечера и текста нет
        if (Adhkar.enabled) {
            listen.addView(c.containerButton(c.getString(R.string.pr_morning)).apply { setOnClickListener { PrayerPlayer.start(c, PrayerPlayer.What.MORNING) } })
            listen.addView(c.containerButton(c.getString(R.string.pr_evening)).apply { setOnClickListener { PrayerPlayer.start(c, PrayerPlayer.What.EVENING) } })
        }
        val row = c.hbox(8)
        row.addView(c.tonalButton(c.getString(R.string.pr_test_adhan)).apply { setOnClickListener { PrayerPlayer.start(c, PrayerPlayer.What.TEST_ADHAN, Prayer.DHUHR) } }, lp(0, c.dp(52), 1f))
        row.addView(c.tonalButton(c.getString(R.string.pr_stop)).apply {
            setOnClickListener { c.startService(Intent(c, PrayerPlayer::class.java).setAction(PrayerPlayer.ACTION_STOP)) }
        }, lp(0, c.dp(52), 1f))
        listen.addView(row, lp(MATCH, WRAP))
        if (Adhkar.enabled) listen.addView(c.linkButton(c.getString(R.string.pr_read_text)).apply { setOnClickListener { showText() } })
        voiceHint = c.vbox(6).apply {
            addView(c.text(c.getString(R.string.pr_no_voice), 14f, 400, c.clr(R.color.warn)))
            addView(c.tonalButton(c.getString(R.string.pr_install_voice)).apply { setOnClickListener { installVoice() } })
            visibility = View.GONE
        }
        listen.addView(voiceHint, lp(MATCH, WRAP))
        body.addView(listen, lp(MATCH, WRAP))

        settingsBox = c.vbox(8)
        body.addView(settingsBox, lp(MATCH, WRAP))
        buildSettings()

        body.addView(c.text(c.getString(R.string.pr_credits), 12f, 400, c.clr(R.color.on2)).apply { gravity = Gravity.CENTER; pad(c, 0, 16, 0, 0) }, lp(MATCH, WRAP))
        view = scaffold(c, c.getString(R.string.pr_title), { host.back() }, body)
    }

    override fun onShow() {
        refresh()
        // HOG (ADR 0048): таблица министерства (не чаще раза в сутки) - пришли новые дни: обновить экран
        AwqafSync.maybe(ctx) { PrayerAlarms.reschedule(ctx); host.runOnUiThread { refresh() } }
        // место сменилось (поездка) - обновить тихо, если разрешение уже есть
        if (prefs.enabled && PrayerLocation.granted(ctx)) PrayerLocation.refresh(ctx) { if (it) refresh() }
    }

    override fun tick() {
        val m = System.currentTimeMillis() / 60_000
        if (m != lastMinute) refresh()
        voiceHint.visibility = if (PrayerPlayer.voiceMissing) View.VISIBLE else View.GONE
    }

    override fun onPermissionResult() {
        if (!awaitingLocation) return
        awaitingLocation = false
        if (PrayerLocation.granted(ctx)) locate()
    }

    private fun refresh() {
        lastMinute = System.currentTimeMillis() / 60_000
        val c = ctx
        timesBox.removeAllViews()
        refreshHealth()
        if (!prefs.hasLocation) {
            placeText.text = c.getString(R.string.pr_no_place)
            nextText.text = ""
            sourceText.text = ""
            return
        }
        val zone = ZoneId.systemDefault()
        val resolved = prefs.resolved(LocalDate.now(zone)) ?: return
        val day = resolved.times
        sourceText.text = c.getString(when {
            resolved.source == PrayerTimes.Source.OFFICIAL -> R.string.pr_src_official
            resolved.region != null -> R.string.pr_src_calc_jo
            else -> R.string.pr_src_calc
        })
        val tomorrow = prefs.day(LocalDate.now(zone).plusDays(1), zone) ?: return
        val method = methodName(prefs.method) + (if (prefs.methodOverride == null) " · " + c.getString(R.string.pr_auto) else "")
        placeText.text = listOf(prefs.place.ifBlank { num("%.2f, %.2f", prefs.lat, prefs.lon) }, method).joinToString(" · ")
        val now = System.currentTimeMillis()
        val next = PrayerPlan.FARD.map { it to day[it] }.firstOrNull { it.second > now } ?: (Prayer.FAJR to tomorrow[Prayer.FAJR])
        val left = (next.second - now) / 60_000
        nextText.text = c.getString(R.string.pr_next, PrayerPlayer.prayerName(c, next.first), num("%d:%02d", left / 60, left % 60))
        for (p in Prayer.values()) {
            val r = c.hbox(8).apply { pad(c, 4, 6, 4, 6) }
            val sel = p == next.first && next.second == day[p]
            val color = if (sel) c.clr(R.color.acc) else c.clr(R.color.on)
            r.addView(c.text(PrayerPlayer.prayerName(c, p), 17f, if (sel) 600 else 500, color), lp(0, WRAP, 1f))
            if (p != Prayer.SUNRISE && prefs.iqamaOn) {
                val iq = day[p] + prefs.iqamaMinutes(p) * 60_000L
                r.addView(c.text(c.getString(R.string.pr_iqama_short, fmt(iq, zone)), 14f, 400, c.clr(R.color.on2)))
            }
            // 08 R10: колонка времени растёт с шрифтом (64 dp - минимум), следующий намаз назван для TalkBack, не только цветом
            r.addView(c.text(fmt(day[p], zone), 17f, 600, color).apply { gravity = Gravity.END; minimumWidth = c.dp(64) }, lp(WRAP, WRAP))
            if (sel && android.os.Build.VERSION.SDK_INT >= 30) r.stateDescription = c.getString(R.string.pr_next_state)
            timesBox.addView(r, lp(MATCH, WRAP))
        }
    }

    private fun fmt(ms: Long, zone: ZoneId) = hm.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** HOG (04 R7): строки «صحة التنبيه»; предупреждения - цветом и нажатием (открыть нужное разрешение). */
    private fun refreshHealth() {
        val c = ctx
        healthBox.removeAllViews()
        healthBox.visibility = if (prefs.enabled) View.VISIBLE else View.GONE
        if (!prefs.enabled) return
        val am = c.getSystemService(android.app.AlarmManager::class.java)
        val exact = if (android.os.Build.VERSION.SDK_INT >= 31) am?.canScheduleExactAlarms() else null
        val notif = c.getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() ?: true
        val vol = c.getSystemService(android.media.AudioManager::class.java)?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: -1
        val s = PrayerAlarmHealth.read(c, exact, notif, prefs.soundAlways, vol)
        healthBox.addView(c.sectionTitle(c.getString(R.string.pr_health_title)))
        for (item in PrayerAlarmHealth.items(s)) {
            val text = when (item.key) {
                PrayerAlarmHealth.Key.LAST_SET -> c.getString(R.string.pr_health_set, eventLabel(s), fmt(s.at, ZoneId.systemDefault()))
                PrayerAlarmHealth.Key.LAST_FAILED -> c.getString(R.string.pr_health_failed, eventLabel(s))
                PrayerAlarmHealth.Key.LAST_OUTSIDE -> c.getString(R.string.pr_health_outside_last)
                PrayerAlarmHealth.Key.LAST_NONE -> c.getString(R.string.pr_health_none)
                PrayerAlarmHealth.Key.EXACT_OK -> c.getString(R.string.pr_health_exact_ok)
                PrayerAlarmHealth.Key.EXACT_NO -> c.getString(R.string.pr_health_exact_no)
                PrayerAlarmHealth.Key.NOTIF_OK -> c.getString(R.string.pr_health_notif_ok)
                PrayerAlarmHealth.Key.NOTIF_NO -> c.getString(R.string.pr_health_notif_no)
                PrayerAlarmHealth.Key.OUTSIDE_NONE -> c.getString(R.string.pr_health_outside_none)
                PrayerAlarmHealth.Key.OUTSIDE_SOUND -> c.getString(R.string.pr_health_outside_sound)
                PrayerAlarmHealth.Key.MEDIA_MUTED -> c.getString(R.string.pr_health_muted)
            }
            val row = c.hbox(10).apply { gravity = Gravity.CENTER_VERTICAL; pad(c, 0, 4, 0, 4) }
            row.addView(View(c).apply { background = c.oval(c.clr(if (item.ok) R.color.ok else R.color.warn)) }, lp(c.dp(8), c.dp(8)))
            row.addView(c.text(text, 14f, if (item.ok) 400 else 600, c.clr(if (item.ok) R.color.on else R.color.warn)), lp(0, WRAP, 1f))
            val open: Intent? = when (item.key) {
                PrayerAlarmHealth.Key.EXACT_NO -> Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + c.packageName))
                PrayerAlarmHealth.Key.NOTIF_NO -> Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName)
                else -> null
            }
            if (open != null) {
                row.minimumHeight = c.dp(48)
                row.setOnClickListener { try { host.startActivity(open) } catch (e: Exception) { AppLog.i("намаз: настройки не открылись: ${e.javaClass.simpleName}") } }
            }
            healthBox.addView(row, lp(MATCH, WRAP))
        }
    }

    private fun eventLabel(s: PrayerAlarmHealth.Status): String {
        val c = ctx
        val name = PrayerPlayer.prayerName(c, s.prayer ?: Prayer.DHUHR)
        return when (s.kind) {
            PrayerPlan.Kind.ADHAN -> c.getString(R.string.pr_adhan_of, name)
            PrayerPlan.Kind.IQAMA -> c.getString(R.string.pr_iqama_of, name)
            PrayerPlan.Kind.PRE_ADHAN -> c.getString(R.string.pr_pre_adhan_of, name)
            PrayerPlan.Kind.MORNING -> c.getString(R.string.pr_morning)
            PrayerPlan.Kind.EVENING -> c.getString(R.string.pr_evening)
            PrayerPlan.Kind.DHIKR, null -> c.getString(R.string.pr_dhikr)
        }
    }

    // ---------------- место ----------------

    private fun locate() {
        if (!PrayerLocation.granted(ctx)) {
            awaitingLocation = true
            // точное - по желанию (спутники, если нет сети); приблизительного хватает
            host.requestPermissions(arrayOf(PrayerLocation.PERMISSION, android.Manifest.permission.ACCESS_FINE_LOCATION), REQ_LOCATION)
            return
        }
        placeText.text = ctx.getString(R.string.pr_locating)
        PrayerLocation.refresh(ctx) { ok ->
            refresh()
            // после refresh: иначе «место не задано» затирает причину
            if (!ok) placeText.text = ctx.getString(R.string.pr_locate_failed)
        }
    }

    /** Город вручную: если геолокации нет (выключена, нет сети и спутников). */
    private fun askCity() {
        val c = ctx
        val builder = AlertDialog.Builder(host)
        // контекст диалога: текст и подсказка в цветах тёмного диалога, а не светлого экрана
        val input = android.widget.EditText(builder.context).apply {
            hint = c.getString(R.string.pr_city_hint)
            isSingleLine = true
            pad(c, 20, 12, 20, 12)
        }
        builder.setTitle(R.string.pr_city).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                placeText.text = c.getString(R.string.pr_locating)
                PrayerLocation.byName(c, name) { ok ->
                    refresh()
                    if (!ok) placeText.text = c.getString(R.string.pr_city_failed)
                }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    // ---------------- настройки ----------------

    private fun buildSettings() {
        val c = ctx
        val box = settingsBox
        box.removeAllViews()

        box.addView(c.sectionTitle(c.getString(R.string.pr_sec_adhan)))
        for (p in PrayerPlan.FARD) {
            box.addView(ToggleRow(c, PrayerPlayer.prayerName(c, p), null, prefs.adhanOn(p), 56) {
                prefs.setAdhanOn(p, it); PrayerAlarms.reschedule(c)
            }.view, lp(MATCH, WRAP))
        }
        box.addView(ToggleRow(c, c.getString(R.string.pr_sound_always), c.getString(R.string.pr_sound_always_sub), prefs.soundAlways) {
            prefs.soundAlways = it
        }.view, lp(MATCH, WRAP))
        box.addView(valueRow(c.getString(R.string.pr_adhan_sound), prefs.adhanName.ifBlank { adhanBuiltinLabel() }) { pickAdhan() })
        // HOG: напоминание до азана - в разделе азана (было в «المزيد» среди азкаров)
        box.addView(valueRow(c.getString(R.string.pr_pre_adhan), preAdhanLabel(prefs.preAdhanMinutes)) { pickPreAdhan() })

        box.addView(c.sectionTitle(c.getString(R.string.pr_sec_iqama)))
        box.addView(ToggleRow(c, c.getString(R.string.pr_iqama_on), c.getString(R.string.pr_iqama_on_sub), prefs.iqamaOn) {
            prefs.iqamaOn = it; PrayerAlarms.reschedule(c); refresh(); buildSettings()
        }.view, lp(MATCH, WRAP))
        // минуты до إقامة - только когда она включена
        if (prefs.iqamaOn) for (p in PrayerPlan.FARD) {
            box.addView(valueRow(PrayerPlayer.prayerName(c, p), c.resources.getQuantityString(R.plurals.pr_minutes_after_pl, prefs.iqamaMinutes(p), prefs.iqamaMinutes(p))) {
                pickNumber(PrayerPlayer.prayerName(c, p), 1, 60, prefs.iqamaMinutes(p)) { prefs.setIqamaMinutes(p, it) }
            })
        }

        // HOG (ADR 0072): азкары приостановлены - их настроек на экране нет (сохранённый выбор не меняется)
        if (Adhkar.enabled) {
            box.addView(c.sectionTitle(c.getString(R.string.pr_sec_adhkar)))
            box.addView(ToggleRow(c, c.getString(R.string.pr_morning), c.resources.getQuantityString(R.plurals.pr_minutes_after_fajr_pl, prefs.morningAfterFajr, prefs.morningAfterFajr), prefs.morningOn) {
                prefs.morningOn = it; PrayerAlarms.reschedule(c)
            }.view, lp(MATCH, WRAP))
            box.addView(ToggleRow(c, c.getString(R.string.pr_evening), c.resources.getQuantityString(R.plurals.pr_minutes_after_asr_pl, prefs.eveningAfterAsr, prefs.eveningAfterAsr), prefs.eveningOn) {
                prefs.eveningOn = it; PrayerAlarms.reschedule(c)
            }.view, lp(MATCH, WRAP))
            box.addView(ToggleRow(c, c.getString(R.string.pr_autoplay), c.getString(R.string.pr_autoplay_sub), prefs.adhkarAutoPlay) {
                prefs.adhkarAutoPlay = it
            }.view, lp(MATCH, WRAP))
        }

        // HOG (дизайн «تبسيط»): ежедневное - выше; реже нужное - в свёрнутых «المزيد» и «متقدّم» (ничего не убрано)
        val more = fold(box, c.getString(R.string.pr_more), moreOpen) { moreOpen = it }
        if (Adhkar.enabled) {
            more.addView(c.sectionTitle(c.getString(R.string.pr_sec_adhkar)))
            more.addView(valueRow(c.getString(R.string.pr_morning_time), c.resources.getQuantityString(R.plurals.pr_minutes_after_fajr_pl, prefs.morningAfterFajr, prefs.morningAfterFajr)) {
                pickNumber(c.getString(R.string.pr_morning_time), 0, 180, prefs.morningAfterFajr) { prefs.morningAfterFajr = it }
            })
            more.addView(valueRow(c.getString(R.string.pr_evening_time), c.resources.getQuantityString(R.plurals.pr_minutes_after_asr_pl, prefs.eveningAfterAsr, prefs.eveningAfterAsr)) {
                pickNumber(c.getString(R.string.pr_evening_time), 0, 180, prefs.eveningAfterAsr) { prefs.eveningAfterAsr = it }
            })
            more.addView(ToggleRow(c, c.getString(R.string.pr_full_repeat), c.getString(R.string.pr_full_repeat_sub), prefs.fullRepeat) {
                prefs.fullRepeat = it
            }.view, lp(MATCH, WRAP))
            more.addView(valueRow(c.getString(R.string.pr_dhikr_every), dhikrLabel(prefs.dhikrEvery)) { pickDhikr() })
            more.addView(ToggleRow(c, c.getString(R.string.pr_human), c.getString(R.string.pr_human_sub), prefs.adhkarHuman) {
                prefs.adhkarHuman = it
                buildSettings()
            }.view, lp(MATCH, WRAP))
            more.addView(valueRow(c.getString(R.string.pr_morning_audio), prefs.adhkarName(true).ifBlank { c.getString(if (prefs.adhkarHuman) R.string.pr_audio_human else R.string.pr_audio_tts) }) { pickAdhkarAudio(true) })
            more.addView(valueRow(c.getString(R.string.pr_evening_audio), prefs.adhkarName(false).ifBlank { c.getString(if (prefs.adhkarHuman) R.string.pr_audio_human else R.string.pr_audio_tts) }) { pickAdhkarAudio(false) })
            more.addView(c.text(c.getString(R.string.pr_audio_note), 14f, 400, c.clr(R.color.on2)).apply { lineHeightSp(20) })
        }

        // аудиокниги: файлы с главами с телефона (в машине - список глав, «вперёд/назад» по главам)
        more.addView(c.sectionTitle(c.getString(R.string.ab_title)))
        for (bk in com.yegorkapomidorka.headswap.prayer.AudioBook.Library(c).books()) {
            more.addView(valueRow(com.yegorkapomidorka.headswap.prayer.AudioBook.displayName(bk.name), c.resources.getQuantityString(R.plurals.ab_chapters_pl, bk.chapters.size, bk.chapters.size)) { bookMenu(bk) })
        }
        more.addView(valueRow(c.getString(R.string.ab_add), "+") { pickBook() })
        more.addView(c.text(c.getString(R.string.ab_note), 14f, 400, c.clr(R.color.on2)).apply { lineHeightSp(20) })

        val adv = fold(box, c.getString(R.string.set_group_advanced), advOpen) { advOpen = it }
        adv.addView(c.sectionTitle(c.getString(R.string.pr_sec_adhan)))
        adv.addView(valueRow(c.getString(R.string.pr_adhan_speed), speedLabel(prefs.adhanSpeed)) { pickSpeed() })
        adv.addView(valueRow(c.getString(R.string.pr_voice), prefs.ttsVoice.ifBlank { c.getString(R.string.pr_voice_default) }.let { voiceLabel(it) }) { pickVoice() })
        adv.addView(c.text(c.getString(R.string.pr_adhan_file_note), 14f, 400, c.clr(R.color.on2)).apply { lineHeightSp(20) })
        adv.addView(c.sectionTitle(c.getString(R.string.pr_sec_calc)))
        adv.addView(valueRow(c.getString(R.string.pr_method), prefs.methodOverride?.let { methodName(it) } ?: c.getString(R.string.pr_method_auto, methodName(prefs.method))) { pickMethod() })
        adv.addView(valueRow(c.getString(R.string.pr_madhab), madhabLabel(prefs.madhabOverride)) { pickMadhab() })
        for (p in Prayer.values()) {
            val v = prefs.adjust(p)
            adv.addView(valueRow(c.getString(R.string.pr_adjust_of, PrayerPlayer.prayerName(c, p)), c.getString(R.string.pr_adjust_value, if (v > 0) "+$v" else "$v")) {
                pickNumber(c.getString(R.string.pr_adjust_of, PrayerPlayer.prayerName(c, p)), -30, 30, v) {
                    // «موافق» без изменения - не выбор: иначе 0 по умолчанию отменил бы встроенную поправку Аммана (Y2)
                    if (PrayerTimes.isAdjustChange(v, it)) prefs.setAdjust(p, it)
                }
            })
        }
        adv.addView(c.text(c.getString(R.string.pr_adjust_note), 14f, 400, c.clr(R.color.on2)))
        // HOG (ревью F1): таблица министерства поправок не получает
        adv.addView(c.text(c.getString(R.string.pr_adjust_calc_only), 14f, 400, c.clr(R.color.on2)))
    }

    private var moreOpen = false
    private var advOpen = false

    /** Свёрнутый блок с заголовком-кнопкой (56 dp): возвращает контейнер для строк. */
    private fun fold(box: android.widget.LinearLayout, title: String, open: Boolean, remember: (Boolean) -> Unit): android.widget.LinearLayout {
        val c = ctx
        val inner = c.vbox(0).apply { visibility = if (open) View.VISIBLE else View.GONE }
        val arrow = c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)).apply { rotation = c.chevronRotation(open) }
        box.addView(c.hbox(10).apply {
            minimumHeight = c.dp(56)
            gravity = Gravity.CENTER_VERTICAL
            pad(c, 4, 8, 4, 0)
            background = c.rippleBg(null, 12)
            isClickable = true
            isFocusable = true
            contentDescription = title
            addView(c.text(title, 17f, 600), lp(0, WRAP, 1f))
            addView(arrow)
            setOnClickListener {
                val now = inner.visibility != View.VISIBLE
                inner.visibility = if (now) View.VISIBLE else View.GONE
                arrow.rotation = c.chevronRotation(now)
                remember(now)
            }
        }, lp(MATCH, WRAP))
        box.addView(inner, lp(MATCH, WRAP))
        return inner
    }

    private fun valueRow(title: String, value: String, onClick: () -> Unit): View {
        val c = ctx
        // HOG: длинное значение («بصوت حقيقي (تسجيلات حصن المسلم)») - под названием, а не рядом: иначе оно сжимало
        // название в два слова на строку
        val stacked = valueBelow(title, value)
        return (if (stacked) c.vbox(4) else c.hbox(12)).apply {
            minimumHeight = c.dp(56)
            pad(c, 16, 10, 16, 10)
            gravity = Gravity.CENTER_VERTICAL
            if (stacked) {
                addView(c.text(title, 16f, 500), lp(MATCH, WRAP))
                addView(c.text(value, 14f, 500, c.clr(R.color.acc)), lp(MATCH, WRAP))
            } else {
                addView(c.text(title, 16f, 500), lp(0, WRAP, 1f))
                addView(c.text(value, 15f, 500, c.clr(R.color.acc)))
            }
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 16), 16)
            isClickable = true
            setOnClickListener { onClick() }
            layoutParams = lp(MATCH, WRAP)
        }
    }

    private fun changed() {
        PrayerAlarms.reschedule(ctx)
        buildSettings()
        refresh()
    }

    private fun pickNumber(title: String, min: Int, max: Int, value: Int, set: (Int) -> Unit) {
        // NumberPicker не умеет отрицательные: сдвиг на min. Контекст диалога (тёмная тема): с контекстом экрана
        // цифры колеса берут тёмный цвет светлой темы и не видны на тёмном фоне диалога
        val builder = AlertDialog.Builder(host)
        val np = NumberPicker(builder.context).apply {
            minValue = 0
            maxValue = max - min
            this.value = value - min
            displayedValues = Array(max - min + 1) { (it + min).toString() }
            wrapSelectorWheel = false
        }
        builder.setTitle(title).setView(np)
            .setPositiveButton(android.R.string.ok) { _, _ -> set(np.value + min); changed() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun pickMethod() {
        val all = CalcMethod.values()
        val labels = arrayOf(ctx.getString(R.string.pr_method_auto, methodName(CalcMethod.forCountry(prefs.country)))) + all.map { methodName(it) }
        val sel = prefs.methodOverride?.let { all.indexOf(it) + 1 } ?: 0
        AlertDialog.Builder(host).setTitle(R.string.pr_method).setSingleChoiceItems(labels, sel) { d, i ->
            prefs.methodOverride = if (i == 0) null else all[i - 1]
            d.dismiss()
            changed()
        }.show()
    }

    private fun pickMadhab() {
        val opts = listOf(null, Madhab.SHAFI, Madhab.HANAFI)
        AlertDialog.Builder(host).setTitle(R.string.pr_madhab)
            .setSingleChoiceItems(opts.map { madhabLabel(it) }.toTypedArray(), opts.indexOf(prefs.madhabOverride)) { d, i ->
                prefs.madhabOverride = opts[i]
                d.dismiss()
                changed()
            }.show()
    }

    private fun pickDhikr() {
        val steps = PrayerPrefs.DHIKR_STEPS
        AlertDialog.Builder(host).setTitle(R.string.pr_dhikr_every)
            .setSingleChoiceItems(steps.map { dhikrLabel(it) }.toTypedArray(), steps.indexOf(prefs.dhikrEvery).coerceAtLeast(0)) { d, i ->
                prefs.dhikrEvery = steps[i]
                d.dismiss()
                changed()
            }.show()
    }

    private fun pickPreAdhan() {
        val steps = PrayerPrefs.PRE_ADHAN_STEPS
        AlertDialog.Builder(host).setTitle(R.string.pr_pre_adhan)
            .setSingleChoiceItems(steps.map { preAdhanLabel(it) }.toTypedArray(), steps.indexOf(prefs.preAdhanMinutes).coerceAtLeast(0)) { d, i ->
                prefs.preAdhanMinutes = steps[i]
                d.dismiss()
                changed()
            }.show()
    }

    private fun preAdhanLabel(m: Int) = if (m == 0) ctx.getString(R.string.pr_off) else ctx.resources.getQuantityString(R.plurals.pr_min_before_pl, m, m)

    private fun dhikrLabel(m: Int) = if (m == 0) ctx.getString(R.string.pr_off) else ctx.resources.getQuantityString(R.plurals.pr_every_min_pl, m, m)

    private fun madhabLabel(m: Madhab?): String = when (m) {
        null -> ctx.getString(R.string.pr_madhab_auto, madhabLabel(Madhab.forCountry(prefs.country)))
        Madhab.SHAFI -> ctx.getString(R.string.pr_madhab_shafi)
        Madhab.HANAFI -> ctx.getString(R.string.pr_madhab_hanafi)
    }

    private fun methodName(m: CalcMethod): String = when (m) {
        CalcMethod.JORDAN -> ctx.getString(R.string.pr_m_jordan)
        CalcMethod.MAKKAH -> ctx.getString(R.string.pr_m_makkah)
        CalcMethod.EGYPT -> ctx.getString(R.string.pr_m_egypt)
        CalcMethod.MWL -> ctx.getString(R.string.pr_m_mwl)
        CalcMethod.ISNA -> ctx.getString(R.string.pr_m_isna)
        CalcMethod.KARACHI -> ctx.getString(R.string.pr_m_karachi)
        CalcMethod.GULF -> ctx.getString(R.string.pr_m_gulf)
        CalcMethod.KUWAIT -> ctx.getString(R.string.pr_m_kuwait)
        CalcMethod.QATAR -> ctx.getString(R.string.pr_m_qatar)
        CalcMethod.DUBAI -> ctx.getString(R.string.pr_m_dubai)
        CalcMethod.TURKEY -> ctx.getString(R.string.pr_m_turkey)
        CalcMethod.SINGAPORE -> ctx.getString(R.string.pr_m_singapore)
        CalcMethod.JAKIM -> ctx.getString(R.string.pr_m_jakim)
        CalcMethod.KEMENAG -> ctx.getString(R.string.pr_m_kemenag)
        CalcMethod.TUNISIA -> ctx.getString(R.string.pr_m_tunisia)
        CalcMethod.ALGERIA -> ctx.getString(R.string.pr_m_algeria)
        CalcMethod.MOROCCO -> ctx.getString(R.string.pr_m_morocco)
        CalcMethod.FRANCE -> ctx.getString(R.string.pr_m_france)
        CalcMethod.RUSSIA -> ctx.getString(R.string.pr_m_russia)
        CalcMethod.TEHRAN -> ctx.getString(R.string.pr_m_tehran)
    }

    // ---------------- текст азкаров ----------------

    private fun showText() {
        val all = try {
            Adhkar.parse(ctx.resources.openRawResource(R.raw.adhkar_ar).use { it.readBytes().toString(Charsets.UTF_8) })
        } catch (e: Exception) {
            AppLog.e("намаз: азкары не прочитаны", e)
            return
        }
        val morningNow = java.time.LocalTime.now().hour < 12
        fun block(title: String, list: List<Adhkar.Item>) = title + "\n\n" + list.joinToString("\n\n") { item ->
            item.text + (if (item.count > 1) "  (" + ctx.getString(R.string.pr_times, item.count) + ")" else "")
        }
        val text = if (morningNow) block(ctx.getString(R.string.pr_morning), Adhkar.morning(all)) else block(ctx.getString(R.string.pr_evening), Adhkar.evening(all))
        val builder = AlertDialog.Builder(host)
        val tv = ctx.text(text, 19f, 400, ctx.dialogTextColor(builder.context)).apply {
            pad(ctx, 20, 12, 20, 12)
            setLineSpacing(0f, 1.35f)
            textDirection = View.TEXT_DIRECTION_RTL
            setTextIsSelectable(true)
        }
        builder
            .setView(android.widget.ScrollView(ctx).apply { addView(tv) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun installVoice() {
        try {
            host.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        } catch (_: Exception) {
            try {
                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts")))
            } catch (_: Exception) {
            }
        }
        PrayerPlayer.voiceMissing = false
    }

    // ---------------- свой файл азана ----------------

    private fun adhanBuiltinLabel() = ctx.getString(
        if (prefs.adhanBuiltin == PrayerPrefs.ADHAN_FAST) R.string.pr_adhan_fast else R.string.pr_adhan_calm)

    private fun speedLabel(v: Float) = ctx.getString(when {
        v >= 1.25f -> R.string.pr_speed_fast
        v > 1.01f -> R.string.pr_speed_bit
        else -> R.string.pr_speed_normal
    })

    private fun pickSpeed() {
        val speeds = PrayerPrefs.ADHAN_SPEEDS
        AlertDialog.Builder(host).setTitle(R.string.pr_adhan_speed)
            .setSingleChoiceItems(speeds.map { speedLabel(it) }.toTypedArray(), speeds.indexOfFirst { it == prefs.adhanSpeed }.coerceAtLeast(0)) { d, i ->
                prefs.adhanSpeed = speeds[i]
                d.dismiss()
                buildSettings()
            }.show()
    }

    private fun pickAdhan() {
        AlertDialog.Builder(host).setTitle(R.string.pr_adhan_sound)
            .setItems(arrayOf(ctx.getString(R.string.pr_adhan_calm), ctx.getString(R.string.pr_adhan_fast), ctx.getString(R.string.pr_adhan_file))) { _, i ->
                if (i < 2) {
                    prefs.adhanUri = ""
                    prefs.adhanName = ""
                    prefs.adhanBuiltin = if (i == 0) PrayerPrefs.ADHAN_CALM else PrayerPrefs.ADHAN_FAST
                    buildSettings()
                    // сразу послушать выбранный
                    PrayerPlayer.start(ctx, PrayerPlayer.What.TEST_ADHAN, com.yegorkapomidorka.headswap.prayer.Prayer.DHUHR)
                } else {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                    try {
                        host.startActivityForResult(pick, REQ_ADHAN_FILE)
                    } catch (e: Exception) {
                        AppLog.i("намаз: выбор файла не открылся: ${e.message}")
                    }
                }
            }.show()
    }

    override fun onActivityResultDone() = buildSettings()

    // ---------------- голос и свои записи азкаров ----------------

    private var voiceTts: TextToSpeech? = null

    /** Имя голоса Google -> «رجالي (ard)» / «نسائي (arc)»; пусто - мужской по умолчанию. */
    private fun voiceLabel(name: String): String {
        if (name == ctx.getString(R.string.pr_voice_default)) return name
        val code = name.substringAfter("-x-").substringBefore('-').ifBlank { name }
        val kind = when (com.yegorkapomidorka.headswap.prayer.TtsVoices.male(name)) {
            true -> ctx.getString(R.string.pr_voice_male)
            false -> ctx.getString(R.string.pr_voice_female)
            null -> ctx.getString(R.string.pr_voice_n, "")
        }
        return "$kind ($code)" + if ("network" in name) " · " + ctx.getString(R.string.pr_voice_online) else ""
    }

    /** Список арабских голосов движка; выбор сразу озвучивает образец. */
    private fun pickVoice() {
        val c = ctx
        voiceTts?.shutdown()
        val engine = try { c.packageManager.getPackageInfo("com.google.android.tts", 0); "com.google.android.tts" } catch (_: Exception) { null }
        var tts: TextToSpeech? = null
        tts = TextToSpeech(c, { status ->
            val t = tts ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            val voices = try {
                t.voices?.filter { it.locale.language == "ar" && !it.isNetworkConnectionRequired }?.sortedBy { it.name }.orEmpty() +
                    (t.voices?.filter { it.locale.language == "ar" && it.isNetworkConnectionRequired }?.sortedBy { it.name }.orEmpty())
            } catch (_: Exception) {
                emptyList()
            }
            host.runOnUiThread {
                if (voices.isEmpty()) {
                    PrayerPlayer.voiceMissing = true
                    return@runOnUiThread
                }
                val labels = arrayOf(c.getString(R.string.pr_voice_default)) + voices.map { voiceLabel(it.name) }
                val sel = voices.indexOfFirst { it.name == prefs.ttsVoice }.let { if (it < 0) 0 else it + 1 }
                AlertDialog.Builder(host).setTitle(R.string.pr_voice)
                    .setSingleChoiceItems(labels, sel) { _, i ->
                        prefs.ttsVoice = if (i == 0) "" else voices[i - 1].name
                        t.setLanguage(java.util.Locale("ar"))
                        val v = if (i > 0) voices[i - 1]
                            else com.yegorkapomidorka.headswap.prayer.TtsVoices.preferredMale(voices.map { it.name })?.let { n -> voices.first { it.name == n } }
                        if (v != null) t.voice = v
                        t.speak(Adhkar.SHORT[0], TextToSpeech.QUEUE_FLUSH, null, "sample")
                    }
                    .setPositiveButton(android.R.string.ok) { _, _ -> buildSettings() }
                    .setOnDismissListener { t.shutdown(); voiceTts = null }
                    .show()
            }
        }, engine)
        voiceTts = tts
    }

    private fun pickBook() {
        // можно выбрать сразу несколько файлов: каждый станет отдельным списком
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            host.startActivityForResult(pick, REQ_BOOK_FILE)
        } catch (e: Exception) {
            AppLog.i("книга: выбор файла не открылся: ${e.message}")
        }
    }

    private fun bookMenu(b: com.yegorkapomidorka.headswap.prayer.AudioBook.Book) {
        val ab = com.yegorkapomidorka.headswap.prayer.AudioBook
        val label = ctx.getString(R.string.ab_chapter)
        val resume = if (b.lastPosMs > 0) b.chapterAt(b.lastPosMs).let { i -> ctx.getString(R.string.qr_continue, b.title(i, label)) }
            else ctx.getString(R.string.ab_from_start)
        AlertDialog.Builder(host).setTitle(ab.displayName(b.name))
            .setItems(arrayOf(resume, ctx.getString(R.string.ab_pick_chapter), ctx.getString(R.string.ab_remove))) { _, i ->
                when (i) {
                    0 -> PrayerPlayer.book(ctx, b.id)
                    1 -> AlertDialog.Builder(host).setTitle(ab.displayName(b.name))
                        .setItems(b.chapters.indices.map { k -> b.title(k, label) + (b.length(k).takeIf { it > 0 }?.let { "  ·  " + ab.clock(it) } ?: "") }.toTypedArray()) { _, k ->
                            PrayerPlayer.book(ctx, b.id, b.start(k))
                        }.show()
                    2 -> {
                        // только из списка: файл на телефоне остаётся
                        com.yegorkapomidorka.headswap.prayer.AudioBook.Library(ctx).remove(b.id)
                        try {
                            ctx.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(b.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } catch (_: Exception) {
                        }
                        buildSettings()
                    }
                }
            }.show()
    }

    private fun pickAdhkarAudio(morning: Boolean) {
        AlertDialog.Builder(host).setTitle(if (morning) R.string.pr_morning_audio else R.string.pr_evening_audio)
            .setItems(arrayOf(ctx.getString(R.string.pr_audio_tts), ctx.getString(R.string.pr_adhan_file))) { _, i ->
                if (i == 0) {
                    prefs.setAdhkarFile(morning, "", "")
                    buildSettings()
                } else {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                    try {
                        host.startActivityForResult(pick, if (morning) REQ_MORNING_FILE else REQ_EVENING_FILE)
                    } catch (e: Exception) {
                        AppLog.i("намаз: выбор файла не открылся: ${e.message}")
                    }
                }
            }.show()
    }

    companion object {
        /** Значение под названием, когда вместе они не помещаются в строку телефона (под тестом). */
        fun valueBelow(title: String, value: String): Boolean = value.length > 24 || title.length + value.length > 40

        const val REQ_LOCATION = 45
        const val REQ_ADHAN_FILE = 46
        const val REQ_MORNING_FILE = 48
        const val REQ_EVENING_FILE = 49
        const val REQ_BOOK_FILE = 50

        /** Аудиокнига выбрана: постоянное разрешение, главы из тегов файла, длительность; в библиотеку. */
        fun onBookPicked(act: Activity, resultCode: Int, data: Intent?) {
            if (resultCode != Activity.RESULT_OK || data == null) return
            val clip = data.clipData
            val uris = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data.data)
            for (u in uris) addBook(act, u)
        }

        private fun addBook(act: Activity, uri: android.net.Uri) {
            try {
                act.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                AppLog.i("книга: постоянное разрешение на файл не дано: ${e.message}")
            }
            val name = try {
                act.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Exception) {
                null
            } ?: uri.lastPathSegment ?: ""
            val chapters = try {
                act.contentResolver.openInputStream(uri)?.use { inp ->
                    val buf = ByteArray(1 shl 20)
                    var n = 0
                    while (n < buf.size) {
                        val r = inp.read(buf, n, buf.size - n)
                        if (r <= 0) break
                        n += r
                    }
                    com.yegorkapomidorka.headswap.prayer.AudioBook.oggChapters(buf.copyOf(n))
                } ?: emptyList()
            } catch (e: Exception) {
                AppLog.i("книга: главы не прочитаны: ${e.message}")
                emptyList()
            }
            val dur = try {
                android.media.MediaMetadataRetriever().use { r ->
                    r.setDataSource(act, uri)
                    r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                }
            } catch (_: Exception) {
                0L
            }
            com.yegorkapomidorka.headswap.prayer.AudioBook.Library(act).add(uri.toString(), name, dur, chapters)
            AppLog.i("книга: добавлена, глав ${chapters.size}, ${dur / 1000} с")
        }

        /** Своя запись азкаров утра/вечера: постоянное разрешение и имя. */
        fun onAdhkarPicked(act: Activity, morning: Boolean, resultCode: Int, data: Intent?) {
            val uri = data?.data ?: return
            if (resultCode != Activity.RESULT_OK) return
            try {
                act.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                AppLog.i("намаз: постоянное разрешение на файл не дано: ${e.message}")
            }
            val name = try {
                act.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Exception) {
                null
            } ?: uri.lastPathSegment ?: ""
            PrayerPrefs(act).setAdhkarFile(morning, uri.toString(), name)
            AppLog.i("намаз: своя запись азкаров (${if (morning) "утро" else "вечер"}): $name")
        }

        /** Результат выбора файла (MainActivity.onActivityResult): постоянное разрешение на чтение и имя. */
        fun onAdhanPicked(act: Activity, resultCode: Int, data: Intent?) {
            val uri = data?.data ?: return
            if (resultCode != Activity.RESULT_OK) return
            try {
                act.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                AppLog.i("намаз: постоянное разрешение на файл не дано: ${e.message}")
            }
            val name = try {
                act.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Exception) {
                null
            } ?: uri.lastPathSegment ?: ""
            val p = PrayerPrefs(act)
            p.adhanUri = uri.toString()
            p.adhanName = name
            AppLog.i("намаз: свой азан: $name")
        }
    }
}
