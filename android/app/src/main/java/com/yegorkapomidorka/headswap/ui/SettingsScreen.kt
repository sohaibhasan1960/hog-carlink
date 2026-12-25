package com.yegorkapomidorka.headswap.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.yegorkapomidorka.headswap.AppLocale
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.AppTheme
import com.yegorkapomidorka.headswap.BridgeService
import com.yegorkapomidorka.headswap.BuildConfig
import com.yegorkapomidorka.headswap.CarLifeState
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaDensity
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.aa.BridgeMode
import com.yegorkapomidorka.headswap.aa.CAR_MAKES
import com.yegorkapomidorka.headswap.aa.CallStateSource
import com.yegorkapomidorka.headswap.aa.CarPreset
import com.yegorkapomidorka.headswap.aa.CustomVideoMode
import com.yegorkapomidorka.headswap.aa.EQ_BAND_MAX
import com.yegorkapomidorka.headswap.aa.EQ_BAND_MIN
import com.yegorkapomidorka.headswap.aa.EQ_FREQS
import com.yegorkapomidorka.headswap.aa.EQ_PREAMP_MAX
import com.yegorkapomidorka.headswap.aa.EQ_PREAMP_MIN
import com.yegorkapomidorka.headswap.aa.EqPreset
import com.yegorkapomidorka.headswap.aa.EqSettings
import com.yegorkapomidorka.headswap.aa.FpsSetting
import com.yegorkapomidorka.headswap.aa.MicMode
import com.yegorkapomidorka.headswap.aa.MusicRate
import com.yegorkapomidorka.headswap.aa.VideoMode
import com.yegorkapomidorka.headswap.desktop.DesktopAppCatalog
import com.yegorkapomidorka.headswap.dex.DelegatedDesktopAccess
import com.yegorkapomidorka.headswap.dex.DesktopAudioAccess
import com.yegorkapomidorka.headswap.dex.DesktopPick
import com.yegorkapomidorka.headswap.dex.DexPrefs
import com.yegorkapomidorka.headswap.link.car.CarNetwork
import com.yegorkapomidorka.headswap.link.car.CarPairing
import com.yegorkapomidorka.headswap.link.car.CarProfile
import com.yegorkapomidorka.headswap.link.car.CarWifi
import com.yegorkapomidorka.headswap.link.car.WifiQr
import com.yegorkapomidorka.headswap.link.car.WifiScan
import com.yegorkapomidorka.headswap.link.diag.NetProbe
import com.yegorkapomidorka.headswap.update.UpdatePrefs
import com.yegorkapomidorka.headswap.update.Updater
import java.text.NumberFormat
import java.util.Locale

/** Шапка «назад + заголовок» и прокручиваемое тело. */
/** Метка заголовка [scaffold]: по ней MainActivity берёт название экрана для TalkBack (accessibilityPaneTitle). */
const val SCREEN_TITLE_TAG = "screen_title"

fun scaffold(ctx: Context, title: String, onBack: () -> Unit, body: View): LinearLayout = ctx.vbox().apply {
    val header = ctx.hbox(4).apply {
        pad(ctx, 4, 8, 8, 0)
        addView(ctx.iconButton(R.drawable.ic_back, ctx.clr(R.color.on), ctx.getString(R.string.set_back)).apply { setOnClickListener { onBack() } })
        // 08 R5(ج): заголовок экрана - заголовок для TalkBack; метка - для заголовка окна в MainActivity (08 R5(د))
        addView(ctx.text(title, 22f, 600).apply { isAccessibilityHeading = true; tag = SCREEN_TITLE_TAG })
    }
    // 08 R4(ج): 64 dp - минимум, при крупном шрифте шапка растёт, а не режет заголовок
    header.minimumHeight = ctx.dp(64)
    addView(header, lp(MATCH, WRAP))
    addView(ScrollView(ctx).apply {
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
    }, lp(MATCH, 0, 1f))
}

/** Разделы настроек: на главном экране по строке на каждый, внутри — свой экран (SettingsSectionScreen). */
enum class SettingsSection(val key: String, val titleRes: Int, val iconRes: Int) {
    /** Режим моста: Android Auto / Headswap Desktop и активация рабочего стола с ПК. */
    MODE("mode", R.string.bm_title, R.drawable.ic_plug),
    APPEARANCE("appearance", R.string.set_sec_appearance, R.drawable.ic_palette),
    VIDEO("video", R.string.set_video, R.drawable.ic_video),
    SOUND("sound", R.string.set_sec_sound, R.drawable.ic_mic),

    /** Эквалайзер: вход из «Звук и микрофон», на главном экране своей строки нет. */
    EQ("eq", R.string.eq_title, R.drawable.ic_equalizer),
    HEADUNIT("headunit", R.string.set_sec_headunit, R.drawable.ic_car),

    /** Каталог чужих AA-приложений (Fermata Auto, ParkedTube, AABrowser) и предупреждение про видео в движении. */
    APPS("apps", R.string.set_sec_apps, R.drawable.ic_open),

    /** Беспровод: только в сборке с BuildConfig.WIRELESS_BETA. */
    WIRELESS("wireless", R.string.wl_title, R.drawable.ic_wifi),
    UPDATES("updates", R.string.upd_title, R.drawable.ic_download),

    /** HOG CarLink: поддержка - свой экран (SupportScreen), не SettingsSectionScreen. */
    SUPPORT("support", R.string.sup_title, R.drawable.ic_report);

    companion object {
        /** Разделы этой сборки: без беты беспровода его нет ни в меню, ни по ключу; без обновлений - их раздела. */
        fun shown(): List<SettingsSection> = values().filter {
            (it != WIRELESS || BuildConfig.WIRELESS_BETA) && (it != UPDATES || Updater.ENABLED)
        }

        fun byKey(key: String?): SettingsSection? = shown().firstOrNull { it.key == key }

        /** Строки главного экрана настроек: подразделы (EQ) открываются из своих разделов. */
        fun menu(): List<SettingsSection> = shown().filter { it != EQ }
    }
}

private val LANGS = listOf(
    AppLocale.SYSTEM to R.string.lang_system,
    "en" to R.string.lang_en,
    "ru" to R.string.lang_ru,
    "ar" to R.string.lang_ar,
)

private val THEMES = listOf(
    AppTheme.SYSTEM to R.string.theme_system,
    AppTheme.LIGHT to R.string.theme_light,
    AppTheme.MEDIUM to R.string.theme_medium,
    AppTheme.DARK to R.string.theme_dark,
)

private val MICS = listOf(
    Triple(MicMode.CAR, R.string.mic_car_title, R.string.mic_car_sub),
    Triple(MicMode.PHONE, R.string.mic_phone_title, R.string.mic_phone_sub),
    Triple(MicMode.AUTO, R.string.mic_auto_title, R.string.mic_auto_sub),
)

private val EQ_PRESETS = listOf(
    EqPreset.FLAT to R.string.eq_preset_flat,
    EqPreset.BASS to R.string.eq_preset_bass,
    EqPreset.VOCAL to R.string.eq_preset_vocal,
    EqPreset.ROCK to R.string.eq_preset_rock,
    EqPreset.ELECTRONIC to R.string.eq_preset_electronic,
    EqPreset.CUSTOM to R.string.eq_preset_custom,
)

private fun Context.eqPresetName(p: EqPreset): String = getString(EQ_PRESETS.first { it.first == p }.second)

/** Состояние активации рабочего стола с ПК: подпись и цвет. Дёшево (проверка четырёх разрешений), годится для тикера. */
private fun Context.desktopActivation(): Pair<String, Int> = when (DelegatedDesktopAccess.status(this)) {
    DelegatedDesktopAccess.Status.READY -> getString(R.string.bm_act_on) to R.color.ok
    DelegatedDesktopAccess.Status.PERMISSION_LOST -> getString(R.string.bm_act_lost) to R.color.warn
    DelegatedDesktopAccess.Status.INACTIVE -> getString(R.string.bm_act_off) to R.color.warn
}

private fun Context.micMissing(aa: AaPrefs): Boolean =
    aa.micMode != MicMode.CAR && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

/** Строка состояния обновлений и её цвет: одна и та же на главном экране и в разделе «Обновления». */
private fun Context.updateStatus(): Pair<String, Int> {
    val rel = Updater.available(this)
    val err = Updater.error
    return when {
        Updater.step == Updater.Step.CHECKING -> getString(R.string.upd_status_checking) to R.color.on2
        Updater.step == Updater.Step.DOWNLOADING -> getString(R.string.upd_status_downloading, rel?.version ?: "", Updater.progress) to R.color.on2
        Updater.step == Updater.Step.INSTALLING -> getString(R.string.upd_status_installing) to R.color.on2
        err != null -> err.get(this) to R.color.warn
        rel != null -> getString(R.string.upd_status_available, rel.version) to R.color.acc
        UpdatePrefs(this).lastCheck > 0 -> getString(R.string.upd_status_latest) to R.color.ok
        else -> getString(R.string.upd_status_never) to R.color.on2
    }
}

/** HOG: «متقدّم» раскрыт (пока жив процесс; по умолчанию свёрнут). */
private var advancedOpen = false

/** Заголовок-раскрывашка со стрелкой (56 dp): касание раскрывает/сворачивает [card]; TalkBack слышит состояние. */
private fun collapsibleHeader(c: Context, card: View, label: String, onToggle: (Boolean) -> Unit): View {
    val arrow = c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2))
    var header: View? = null
    fun mark() {
        val open = card.visibility == View.VISIBLE
        arrow.rotation = c.chevronRotation(open)
        // HOG: TalkBack должен знать, раскрыт ли раздел (ревью 2026-12-03, п.62)
        header?.let { h ->
            val state = c.getString(if (open) R.string.set_state_expanded else R.string.set_state_collapsed)
            if (android.os.Build.VERSION.SDK_INT >= 30) h.stateDescription = state
            else h.contentDescription = "$label, $state"
        }
    }
    return c.hbox(10).apply {
        header = this
        pad(c, 4, 0, 4, 0)
        minimumHeight = c.dp(56)
        gravity = Gravity.CENTER_VERTICAL
        background = c.rippleBg(null, 12)
        isClickable = true
        isFocusable = true
        contentDescription = label
        addView(c.text(label, 17f, 600), lp(0, WRAP, 1f))
        addView(arrow)
        setOnClickListener {
            val open = card.visibility != View.VISIBLE
            onToggle(open)
            card.visibility = if (open) View.VISIBLE else View.GONE
            mark()
        }
        mark()
    }
}

/** Главный экран настроек: разделы с текущими значениями, помощь, версия. */
class SettingsScreen(host: MainActivity) : Screen(host) {
    /** HOG: число приложений для ГУ, посчитанное при показе экрана; -1 - пересчитать. Объявлено до init: refreshSummaries зовётся из него. */
    private var appsCount = -1
    private val aa = AaPrefs(ctx)
    private val summaries = HashMap<SettingsSection, TextView>()
    override val view: View

    init {
        val c = ctx
        val body = c.vbox(12).apply { pad(c, 16, 4, 16, 16) }

        // HOG CarLink (дизайн «تبسيط»): вверху - то, чем пользуются; «متقدّم» (связь, видео, сертификат,
        // для разработчиков) свёрнут. Молитва, Коран, приложения машины и поддержка - плитки главного экрана, здесь не повторяются.
        val menu = SettingsSection.menu()
        val everyday = listOf(SettingsSection.SOUND, SettingsSection.APPEARANCE, SettingsSection.UPDATES).filter { it in menu }
        val onHome = setOf(SettingsSection.APPS, SettingsSection.SUPPORT)
        // всё остальное, в т.ч. новые разделы из апстрима, - в «متقدّم», чтобы не потерялось
        val advanced = menu.filter { it !in everyday && it !in onHome }

        body.addView(c.sectionTitle(c.getString(R.string.set_group_use)))
        val use = c.card()
        for ((i, s) in everyday.withIndex()) {
            if (i > 0) use.addView(c.divider())
            use.addView(sectionRow(s))
        }
        use.addView(c.divider())
        use.addView(navRow(R.drawable.ic_car, c.getString(R.string.obd_title), c.getString(R.string.obd_sub)) { host.showObd() })
        body.addView(use, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.set_help)))
        val links = c.card().apply {
            addView(link(R.drawable.ic_report, c.getString(R.string.set_report_title), c.getString(R.string.set_report_note), false) { LogShare.shareReport(c) })
            addView(c.divider())
            addView(link(R.drawable.ic_check, c.getString(R.string.set_check_ready), null, false) { host.showOnboarding(checklist = true) })
            addView(c.divider())
            // HOG CarLink (01 R5 / 03 R6 м2): режим установки для центров - все шаги, проверка пробуждения и подключения, отчёт
            addView(link(R.drawable.ic_car, c.getString(R.string.set_install_mode), c.getString(R.string.set_install_mode_sub), false) { host.showOnboarding(install = true) })
            addView(c.divider())
            addView(link(R.drawable.ic_share, c.getString(R.string.home_share), c.getString(R.string.home_tile_share_sub), false) { shareHogApp(c) })
            // HOG CarLink (ADR 0095): сам файл этой версии - для тестовых сборок и для тех, у кого нет интернета.
            // В сборке продавца строки нет: её поведение эта функция не меняет.
            if (!com.yegorkapomidorka.headswap.AppBrand.isSeller) {
                addView(c.divider())
                addView(link(R.drawable.ic_download, c.getString(R.string.share_apk_title), c.getString(R.string.share_apk_sub), false) { confirmShareApk() })
            }
            addView(c.divider())
            // HOG CarLink: согласие на общую базу машин (CarPrints) - включить или отозвать
            addView(ToggleRow(c, c.getString(R.string.carprint_set_title), c.getString(R.string.carprint_set_sub),
                com.yegorkapomidorka.headswap.support.CarPrints.consentOn(c), standalone = false) { on ->
                com.yegorkapomidorka.headswap.support.CarPrints.setConsent(c, on)
            }.view)
            addView(c.divider())
            addView(link(R.drawable.ic_logo, c.getString(R.string.about_title), c.getString(R.string.about_note), false) { host.showAbout() })
        }
        body.addView(links, lp(MATCH, WRAP))

        val adv = c.card().apply {
            for ((i, s) in advanced.withIndex()) {
                if (i > 0) addView(c.divider())
                addView(sectionRow(s))
            }
            addView(c.divider())
            addView(link(R.drawable.ic_alert, c.getString(R.string.diag_settings_item), null, false) { host.showDiag() })
            addView(c.divider())
            addView(link(R.drawable.ic_refresh_btn, c.getString(R.string.set_rerun_setup), null, false) { host.showOnboarding(rerun = true) })
            addView(c.divider())
            // HOG CarLink (03 R3): машина вручную (CarChooser), если её не узнали по экрану
            addView(link(R.drawable.ic_car, c.getString(R.string.set_car_model), c.getString(R.string.set_car_model_sub), false) { host.showOnboarding(startAt = StepId.CAR) })
            addView(c.divider())
            addView(link(R.drawable.ic_terminal, c.getString(R.string.set_for_devs), null, true) { host.showDev() })
            visibility = if (advancedOpen) View.VISIBLE else View.GONE
        }
        body.addView(advancedHeader(adv), lp(MATCH, WRAP))
        body.addView(adv, lp(MATCH, WRAP))

        body.addView(View(c), lp(MATCH, c.dp(12), 1f))
        val ver = try {
            c.packageManager.getPackageInfo(c.packageName, 0).versionName
        } catch (_: Exception) {
            "?"
        }
        body.addView(c.text(c.getString(R.string.set_footer, ver), 14f, 400, c.clr(R.color.on2)).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))

        refreshSummaries()
        view = scaffold(c, c.getString(R.string.set_title), { host.back() }, body)
    }

    override fun onShow() {
        appsCount = -1      // HOG: экран снова на виду (могли поставить/удалить приложение) - пересчитать один раз
        refreshSummaries()
    }

    override fun tick() = refreshSummaries()

    override fun onPermissionResult() {
        appsCount = -1
        refreshSummaries()
    }

    /** Заголовок «متقدّم» со стрелкой: касание раскрывает/сворачивает [card] (56 dp, читается TalkBack как кнопка). */
    private fun advancedHeader(card: View): View = collapsibleHeader(ctx, card, ctx.getString(R.string.set_group_advanced)) { advancedOpen = it }

    /** HOG CarLink: строка в стиле разделов (значок на плашке, подпись, стрелка) для своих экранов. */
    private fun navRow(icon: Int, title: String, sub: String, onClick: () -> Unit): View {
        val c = ctx
        return c.hbox(14).apply {
            pad(c, 14, 12, 12, 12)
            minimumHeight = c.dp(76)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener { onClick() }
            addView(FrameLayout(c).apply {
                background = c.shape(c.clr(R.color.pric), 14)
                addView(c.icon(icon, 22, c.clr(R.color.acc)), FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            }, c.lpDp(c.dp(44), 44))
            addView(c.vbox(2).apply {
                addView(c.text(title, 17f, 500))
                addView(c.text(sub, 14f, 400, c.clr(R.color.on2)).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }, lp(0, WRAP, 1f))
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
        }
    }

    private fun sectionRow(s: SettingsSection): View {
        val c = ctx
        val sum = c.text("", 14f, 400, c.clr(R.color.on2)).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        summaries[s] = sum
        return c.hbox(14).apply {
            pad(c, 14, 12, 12, 12)
            minimumHeight = c.dp(76)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener { host.showSettingsSection(s) }
            val badge = FrameLayout(c).apply {
                background = c.shape(c.clr(R.color.pric), 14)
                addView(c.icon(s.iconRes, 22, c.clr(R.color.acc)), FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            }
            addView(badge, c.lpDp(c.dp(44), 44))
            val col = c.vbox(2).apply {
                addView(c.text(c.getString(s.titleRes), 17f, 500))
                addView(sum)
            }
            addView(col, lp(0, WRAP, 1f))
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
        }
    }

    /** Подписи под разделами: текущие значения, а при проблеме — её описание цветом предупреждения. */
    private fun refreshSummaries() {
        val c = ctx
        fun set(s: SettingsSection, text: String, color: Int = R.color.on2) {
            val tv = summaries[s] ?: return
            if (tv.text.toString() != text) tv.text = text
            tv.setTextColor(c.clr(color))
        }
        val bridgeMode = BridgeMode.effective(aa.bridgeMode, Build.VERSION.SDK_INT)
        if (bridgeMode == BridgeMode.DESKTOP) {
            val (act, actColor) = c.desktopActivation()
            set(SettingsSection.MODE, c.getString(R.string.bm_sum_state, c.getString(R.string.bm_desktop), act), actColor)
        } else {
            set(SettingsSection.MODE, c.getString(R.string.bm_aa))
        }

        val lang = c.getString(LANGS.firstOrNull { it.first == AppLocale.get(c) }?.second ?: R.string.lang_system)
        val theme = c.getString(THEMES.firstOrNull { it.first == AppTheme.get(c) }?.second ?: R.string.theme_system)
        set(SettingsSection.APPEARANCE, c.getString(R.string.set_sum_appearance, lang, theme))

        val mode = c.getString(if (aa.transcode) R.string.set_transcode_title else R.string.set_direct_title)
        val geo = aa.videoGeometry.effective(aa.transcode)
        val res = if (geo is VideoMode) c.getString(geo.titleRes) else geo.outLabel
        val dpi = aa.aaDensity.takeIf { it != AaDensity.AUTO }?.let { c.getString(R.string.set_sum_density, it) }
        set(SettingsSection.VIDEO, listOfNotNull(mode, res, dpi, c.getString(aa.fpsSetting.titleRes)).joinToString(" · "))

        if (c.micMissing(aa)) {
            set(SettingsSection.SOUND, c.getString(R.string.mic_no_permission), R.color.warn)
        } else {
            val mic = c.getString(R.string.set_sum_mic, c.getString(MICS.first { it.first == aa.micMode }.second))
            val eq = if (aa.usbAudio && !aa.eq.isFlat) c.getString(R.string.eq_sum, c.eqPresetName(aa.eqPreset)) else null
            set(SettingsSection.SOUND, listOfNotNull(if (aa.usbAudio) c.getString(R.string.set_usb_audio_title) else null, eq, mic).joinToString(" · "))
        }

        set(SettingsSection.HEADUNIT, c.getString(R.string.set_sum_headunit, aa.certSet.uppercase()))

        // HOG: список приложений - не на каждом тике (дважды в секунду PackageManager на главной нити, ревью п.57)
        // HOG (ADR 0087): в режиме рабочего стола раздел про экран машины - сводка «اختر ما يظهر» / сколько скрыто
        if (BridgeMode.effective(aa.bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP) {
            val hidden = com.yegorkapomidorka.headswap.launcher.LauncherPrefs(c).hiddenApps.size
            set(SettingsSection.APPS, if (hidden == 0) c.getString(R.string.home_tile_apps_sub_desk) else c.getString(R.string.capps_desk_sum, hidden))
        } else {
            if (appsCount < 0) appsCount = HuApps.detect(c).installed.size
            set(SettingsSection.APPS, c.getString(R.string.set_sum_apps, appsCount))
        }

        val (upd, color) = c.updateStatus()
        set(SettingsSection.UPDATES, upd, color)

        if (BuildConfig.WIRELESS_BETA) {
            val car = CarProfile(c)
            val carText = if (car.isSet) c.getString(R.string.wl_car_line, car.btName ?: car.btMac ?: "") else null
            set(SettingsSection.WIRELESS, listOfNotNull(CarLifeState.wireless ?: c.getString(R.string.wl_off), carText).joinToString(" · "))
        }
    }

    /**
     * «Поддержать Егора»: контурная пилюля под версией, открывает страницу поддержки на сайте
     * (реквизиты там, в приложении их нет). URL по языку: ru — СБП на /headswap/support/,
     * остальные — PayPal на /headswap/en/#donate (R.string.set_support_url).
     */
    /** HOG CarLink (ADR 0095): «مشاركة ملف التطبيق» - показать версию (и что она тестовая), затем отдать APK. */
    private fun confirmShareApk() {
        val c = ctx
        val info = c.applicationInfo
        if (ApkShare.route(info.splitSourceDirs) == ApkShare.Route.LINK) {
            com.yegorkapomidorka.headswap.AppLog.i("поделиться APK: split-установка, вместо файла ссылка")
            android.widget.Toast.makeText(c, R.string.share_apk_split, android.widget.Toast.LENGTH_LONG).show()
            shareHogApp(c)
            return
        }
        val ver = com.yegorkapomidorka.headswap.BuildConfig.VERSION_NAME
        val size = android.text.format.Formatter.formatShortFileSize(c, java.io.File(info.sourceDir).length()).replace(' ', '\u00A0')
        val test = ApkShare.isTestBuild(ver)
        val msg = c.getString(R.string.share_apk_confirm_msg, ver, size).let {
            if (test) c.getString(R.string.share_apk_test_warn) + "\n\n" + it else it
        }
        AlertDialog.Builder(c, R.style.Theme_Headswap_Dialog)
            .setTitle(if (test) R.string.share_apk_test_title else R.string.share_apk_confirm_title)
            .setMessage(msg)
            .setPositiveButton(R.string.share_apk_send) { _, _ -> LogShare.shareApk(c, ver, ApkShare.HOG_PREFIX) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun link(icon: Int, title: String, note: String?, chevron: Boolean, onClick: () -> Unit): View {
        val c = ctx
        return c.hbox(14).apply {
            pad(c, 16, 0, 16, 0)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener { onClick() }
            addView(c.icon(icon, 22, c.clr(R.color.on2)))
            addView(c.text(title, 16f, 500), lp(0, WRAP, 1f))
            if (note != null) addView(c.text(note, 13f, 400, c.clr(R.color.on2)))
            if (chevron) addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
            // 08 R4(ج): 56 dp - минимум, при крупном шрифте строка растёт
            minimumHeight = c.dp(56)
            layoutParams = lp(MATCH, WRAP)
        }
    }
}

/** Переключатель из нескольких кнопок в рамке; выбранная залита pric и помечена «✓». */
private class Segmented(val ctx: Context, private val labels: List<String>, sp: Float, val onPick: (Int) -> Unit) {
    private val buttons = ArrayList<TextView>()
    val view: LinearLayout = ctx.hbox().apply {
        background = ctx.shape(0, 24, ctx.clr(R.color.line), 1.5f)
        clipToOutline = true
    }

    init {
        for ((i, label) in labels.withIndex()) {
            val b = ctx.text(label, sp, 600).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                pad(ctx, 6, 0, 6, 0)
                isClickable = true
                setOnClickListener { onPick(i) }
            }
            buttons.add(b)
            view.addView(b, lp(0, ctx.dp(48), 1f))
        }
    }

    fun setSelected(sel: Int) {
        for ((i, b) in buttons.withIndex()) {
            val on = i == sel
            b.background = ctx.rippleBg(if (on) ctx.shape(ctx.clr(R.color.pric), 0) else null, 0)
            b.setTextColor(ctx.clr(if (on) R.color.onpric else R.color.on))
            b.text = if (on) "✓ ${labels[i]}" else labels[i]
        }
    }

    /** Недоступный переключатель затемнён, нажатия не проходят (клик висит на каждой кнопке, не на рамке). */
    fun setEnabled(on: Boolean) {
        view.alpha = if (on) 1f else 0.45f
        for (b in buttons) {
            b.isEnabled = on
            b.isClickable = on
        }
    }
}

/** Один раздел настроек (язык и тема, видео, звук, ГУ, обновления). */
class SettingsSectionScreen(host: MainActivity, val section: SettingsSection) : Screen(host) {
    private val aa = AaPrefs(ctx)
    /** HOG (ADR 0087): раздел APPS в режиме рабочего стола - выбор, что видно на экране машины; иначе null. */
    private val deskApps: CarScreenApps? = if (section == SettingsSection.APPS &&
        BridgeMode.effective(aa.bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP) CarScreenApps(ctx) else null
    private val langRows = LinkedHashMap<String, RadioRow>()
    private val themeRows = LinkedHashMap<String, RadioRow>()
    private val micRows = HashMap<MicMode, RadioRow>()
    private val rateRows = LinkedHashMap<MusicRate, RadioRow>()
    private var makeValue: TextView? = null
    private var modeSeg: Segmented? = null
    private var actHost: LinearLayout? = null
    private var phoneCardNote: TextView? = null
    private var phoneActivation: PhoneActivationBlock? = null
    private var wirelessAutoRow: ToggleRow? = null
    private var transcodeSeg: Segmented? = null
    private var transcodeDesc: View? = null
    private var directDesc: View? = null
    private var customResNote: TextView? = null
    private var resField: LinearLayout? = null
    private var resValue: TextView? = null
    private var resRatio: TextView? = null
    private var resSub: TextView? = null
    private var resChevron: ImageView? = null
    private var resPopup: PopupWindow? = null
    private var fpsSeg: Segmented? = null
    private var densityValue: TextView? = null
    private var densitySub: TextView? = null
    private var densityMinus: View? = null
    private var densityPlus: View? = null
    private var densityAuto: TextView? = null
    private var fpsNote: TextView? = null
    private var certSeg: Segmented? = null
    private var micNote: TextView? = null
    private val eqPresetBtns = ArrayList<Pair<TextView, EqPreset>>()
    private val eqBars = ArrayList<SeekBar>()
    private val eqValues = ArrayList<TextView>()
    private var eqPreBar: SeekBar? = null
    private var eqPreValue: TextView? = null
    private var eqUsbNote: TextView? = null
    private var eqEntrySub: TextView? = null
    private var eqEntryRow: View? = null
    /** Списки «Установлено на телефоне» и «Рекомендуем»: пересобираются при каждом возврате на экран. */
    private var appsHost: LinearLayout? = null
    private var updStatus: TextView? = null
    private var updButton: TextView? = null
    private var wlStatus: TextView? = null
    private var wlNoPermission: TextView? = null
    private var wlAwaitingPermission = false
    private var wlCarLine: TextView? = null
    private var wlCarWarn: TextView? = null
    private var wlCarForget: View? = null
    private var wlAwaitingCarPermission = false
    private var callsRow: ToggleRow? = null
    private var callsAwaitingPermission = false
    private var wlCwLine: TextView? = null
    private var wlCwSsid: EditText? = null
    private var wlCwPass: EditText? = null
    private var wlCwResult: TextView? = null
    private var wlCwForget: View? = null
    /** Запрос сети машины из «Сохранить и проверить»; null - проверки нет. */
    private var wlCwCheck: CarNetwork? = null
    private val cwHandler = Handler(Looper.getMainLooper())
    private val body: LinearLayout = ctx.vbox(6).apply { pad(ctx, 16, 4, 16, 16) }
    override val view: View

    init {
        when (section) {
            SettingsSection.MODE -> buildMode()
            SettingsSection.APPEARANCE -> buildAppearance()
            SettingsSection.VIDEO -> buildVideo()
            SettingsSection.SOUND -> buildSound()
            SettingsSection.EQ -> buildEq()
            SettingsSection.HEADUNIT -> buildHeadunit()
            // HOG (ADR 0087): в режиме рабочего стола - что видно на экране машины; видео-приложения AA - только в режиме AA
            SettingsSection.APPS -> if (deskApps != null) body.addView(deskApps.view, lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0)) else buildApps()
            SettingsSection.UPDATES -> body.addView(updateCard(), lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
            SettingsSection.WIRELESS -> body.addView(wirelessCard(), lp(MATCH, WRAP).margins(ctx, 0, 8, 0, 0))
            SettingsSection.SUPPORT -> {}      // открывается SupportScreen (MainActivity.showSettingsSection)
        }
        view = scaffold(ctx, ctx.getString(section.titleRes), { host.back() }, body)
    }

    override fun onShow() {
        if (section == SettingsSection.MODE) refreshMode()      // активацию могли выполнить, пока экран был закрыт
        if (section == SettingsSection.VIDEO) refreshVideoMode()      // своё разрешение могли поменять в разделе для разработчиков
        refreshMic()
        refreshEq()
        refreshEqEntry()
        refreshApps()
        refreshUpdate()
        refreshWireless()
        deskApps?.refresh()
        if (section == SettingsSection.APPS && deskApps == null) {
            maybeShowAppsWarning()
            // HOG CarLink: последняя версия AABrowser / Fermata - для кнопки «Обновить»
            for (app in com.yegorkapomidorka.headswap.apps.CarApp.values()) com.yegorkapomidorka.headswap.apps.CarAppInstaller.refreshLatest(ctx, app)
        }
    }

    override fun onHide() {
        resPopup?.dismiss()
        qrScan?.dismiss()
        qrScan = null
    }

    override fun tick() {
        if (section == SettingsSection.MODE) refreshMode()
        if (section == SettingsSection.APPS && deskApps == null && carAppsKey() != lastCarAppsKey) refreshApps()
        refreshUpdate()
        refreshWireless()
    }

    override fun onPermissionResult() {
        refreshMic()
        if (cwAwaitingScan) {
            cwAwaitingScan = false
            if (WifiScan.granted(ctx)) onCarWifiScan()
        }
        refreshPhoneCardPermissions()
        phoneActivation?.onPermissionResult()
        onCallsPermissionResult()
        if (cwAwaitingQr) {
            cwAwaitingQr = false
            if (QrScan.granted(ctx)) onCarWifiQr() else showCwResult(ctx.getString(R.string.wl_cw_qr_permission), R.color.warn)
        }
        if (wlAwaitingPermission) {
            wlAwaitingPermission = false
            val lan = Build.VERSION.SDK_INT < 37 || NetProbe.localNetworkGranted(ctx) == "granted"
            if (lan) startWireless() else wlNoPermission?.visibility = View.VISIBLE
        }
        if (wlAwaitingCarPermission) {
            wlAwaitingCarPermission = false
            CarPairing.start(host)      // без разрешения выбор всё равно возможен, refreshWireless предупредит
        }
        refreshWireless()
    }

    override fun onActivityResultDone() = refreshWireless()

    /** Беспровод (бета): пояснение, старт, выбор машины для автостарта по Bluetooth, отчёт. */
    private fun wirelessCard(): View {
        val c = ctx
        val card = c.vbox(8).apply {
            background = c.shape(c.clr(R.color.surf), 20)
            pad(c, 16, 12, 16, 12)
        }
        card.addView(c.text(c.getString(R.string.wl_note), 14f, 400, c.clr(R.color.on2)), lp(MATCH, WRAP))
        wlStatus = c.text("", 15f, 500).also { card.addView(it, lp(MATCH, WRAP)) }
        wlNoPermission = c.text(c.getString(R.string.wl_no_permission), 13f, 400, c.clr(R.color.warn)).apply { visibility = View.GONE }
            .also { card.addView(it, lp(MATCH, WRAP)) }
        // высота кнопок задаётся явно (как на других экранах): pill с WRAP сжимается до высоты текста
        card.addView(c.primaryButton(c.getString(R.string.wl_start), heightDp = 60, sp = 17f).apply { setOnClickListener { onWirelessStart() } },
            lp(MATCH, c.dp(60)).apply { topMargin = c.dp(4) })
        // выбор машины: дальше при её Bluetooth-подключении ожидание по Wi-Fi стартует само
        wlCarLine = c.text("", 15f, 500).also { card.addView(it, lp(MATCH, WRAP).apply { topMargin = c.dp(8) }) }
        card.addView(c.text(c.getString(R.string.wl_car_note), 13f, 400, c.clr(R.color.on2)), lp(MATCH, WRAP))
        wlCarWarn = c.text("", 13f, 400, c.clr(R.color.warn)).apply { visibility = View.GONE }.also { card.addView(it, lp(MATCH, WRAP)) }
        card.addView(c.outlineButton(c.getString(R.string.wl_car_pick), heightDp = 56, sp = 16f).apply { setOnClickListener { onCarPick() } },
            lp(MATCH, c.dp(56)))
        wlCarForget = c.outlineButton(c.getString(R.string.wl_car_forget), heightDp = 56, sp = 16f).apply {
            setOnClickListener { CarPairing.forget(c); refreshWireless() }
        }.also { card.addView(it, lp(MATCH, c.dp(56))) }
        // Wi-Fi машины: телефон входит в её точку доступа сам (WifiNetworkSpecifier), интернет остаётся на основной сети
        val cw = CarWifi(c)
        wlCwLine = c.text("", 15f, 500).also { card.addView(it, lp(MATCH, WRAP).apply { topMargin = c.dp(8) }) }
        card.addView(c.text(c.getString(R.string.wl_cw_note), 13f, 400, c.clr(R.color.on2)), lp(MATCH, WRAP))
        wlCwSsid = wifiField(c.getString(R.string.wl_cw_ssid_hint), password = false).apply { setText(cw.ssid.orEmpty()) }
            .also { it.minimumHeight = c.dp(52); card.addView(it, lp(MATCH, WRAP)) }
        wlCwPass = wifiField(c.getString(R.string.wl_cw_pass_hint), password = true).apply { setText(cw.pass) }
            .also { it.minimumHeight = c.dp(52); card.addView(it, lp(MATCH, WRAP)) }
        // HOG CarLink: имя сети из списка сетей рядом (пароль всё равно вручную: сохранённые сети телефона приложению недоступны)
        card.addView(c.outlineButton(c.getString(R.string.wl_cw_scan), heightDp = 56, sp = 16f).apply { setOnClickListener { onCarWifiScan() } },
            lp(MATCH, c.dp(56)))
        // HOG CarLink: QR-код Wi-Fi с экрана машины заполняет и имя, и пароль (WifiQr); кнопки нет, если камеры нет
        if (QrScan.hasCamera(c)) {
            card.addView(c.outlineButton(c.getString(R.string.wl_cw_qr), heightDp = 56, sp = 16f).apply { setOnClickListener { onCarWifiQr() } },
                lp(MATCH, c.dp(56)))
        }
        wlCwResult = c.text("", 13f, 400, c.clr(R.color.on2)).apply { visibility = View.GONE }.also { card.addView(it, lp(MATCH, WRAP)) }
        card.addView(c.outlineButton(c.getString(R.string.wl_cw_save), heightDp = 56, sp = 16f).apply { setOnClickListener { onCarWifiSave() } },
            lp(MATCH, c.dp(56)))
        wlCwForget = c.outlineButton(c.getString(R.string.wl_cw_forget), heightDp = 56, sp = 16f).apply {
            setOnClickListener { onCarWifiForget() }
        }.also { card.addView(it, lp(MATCH, c.dp(56))) }
        // HOG (01 R6, ADR 0046): опыт для поездок - маяк ещё и прямо на шлюз сети машины; по умолчанию выключен
        card.addView(ToggleRow(c, c.getString(R.string.wl_beacon_direct_title), c.getString(R.string.wl_beacon_direct_sub),
            com.yegorkapomidorka.headswap.link.wifi.BeaconExperiment.directed(c), standalone = false) { on ->
            com.yegorkapomidorka.headswap.link.wifi.BeaconExperiment.setDirected(c, on)
            com.yegorkapomidorka.headswap.AppLog.i("настройка: прямой маяк на ГУ (опыт) -> $on")
        }.view, lp(MATCH, WRAP))
        card.addView(c.linkButton(c.getString(R.string.wl_report), heightDp = 52, sp = 16f).apply { setOnClickListener { LogShare.shareReport(c) } },
            lp(MATCH, c.dp(52)))
        refreshWireless()
        return card
    }

    private fun refreshWireless() {
        val st = wlStatus ?: return
        val c = ctx
        val text = c.getString(R.string.wl_status_line, CarLifeState.wireless ?: c.getString(R.string.wl_off))
        if (st.text.toString() != text) st.text = text
        val car = CarProfile(c)
        val carText = c.getString(R.string.wl_car_line, if (car.isSet) car.btName ?: car.btMac ?: "" else c.getString(R.string.wl_car_none))
        wlCarLine?.let { if (it.text.toString() != carText) it.text = carText }
        wlCarForget?.visibility = if (car.isSet) View.VISIBLE else View.GONE
        // без BLUETOOTH_CONNECT (31+) система не доставляет ACL выбранной машины: триггер молчит
        val warn = when {
            !CarPairing.available(c) -> c.getString(R.string.wl_car_unavailable)
            car.isSet && !carBtGranted() -> c.getString(R.string.wl_car_no_permission)
            else -> ""
        }
        wlCarWarn?.let {
            if (it.text.toString() != warn) it.text = warn
            it.visibility = if (warn.isEmpty()) View.GONE else View.VISIBLE
        }
        val cw = CarWifi(c)      // SSID на экране показываем, в логи и отчёт он не уходит
        val cwText = c.getString(R.string.wl_cw_line, if (cw.isSet) c.getString(R.string.wl_cw_set, cw.ssid) else c.getString(R.string.wl_cw_none))
        wlCwLine?.let { if (it.text.toString() != cwText) it.text = cwText }
        wlCwForget?.visibility = if (cw.isSet) View.VISIBLE else View.GONE
    }

    private fun wifiField(hint: String, password: Boolean): EditText = EditText(ctx).apply {
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(ctx.clr(R.color.on))
        setHintTextColor(ctx.clr(R.color.on2))
        typeface = ctx.sans(400)
        background = ctx.shape(ctx.clr(R.color.surf2), 14)
        pad(ctx, 16, 0, 16, 0)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or
            if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        typeface = ctx.sans(400)      // setInputType для пароля сам ставит моноширинный
    }

    private fun showCwResult(text: String, color: Int = R.color.on2) {
        wlCwResult?.apply {
            this.text = text
            setTextColor(ctx.clr(color))
            visibility = View.VISIBLE
        }
    }

    /**
     * «Сохранить и проверить»: запрос сети машины с переднего плана, чтобы человек увидел и одобрил системный диалог (из фона
     * его не показать). Это только одобрение/проверка: через 5 с после входа запрос снимаем, дальше его держит сервис.
     */
    private fun onCarWifiSave() {
        val ssid = wlCwSsid?.text?.toString().orEmpty()
        val pass = wlCwPass?.text?.toString().orEmpty()
        if (ssid.isEmpty()) {
            showCwResult(ctx.getString(R.string.wl_cw_need_ssid), R.color.warn)
            return
        }
        CarWifi(ctx).save(ssid, pass)
        wlCwCheck?.release("recheck")
        val net = CarNetwork(ctx)
        wlCwCheck = net
        showCwResult(ctx.getString(R.string.wl_cw_checking))
        val fail = {
            if (wlCwCheck === net) {
                showCwResult(ctx.getString(R.string.wl_cw_fail), R.color.warn)
                wlCwCheck = null
            }
        }
        net.request(
            ssid, pass, CW_CHECK_TIMEOUT_MS,
            onAvailable = {
                if (wlCwCheck === net) {
                    showCwResult(ctx.getString(R.string.wl_cw_ok), R.color.ok)
                    cwHandler.postDelayed({
                        if (wlCwCheck === net) {
                            net.release("check")
                            wlCwCheck = null
                        }
                    }, CW_CHECK_HOLD_MS)
                }
            },
            onUnavailable = { fail() },
            onLost = { fail() },
        )
        refreshWireless()
    }

    private fun onCarWifiForget() {
        CarWifi(ctx).clear()
        wlCwCheck?.release("forget")
        wlCwCheck = null
        wlCwSsid?.setText("")
        wlCwPass?.setText("")
        wlCwResult?.visibility = View.GONE
        refreshWireless()
    }

    private fun carBtGranted() =
        Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** На Android 12+ перед выбором просим BLUETOOTH_CONNECT (имя устройства, доставка ACL); отказ выбор не блокирует. */
    private fun onCarPick() {
        if (!carBtGranted()) {
            wlAwaitingCarPermission = true
            host.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_CAR_BT)
            return
        }
        CarPairing.start(host)
    }

    /**
     * На Android 17+ без ACCESS_LOCAL_NETWORK LAN режется молча: сначала спрашиваем, старт - в onPermissionResult.
     * BLUETOOTH_CONNECT (Android 12+) и «Устройства поблизости» (Wi-Fi Direct) - для ветки A, без них беспровод всё равно стартует.
     */
    private fun onWirelessStart() {
        wlNoPermission?.visibility = View.GONE
        val ask = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 37 && NetProbe.localNetworkGranted(ctx) != "granted") ask += Manifest.permission.ACCESS_LOCAL_NETWORK
        if (!carBtGranted()) ask += Manifest.permission.BLUETOOTH_CONNECT
        // ветка A: вход в Wi-Fi Direct-группу ГУ; без него беспровод стартует, но только веткой B
        val p2p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        if (ctx.checkSelfPermission(p2p) != PackageManager.PERMISSION_GRANTED) {
            ask += p2p
            // Android 12 молча отклоняет FINE без COARSE в том же запросе
            if (p2p == Manifest.permission.ACCESS_FINE_LOCATION) ask += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (ask.isNotEmpty()) {
            wlAwaitingPermission = true
            host.requestPermissions(ask.toTypedArray(), REQ_LOCAL_NETWORK)
            return
        }
        startWireless()
    }

    private var cwAwaitingScan = false

    /** HOG CarLink: список сетей рядом -> имя сети машины в поле. Геолокация нужна и для разрешения, и как переключатель. */
    private fun onCarWifiScan() {
        val c = ctx
        fun warn(t: String) {
            wlCwResult?.text = t
            wlCwResult?.setTextColor(c.clr(R.color.warn))
            wlCwResult?.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
        }
        if (!WifiScan.granted(c)) {
            cwAwaitingScan = true
            host.requestPermissions(WifiScan.PERMISSIONS, REQ_WIFI_SCAN)
            return
        }
        if (!WifiScan.locationOn(c)) {
            warn(c.getString(R.string.wl_cw_scan_location))
            return
        }
        WifiScan.start(c)
        warn(c.getString(R.string.wl_cw_scanning))
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val nets = WifiScan.nearby(c)
            if (nets.isEmpty()) {
                warn(c.getString(R.string.wl_cw_scan_none))
                return@postDelayed
            }
            warn("")
            AlertDialog.Builder(c, R.style.Theme_Headswap_Dialog)
                .setTitle(R.string.wl_cw_scan_title)
                .setItems(nets.map { "${WifiScan.bars(it.level)}  ${it.ssid}" }.toTypedArray()) { _, i -> wlCwSsid?.setText(nets[i].ssid) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }, WifiScan.SETTLE_MS)
    }

    private var cwAwaitingQr = false
    private var qrScan: QrScan? = null

    /** HOG CarLink: QR-код Wi-Fi с экрана машины -> имя сети и пароль в поля (сохранение - кнопкой, как и раньше). */
    private fun onCarWifiQr() {
        val c = ctx
        if (!QrScan.granted(c)) {
            cwAwaitingQr = true
            host.requestPermissions(arrayOf(QrScan.PERMISSION), REQ_QR_SCAN)
            return
        }
        qrScan?.dismiss()
        qrScan = QrScan(
            c, c.getString(R.string.wl_cw_qr_title), c.getString(R.string.wl_cw_qr_hint),
            onText = { applyCarWifiQr(it) },
            onError = { showCwResult(c.getString(R.string.wl_cw_qr_no_camera, it), R.color.warn) },
        ).also { it.show() }
    }

    private fun applyCarWifiQr(text: String) {
        val net = WifiQr.parse(text)
        if (net == null) {
            val link = WifiQrHint.isDownloadLink(text)
            AppLog.i("QR Wi-Fi машины: не Wi-Fi код (${text.length} симв., ссылка=$link)")
            // HOG CarLink (03 R14): ссылку на загрузку не показываем, подсказываем, где искать код точки доступа
            showCwResult(if (link) ctx.getString(R.string.wl_cw_qr_download) else ctx.getString(R.string.wl_cw_qr_not_wifi, text.take(QR_SHOW_CHARS)), R.color.warn)
            return
        }
        wlCwSsid?.setText(net.ssid)
        wlCwPass?.setText(net.pass)
        AppLog.i("QR Wi-Fi машины: сеть (имя ${net.ssid.length} симв., в лог не пишем), пароль " + if (net.pass.isEmpty()) "пустой" else "${net.pass.length} симв.")
        showCwResult(ctx.getString(R.string.wl_cw_qr_filled), R.color.ok)
    }

    private fun startWireless() {
        AppLog.i("кнопка «Ждать машину по Wi-Fi»")
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_WIFI_B))
    }

    private companion object {
        /** Тот же код, что MainActivity.REQ_LOCAL_NETWORK: результат попадает в её лог. */
        const val REQ_LOCAL_NETWORK = 37
        /** BLUETOOTH_CONNECT перед выбором машины (38 занят диалогом CDM, CarPairing.REQ_CAR_PAIR). */
        const val REQ_CAR_BT = 39
        /** HOG CarLink: геолокация для списка сетей рядом (WifiScan). */
        const val REQ_WIFI_SCAN = 43      // 40 - READ_PHONE_STATE, 41 - карточка «Телефон», 42 - активация (апстрим 4.0)
        /** READ_PHONE_STATE при включении «Сообщать ГУ о звонках»; тот же код, что MainActivity.REQ_PHONE_STATE (лог результата). */
        const val REQ_PHONE_STATE = 40
        /** Разрешения карточки «Телефон» лаунчера Headswap Desktop. */
        const val REQ_PHONE_CARD = 41
        val PHONE_CARD_PERMISSIONS = listOf(
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS,
        )
        /** HOG CarLink: камера для QR-кода Wi-Fi машины (QrScan). */
        const val REQ_QR_SCAN = 44
        /** Сколько символов чужого QR показать, чтобы понять, что это было. */
        const val QR_SHOW_CHARS = 60
        /** Проверка Wi-Fi машины из настроек: сколько ждём одобрения и входа, и сколько держим сеть после входа. */
        const val CW_CHECK_TIMEOUT_MS = 60_000L
        const val CW_CHECK_HOLD_MS = 5_000L
        /** Группы выпадающего списка разрешений; WIDE_836 отдельной строкой нет (это WIDE_976 в passthrough). */
        val RES_STANDARD = listOf(VideoMode.R800, VideoMode.R1024, VideoMode.R720, VideoMode.R1080)
        val RES_WIDE = listOf(VideoMode.WIDE, VideoMode.WIDE_MID, VideoMode.WIDE_HD, VideoMode.WIDE_640, VideoMode.WIDE_2_1, VideoMode.WIDE_976)
        val RES_PORTRAIT = listOf(VideoMode.PORTRAIT_960, VideoMode.PORTRAIT_1152)
        /** Слова названия машины, которые в списке разрешений не нужны: годы, двигатель, гибрид, рестайлинг. */
        val CAR_NAME_NOISE = Regex("""(?i)(19|20)\d\d([–-](19|20)?\d\d)?|\d\.\dT|гибрид|hybrid|дорестайл|рестайлинг|restyling|facelift|pre-facelift""")
    }

    private fun note(text: String, color: Int = R.color.on2): TextView =
        ctx.text(text, 13f, 400, ctx.clr(color)).also { body.addView(it, lp(WRAP, WRAP).margins(ctx, 8, 2, 8, 0)) }

    // --- режим моста ---

    private fun buildMode() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.bm_title)))
        if (!BridgeMode.desktopSupported(Build.VERSION.SDK_INT)) {
            // ниже Android 13 режим DESKTOP недоступен и трактуется как Android Auto
            body.addView(c.text(c.getString(R.string.bm_need_13), 16f, 600, c.clr(R.color.warn)), lp(WRAP, WRAP).margins(c, 8, 4, 8, 0))
            note(c.getString(R.string.bm_aa_note))
            return
        }
        val seg = Segmented(c, listOf(c.getString(R.string.bm_aa), c.getString(R.string.bm_own_launcher)), 15f) { setBridgeMode(BridgeMode.values()[it]) }
        modeSeg = seg
        body.addView(seg.view, lp(MATCH, WRAP))
        actHost = c.vbox(8).also { body.addView(it, lp(MATCH, WRAP)) }
        refreshMode()
    }

    private fun setBridgeMode(m: BridgeMode) {
        if (aa.bridgeMode == m) return
        aa.bridgeMode = m
        val running = BridgeService.alive && CarLifeState.running
        AppLog.i("настройка: режим моста -> ${m.key}" + if (running) ", применится к следующему подключению (текущая сессия не прерывается)" else "")
        refreshMode()
    }

    private fun refreshMode() {
        val c = ctx
        val seg = modeSeg ?: return
        val desktop = aa.bridgeMode == BridgeMode.DESKTOP
        seg.setSelected(if (desktop) 1 else 0)
        refreshUsbAudio()
        val box = actHost ?: return
        if (!desktop) {
            box.visibility = View.GONE
            return
        }
        box.visibility = View.VISIBLE
        if (box.childCount == 0) buildActivation(box)      // токен создаётся только когда блок впервые понадобился
        phoneActivation?.refresh()
        wirelessAutoRow?.subView?.let { sub -> wirelessAutoSub().let { if (sub.text != it) sub.text = it } }
    }

    /** Подпись строки автоотладки: есть ли уже право (выдаёт активация) и честная оговорка о его ширине. */
    private fun wirelessAutoSub(): String {
        val c = ctx
        val wda = com.yegorkapomidorka.headswap.dex.WirelessDebugAuto
        val head = c.getString(when {
            !wda.canWrite(c) -> R.string.wda_sub_no_perm
            wda.keepRequired() -> R.string.wda_sub_keep
            else -> R.string.wda_sub_on
        })
        val stopped = if (wda.autoStopped(c)) "\n" + c.getString(R.string.wda_sub_stopped) else ""
        return head + stopped + "\n" + c.getString(R.string.wda_sub_note)
    }

    /** Блок раздела «Режим» для своего лаунчера: выбор лаунчера, под ним разрешения карточки «Телефон» (только у Headswap), активация. */
    private fun buildActivation(box: LinearLayout) {
        val c = ctx
        // карточка «Телефон» есть только у нашего лаунчера: журнал вызовов, контакты, звонок и ответ с экрана ГУ
        val permBox = c.vbox().apply { visibility = View.GONE }
        buildDesktopLauncher(box) { ownLauncher -> permBox.visibility = if (ownLauncher) View.VISIBLE else View.GONE }
        permBox.addView(c.tonalButton(c.getString(R.string.l_perm_button)).apply {
            setOnClickListener { requestPhoneCardPermissions() }
        }, c.lpDp(MATCH, 52).margins(c, 0, 12, 0, 0))
        phoneCardNote = c.text(c.getString(R.string.l_perm_summary), 13f, 400, c.clr(R.color.on2))
            .also { permBox.addView(it, lp(WRAP, WRAP).margins(c, 8, 2, 8, 0)) }
        box.addView(permBox, lp(MATCH, WRAP))
        phoneActivation = PhoneActivationBlock(host).also { box.addView(it.view, lp(MATCH, WRAP)) }
        // HOG (ADR 0071): после первой активации отладку включает и выключает само приложение
        wirelessAutoRow = ToggleRow(c, c.getString(R.string.wda_title), wirelessAutoSub(),
            com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.enabled(c)) { on ->
            com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.setEnabled(c, on)
        }.also { box.addView(it.view, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0)) }
        refreshPhoneCardPermissions()
    }

    /**
     * Лаунчер на ГУ: наш Headswap или любой установленный HOME-лаунчер (CarDash, DriveDeck) в окне над нашей панелью
     * «Назад / Домой / Недавние». Выбор пишется в DexPrefs и применяется к идущему сеансу через showDesktop: наш
     * LauncherActivity по onNewIntent перечитывает выбор. Список читаем не на главном потоке.
     */
    private fun buildDesktopLauncher(box: LinearLayout, onSelected: (ownLauncher: Boolean) -> Unit) {
        val c = ctx
        val dex = DexPrefs(c)
        var options = emptyList<DesktopAppCatalog.Entry>()
        var loaded = false      // пока список лаунчеров не прочитан, выбранный чужой не считаем пропавшим
        val rows = LinkedHashMap<String?, RadioRow>()      // ключ - «пакет/класс», null - Headswap
        fun mark() {
            val current = DesktopPick.selected(dex.desktopComponent, options)?.key      // лаунчер пропал: показываем Headswap, он и запустится
            for ((key, row) in rows) row.setSelected(key == current)
            onSelected(current == null && (loaded || dex.desktopComponent == null))
        }
        val list = c.vbox(8)
        fun add(key: String?, title: String) {
            val row = RadioRow(c, title, "") {
                if (dex.desktopComponent == key) return@RadioRow
                dex.desktopComponent = key
                AppLog.i("настройка: лаунчер на ГУ -> ${key ?: "Headswap"}")
                mark()
                if (BridgeService.alive) BridgeService.requestDesktopHome(c)
            }
            rows[key] = row
            list.addView(row.view, lp(MATCH, WRAP))
        }
        add(null, c.getString(R.string.bm_launcher_own))
        mark()
        box.addView(c.sectionTitle(c.getString(R.string.bm_launcher_title)))
        box.addView(list, lp(MATCH, WRAP))
        Thread({
            val found = DesktopPick.installed(c)
            Handler(Looper.getMainLooper()).post {
                options = found
                loaded = true
                for (e in found) add(e.key, e.label)
                mark()
            }
        }, "desktop-launchers").apply { isDaemon = true; start() }
    }

    private fun missingPhoneCardPermissions(): List<String> = PHONE_CARD_PERMISSIONS.filter {
        ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
    }

    private fun requestPhoneCardPermissions() {
        val ask = missingPhoneCardPermissions()
        if (ask.isEmpty()) {
            Toast.makeText(ctx, R.string.l_perm_granted, Toast.LENGTH_SHORT).show()
            return
        }
        host.requestPermissions(ask.toTypedArray(), REQ_PHONE_CARD)
    }

    private fun refreshPhoneCardPermissions() {
        val granted = missingPhoneCardPermissions().isEmpty()
        phoneCardNote?.text = ctx.getString(if (granted) R.string.l_perm_granted else R.string.l_perm_summary)
    }

    // --- язык и тема ---

    private fun buildAppearance() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.lang_title)))
        // HOG (08 R13, G7): русский скрыт из списка, кроме тех, у кого он выбран
        for ((tag, titleRes) in AppLocale.pickerEntries(LANGS, AppLocale.get(c))) {
            val row = RadioRow(c, c.getString(titleRes), "") { setLang(tag) }
            langRows[tag] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        refreshLang()

        body.addView(c.sectionTitle(c.getString(R.string.theme_title)))
        for ((mode, titleRes) in THEMES) {
            val row = RadioRow(c, c.getString(titleRes), "") { setTheme(mode) }
            themeRows[mode] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        refreshTheme()
    }

    private fun setLang(tag: String) {
        if (AppLocale.get(ctx) == tag) return
        AppLocale.set(ctx, tag)
        refreshLang()
        if (AppLocale.needsRecreate) host.recreate()      // на 33+ activity пересоздаёт система
    }

    private fun refreshLang() {
        val cur = AppLocale.get(ctx)
        for ((tag, row) in langRows) row.setSelected(cur == tag)
    }

    private fun setTheme(mode: String) {
        if (AppTheme.get(ctx) == mode) return
        AppTheme.set(ctx, mode)
        refreshTheme()
        host.recreate()      // тема и цвета читаются при создании activity
    }

    private fun refreshTheme() {
        val cur = AppTheme.get(ctx)
        for ((mode, row) in themeRows) row.setSelected(cur == mode)
    }

    // --- видео ---

    private fun buildVideo() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.set_mode)))
        if (BridgeMode.effective(aa.bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP) {
            // «Свой лаунчер»: телефон кодирует экран один раз и отдаёт ГУ готовый H.264 - выбирать нечего, это и есть проброс.
            // Настройку AA (aa.transcode) не трогаем: она снова работает при возврате в режим Android Auto.
            body.addView(Segmented(c, listOf(c.getString(R.string.set_direct_title)), 15f) {}.apply { setSelected(0) }.view, lp(MATCH, WRAP))
            body.addView(c.text(c.getString(R.string.set_direct_desktop_desc), 13f, 400, c.clr(R.color.on2)).apply { setLineSpacing(0f, 1.4f) },
                lp(MATCH, WRAP).margins(c, 8, 4, 8, 0))
        } else {
            val seg = Segmented(c, listOf(c.getString(R.string.set_transcode_title), c.getString(R.string.set_direct_title)), 15f) { setTranscode(it == 0) }
            transcodeSeg = seg
            body.addView(seg.view, lp(MATCH, WRAP))
            body.addView(modeDescription(), lp(MATCH, WRAP).margins(c, 8, 4, 8, 0))
        }

        body.addView(c.sectionTitle(c.getString(R.string.set_resolution)))
        customResNote = note("").apply { visibility = View.GONE }
        body.addView(resolutionField(), lp(MATCH, WRAP))
        note(c.getString(R.string.set_apply_next))

        body.addView(c.sectionTitle(c.getString(R.string.set_aa_density)))
        body.addView(densityCard(), lp(MATCH, WRAP))
        note(c.getString(R.string.set_aa_density_note))

        body.addView(c.sectionTitle(c.getString(R.string.set_fps)))
        val fps = FpsSetting.values().filter { it != FpsSetting.FPS60 }
        val fSeg = Segmented(c, fps.map { c.getString(it.titleRes) }, 15f) { setFps(fps[it]) }
        fpsSeg = fSeg
        body.addView(fSeg.view, lp(MATCH, WRAP))
        fpsNote = note("")
        note(c.getString(R.string.set_fps_note))

        setTranscode(aa.transcode, save = false)
        refreshFps()
    }

    private fun setTranscode(on: Boolean, save: Boolean = true) {
        if (save) aa.transcode = on
        transcodeSeg?.setSelected(if (on) 0 else 1)
        transcodeDesc?.visibility = if (on) View.VISIBLE else View.INVISIBLE
        directDesc?.visibility = if (on) View.INVISIBLE else View.VISIBLE
        refreshVideoMode()
        refreshFps()
    }

    /**
     * Описание режима под переключателем: суть серым, плюс цветом ok, минус цветом warn. Оба блока лежат друг на друге,
     * невидимый INVISIBLE: высота всегда по большему, ниже ничего не прыгает при переключении.
     */
    private fun modeDescription(): View {
        val c = ctx
        fun block(desc: Int, plus: Int, minus: Int) = c.vbox(4).apply {
            for ((res, color) in listOf(desc to R.color.on2, plus to R.color.ok, minus to R.color.warn)) {
                addView(c.text(c.getString(res), 13f, 400, c.clr(color)).apply { setLineSpacing(0f, 1.4f) }, lp(MATCH, WRAP))
            }
        }
        val t = block(R.string.set_transcode_desc, R.string.set_transcode_plus, R.string.set_transcode_minus)
        val d = block(R.string.set_direct_desc, R.string.set_direct_plus, R.string.set_direct_minus)
        transcodeDesc = t
        directDesc = d
        return FrameLayout(c).apply {
            addView(t, FrameLayout.LayoutParams(MATCH, WRAP))
            addView(d, FrameLayout.LayoutParams(MATCH, WRAP))
        }
    }

    private fun setVideoMode(m: VideoMode) {
        if (blocked(m)) return      // кроп: перекодирование или SPS-кроп (h529)
        aa.videoMode = m
        refreshVideoMode()
    }

    /** Режим недоступен без перекодирования: в passthrough он схлопнулся бы в 1280×720 (кроп с масштабом SPS-кропом не сделать). */
    private fun blocked(m: VideoMode): Boolean = m != VideoMode.R720 && m.effective(aa.transcode) == VideoMode.R720

    /** Строка списка, которой показывается режим: WIDE_836 отдельно не показывается, это WIDE_976 в passthrough. */
    private fun rowOf(m: VideoMode): VideoMode = if (m == VideoMode.WIDE_836) VideoMode.WIDE_976 else m

    /** Разрешение строки: в passthrough WIDE_976 показывает 1920×836; недоступная строка - своё, а не 1280×720. */
    private fun rowLabel(m: VideoMode): String = (if (blocked(m)) m else m.effective(aa.transcode)).outLabel

    private fun ratioOf(m: VideoMode): String = when (m) {
        VideoMode.R800 -> "5:3"
        VideoMode.R1024 -> "17:10"
        VideoMode.R720, VideoMode.R1080 -> "16:9"
        VideoMode.WIDE, VideoMode.WIDE_MID, VideoMode.WIDE_HD -> "8:3"
        VideoMode.WIDE_640 -> "3:1"
        VideoMode.WIDE_2_1 -> "2:1"
        VideoMode.WIDE_976, VideoMode.WIDE_836 -> ctx.getString(R.string.set_res_ratio_wide_976)
        VideoMode.PORTRAIT_960 -> "3:4"
        VideoMode.PORTRAIT_1152 -> "5:6"
        VideoMode.ID6, VideoMode.ID6_HD -> "1.86:1"      // HOG CarLink: окно CarLife на VW ID.6
    }

    /**
     * Машины из «Мой автомобиль» с этим режимом: «Honda CR-V…, Vezel… · Volkswagen Bora…, Golf…» (бренд - первое слово названия).
     * Режим по умолчанию (1280×720) стоит у всех машин без особого экрана, их не перечисляем. null = машин нет.
     */
    private fun carsFor(m: VideoMode): String? {
        if (m == VideoMode.DEFAULT) return null
        val names = CarPreset.values().filter { it.settings.videoMode == m }.map { shortCarName(ctx.getString(it.titleRes)) }
        if (names.isEmpty()) return null
        return names.distinct().joinToString(", ")
    }

    /** Марка и модель без годов, поколений, рестайлов и двигателя: «Honda CR-V, 6 поколение, дорестайл» -> «Honda CR-V». */
    private fun shortCarName(title: String): String =
        title.substringBefore(',').substringBefore('(')
            .split(' ').filter { it.isNotEmpty() && !CAR_NAME_NOISE.matches(it) }
            .joinToString(" ")
            .replaceFirst("Volkswagen ", "VW ")

    /** Подпись режима: машины, для которых он задан, иначе короткое описание. */
    private fun subOf(m: VideoMode): String = carsFor(m) ?: ctx.getString(m.subRes)

    /** Поле «Разрешение видео»: текущее разрешение, пропорция, машины; по нажатию - выпадающий список под полем. */
    private fun resolutionField(): View {
        val c = ctx
        val value = c.text("", 20f, 600)
        val ratio = c.text("", 12f, 600, c.clr(R.color.on2)).apply {
            background = c.shape(0, 8, c.clr(R.color.line), 1)
            pad(c, 6, 2, 6, 2)
        }
        val sub = c.text("", 14f, 400, c.clr(R.color.on2)).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val chevron = c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2))
        resValue = value
        resRatio = ratio
        resSub = sub
        resChevron = chevron
        val field = c.hbox(12).apply {
            minimumHeight = c.dp(76)
            pad(c, 16, 12, 14, 12)
            isClickable = true
            isFocusable = true
            contentDescription = c.getString(R.string.set_res_pick)
            addView(c.vbox(4).apply {
                addView(c.hbox(8).apply {
                    addView(value)
                    addView(ratio)
                }, lp(WRAP, WRAP))
                addView(sub, lp(MATCH, WRAP))
            }, lp(0, WRAP, 1f))
            addView(chevron)
            setOnClickListener { showResPopup() }
        }
        resField = field
        setResFieldOpen(false)
        return field
    }

    /** Открытый список: рамка pri и шеврон вверх. */
    private fun setResFieldOpen(open: Boolean) {
        val c = ctx
        resField?.background = c.rippleBg(c.shape(c.clr(R.color.surf), 20, if (open) c.clr(R.color.pri) else 0, 1.5f), 20)
        resChevron?.rotation = c.chevronRotation(open)
    }

    /** Выпадающий список разрешений под полем, шириной поля; не влезает по высоте - прокрутка. */
    private fun showResPopup() {
        val anchor = resField ?: return
        if (resPopup != null) return
        val c = ctx
        val selected = rowOf(aa.videoMode.effective(aa.transcode))
        val list = c.vbox().apply { pad(c, 0, 4, 0, 8) }
        for ((titleRes, modes) in listOf(
            R.string.set_res_group_standard to RES_STANDARD, R.string.set_res_group_wide to RES_WIDE, R.string.set_res_group_portrait to RES_PORTRAIT,
        )) {
            list.addView(c.text(c.getString(titleRes).uppercase(), 12f, 600, c.clr(R.color.acc)).apply {
                letterSpacing = 0.06f
                pad(c, 16, 12, 16, 6)
            }, lp(MATCH, WRAP))
            for (m in modes) list.addView(resRow(m, m == selected), lp(MATCH, WRAP).margins(c, 6, 0, 6, 0))
        }
        val content = c.vbox().apply {
            background = c.shape(c.clr(R.color.surf2), 16)
            clipToOutline = true
            addView(ScrollView(c).apply { addView(list) }, lp(MATCH, 0, 1f))
        }
        // высота: весь список или место под полем (не меньше 280 dp: тогда PopupWindow сам прокрутит экран к полю)
        content.measure(View.MeasureSpec.makeMeasureSpec(anchor.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val frame = Rect()
        anchor.getWindowVisibleDisplayFrame(frame)
        val gap = c.dp(6)
        val below = frame.bottom - (loc[1] + anchor.height) - gap - c.dp(8)
        val height = minOf(content.measuredHeight, maxOf(below, c.dp(280)))
        val pw = PopupWindow(content, anchor.width, height, true).apply {
            setBackgroundDrawable(c.shape(c.clr(R.color.surf2), 16))
            elevation = c.dp(8).toFloat()
            isOutsideTouchable = true
            setOnDismissListener {
                resPopup = null
                setResFieldOpen(false)
            }
        }
        resPopup = pw
        setResFieldOpen(true)
        pw.showAsDropDown(anchor, 0, gap)
    }

    /** Строка списка: разрешение и пропорция слева, машины или описание справа; недоступная в режиме - затемнена и не нажимается. */
    private fun resRow(m: VideoMode, selected: Boolean): View {
        val c = ctx
        val blocked = blocked(m)
        val fg = c.clr(if (selected) R.color.onpric else R.color.on)
        val fg2 = c.clr(if (selected) R.color.onpric else R.color.on2)
        return c.hbox(12).apply {
            minimumHeight = c.dp(56)
            pad(c, 10, 8, 10, 8)
            background = c.rippleBg(if (selected) c.shape(c.clr(R.color.pric), 12) else null, 12)
            alpha = if (blocked) 0.45f else 1f
            isClickable = true
            // силуэт экрана в пропорции режима, под ним пропорция цифрой
            val label = rowLabel(m)
            val (w, h) = label.split('×').map { it.trim().toIntOrNull() ?: 1 }.let { it[0] to it.getOrElse(1) { 1 } }
            addView(c.vbox(3).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(View(c).apply { background = c.shape(0, 3, fg2, 1.5f) },
                    LinearLayout.LayoutParams(c.dp(36), c.dp(36f * h / w)))
                addView(c.text(ratioOf(m), 10f, 400, fg2).apply { gravity = Gravity.CENTER_HORIZONTAL }, lp(MATCH, WRAP))
            }, LinearLayout.LayoutParams(c.dp(40), WRAP).apply { gravity = Gravity.CENTER_VERTICAL })
            addView(c.vbox(2).apply {
                addView(c.text(label, 16f, 600, fg))
                addView(c.text(if (blocked) c.getString(R.string.set_needs_transcode) else subOf(m), 13f, 400, fg2).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }, lp(0, WRAP, 1f))
            if (selected) addView(c.icon(R.drawable.ic_check, 20, fg))
            setOnClickListener {
                if (blocked) return@setOnClickListener
                resPopup?.dismiss()
                setVideoMode(m)
            }
        }
    }

    /** Поле показывает режим, который реально применится (без перекодирования недоступный - 1280×720, в prefs выбор остаётся). */
    private fun refreshVideoMode() {
        val shown = aa.videoMode.effective(aa.transcode)
        val row = rowOf(shown)
        // своё разрешение из раздела для разработчиков перекрывает выбор (без перекодирования оно само уходит в R720)
        val custom = aa.videoGeometry.effective(aa.transcode) as? CustomVideoMode
        customResNote?.apply {
            visibility = if (custom != null) View.VISIBLE else View.GONE
            if (custom != null) text = ctx.getString(R.string.set_custom_res_active, custom.outLabel, ctx.getString(R.string.dev_title))
        }
        resValue?.text = shown.outLabel
        resRatio?.text = ratioOf(row)
        resSub?.text = subOf(row)
        resField?.alpha = if (custom != null) 0.6f else 1f
        refreshDensity()      // «авто» зависит от режима
    }

    /** «Авто  −  значение  +»: 11 вариантов (авто и 100..280 через 20) не влезают в Segmented, поэтому степпер. */
    private fun densityCard(): View {
        val c = ctx
        fun stepButton(label: String, desc: String, up: Boolean) = c.text(label, 24f, 500, c.clr(R.color.acc)).apply {
            gravity = Gravity.CENTER
            contentDescription = desc
            background = c.rippleBg(c.shape(c.clr(R.color.pric), 24), 24)
            isClickable = true
            setOnClickListener { setDensity(AaDensity.step(aa.aaDensity, autoDensity(), up)) }
        }
        val minus = stepButton("−", c.getString(R.string.set_aa_density_smaller), false)
        val plus = stepButton("+", c.getString(R.string.set_aa_density_larger), true)
        val value = c.text("", 17f, 600).apply { gravity = Gravity.CENTER }
        val sub = c.text("", 13f, 400, c.clr(R.color.on2)).apply { gravity = Gravity.CENTER }
        val auto = c.text(c.getString(R.string.set_aa_density_reset), 15f, 600).apply {
            gravity = Gravity.CENTER
            pad(c, 14, 0, 14, 0)
            isClickable = true
            setOnClickListener { setDensity(AaDensity.AUTO) }
        }
        densityMinus = minus
        densityPlus = plus
        densityValue = value
        densitySub = sub
        densityAuto = auto
        val row = c.hbox(10).apply {
            background = c.shape(c.clr(R.color.surf), 20)
            pad(c, 12, 10, 12, 10)
            addView(auto, c.lpDp(WRAP, 48))
            // «− значение +» - числовая ось, физически слева направо и в RTL
            addView(c.hbox(10).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                addView(minus, c.lpDp(c.dp(48), 48))
                addView(c.vbox(2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(value, lp(MATCH, WRAP))
                    addView(sub, lp(MATCH, WRAP))
                }, lp(0, WRAP, 1f))
                addView(plus, c.lpDp(c.dp(48), 48))
            }, lp(0, WRAP, 1f))
        }
        refreshDensity()
        return row
    }

    /** density режима, который реально применится (с учётом passthrough). */
    private fun autoDensity(): Int = aa.videoGeometry.effective(aa.transcode).density

    private fun setDensity(v: Int) {
        aa.aaDensity = v
        refreshDensity()
    }

    private fun refreshDensity() {
        val value = densityValue ?: return
        val c = ctx
        val cur = aa.aaDensity
        val auto = autoDensity()
        val isAuto = cur == AaDensity.AUTO
        value.text = if (isAuto) c.getString(R.string.set_aa_density_auto, auto) else c.getString(R.string.set_aa_density_manual, cur)
        densitySub?.text = if (isAuto) c.getString(R.string.set_aa_density_auto_sub) else c.getString(R.string.set_aa_density_manual_sub, auto)
        for ((b, up) in listOf(densityMinus to false, densityPlus to true)) {
            val can = AaDensity.step(cur, auto, up) != cur
            b?.isEnabled = can
            b?.alpha = if (can) 1f else 0.35f
        }
        densityAuto?.apply {
            background = c.rippleBg(if (isAuto) c.shape(c.clr(R.color.pric), 22) else c.shape(0, 22, c.clr(R.color.line), 1.5f), 22)
            setTextColor(c.clr(if (isAuto) R.color.onpric else R.color.on))
            text = if (isAuto) "✓ ${c.getString(R.string.set_aa_density_reset)}" else c.getString(R.string.set_aa_density_reset)
        }
    }

    private fun setFps(f: FpsSetting) {
        aa.fpsSetting = f
        refreshFps()
    }

    /** В прямом пробросе частоту задаёт AA: переключатель затемнён и не нажимается, выбор в prefs остаётся. */
    private fun refreshFps() {
        val direct = !aa.transcode
        fpsSeg?.setSelected(FpsSetting.values().filter { it != FpsSetting.FPS60 }.indexOf(aa.fpsSetting).coerceAtLeast(0))
        fpsSeg?.setEnabled(!direct)
        fpsNote?.text = ctx.getString(if (direct) R.string.set_fps_direct else aa.fpsSetting.subRes)
    }

    // --- звук и микрофон ---

    private fun buildSound() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.set_sound)))
        usbAudioRow = ToggleRow(c, c.getString(R.string.set_usb_audio_title), c.getString(R.string.set_usb_audio_sub), aa.usbAudio) {
            aa.usbAudio = it
            refreshEqEntry()
            refreshUsbAudio()
        }
        body.addView(usbAudioRow!!.view)
        refreshUsbAudio()
        body.addView(eqEntry(), lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))
        // HOG CarLink: голосовые сообщения WhatsApp и прочие системные звуки - в машину (выкл. по умолчанию)
        body.addView(ToggleRow(c, c.getString(R.string.set_system_audio_title), c.getString(R.string.set_system_audio_sub), aa.systemToCar) {
            aa.systemToCar = it
        }.view, lp(MATCH, WRAP).margins(c, 0, 6, 0, 0))

        // HOG: частота дискретизации - техническая настройка для слабых ГУ: свёрнута под «خيارات صوت متقدمة» (ревью п.61)
        val tech = c.vbox(0).apply { visibility = View.GONE }
        body.addView(collapsibleHeader(c, tech, c.getString(R.string.set_sound_advanced)) {}, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
        body.addView(tech, lp(MATCH, WRAP))
        tech.addView(c.sectionTitle(c.getString(R.string.set_music_rate)))
        for (r in MusicRate.values()) {
            val row = RadioRow(c, c.getString(r.titleRes), "") { setMusicRate(r) }
            rateRows[r] = row
            tech.addView(row.view, lp(MATCH, WRAP))
        }
        tech.addView(c.text(c.getString(R.string.set_music_rate_note), 13f, 400, c.clr(R.color.on2)), lp(MATCH, WRAP).margins(c, 4, 4, 4, 0))
        refreshMusicRate()

        body.addView(c.sectionTitle(c.getString(R.string.set_mic)))
        for ((m, titleRes, subRes) in MICS) {
            val row = RadioRow(c, c.getString(titleRes), c.getString(subRes)) { setMic(m) }
            micRows[m] = row
            body.addView(row.view, lp(MATCH, WRAP))
        }
        micNote = note("", R.color.warn)
        refreshMic()

        callsRow = ToggleRow(c, c.getString(R.string.set_calls_title), c.getString(R.string.set_calls_sub), aa.callsToHu) { onCallsToggle(it) }
        body.addView(callsRow!!.view, lp(MATCH, WRAP).margins(c, 0, 12, 0, 0))
    }

    private var usbAudioRow: ToggleRow? = null

    /**
     * ADR 0025: один переключатель на оба режима. На рабочем столе захват звука даёт только активация с ним включённым -
     * если активировали при выключенном (или в бете 7, где звук был только по Bluetooth), подсказываем повторить.
     */
    private fun refreshUsbAudio() {
        val row = usbAudioRow ?: return
        val desktop = BridgeMode.effective(aa.bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP
        row.setChecked(aa.usbAudio)
        val reactivate = desktop && aa.usbAudio && DelegatedDesktopAccess.isReady(ctx) && !DesktopAudioAccess.hasPermission(ctx)
        row.subView?.text = ctx.getString(if (reactivate) R.string.set_usb_audio_desktop else R.string.set_usb_audio_sub)
    }

    /** Включение просит READ_PHONE_STATE (API 31+); результат - в onPermissionResult. */
    private fun onCallsToggle(on: Boolean) {
        aa.callsToHu = on
        if (!on || callsPermissionGranted()) return
        callsAwaitingPermission = true
        host.requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), REQ_PHONE_STATE)
    }

    private fun callsPermissionGranted() =
        Build.VERSION.SDK_INT < CallStateSource.PERMISSION_SDK ||
            ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    /** Отказ в «Телефон»: флажок возвращаем в выкл. */
    private fun onCallsPermissionResult() {
        if (!callsAwaitingPermission) return
        callsAwaitingPermission = false
        if (callsPermissionGranted()) return
        AppLog.i("звонки: READ_PHONE_STATE отказано, флажок «Сообщать ГУ о звонках» выключен")
        aa.callsToHu = false
        callsRow?.setChecked(false)
    }

    /** Строка «Эквалайзер · пресет ›» под «Звук по USB»: открывает экран EQ; без звука по USB затемнена. */
    private fun eqEntry(): View {
        val c = ctx
        val sub = c.text("", 14f, 400, c.clr(R.color.on2))
        eqEntrySub = sub
        return c.hbox(12).apply {
            minimumHeight = c.dp(72)
            pad(c, 16, 12, 12, 12)
            background = c.rippleBg(c.shape(c.clr(R.color.surf), 20), 20)
            isClickable = true
            setOnClickListener { host.showSettingsSection(SettingsSection.EQ) }
            addView(c.vbox(2).apply {
                addView(c.text(c.getString(R.string.eq_title), 17f, 500))
                addView(sub)
            }, lp(0, WRAP, 1f))
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
            eqEntryRow = this
        }.also { refreshEqEntry() }
    }

    private fun refreshEqEntry() {
        val sub = eqEntrySub ?: return
        val usb = aa.usbAudio
        sub.text = if (usb) ctx.eqPresetName(aa.eqPreset) else ctx.getString(R.string.eq_sum_usb_only)
        eqEntryRow?.alpha = if (usb) 1f else 0.45f
    }

    private fun setMusicRate(r: MusicRate) {
        aa.musicRate = r
        refreshMusicRate()
    }

    private fun refreshMusicRate() {
        for ((r, row) in rateRows) row.setSelected(aa.musicRate == r)
    }

    private fun setMic(m: MicMode) {
        aa.micMode = m
        if (m != MicMode.CAR && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        }
        refreshMic()
    }

    private fun refreshMic() {
        val note = micNote ?: return
        for ((m, row) in micRows) row.setSelected(aa.micMode == m)
        val missing = ctx.micMissing(aa)
        note.text = if (missing) ctx.getString(R.string.mic_no_permission) else ""
        note.visibility = if (missing) View.VISIBLE else View.GONE
    }

    // --- эквалайзер ---

    private fun buildEq() {
        val c = ctx
        eqUsbNote = note(c.getString(R.string.eq_usb_only), R.color.warn)
        body.addView(c.sectionTitle(c.getString(R.string.eq_presets)))
        // каждая кнопка отдельная пилюля, по две в ряд
        val grid = c.vbox(8)
        for (row in EQ_PRESETS.chunked(2)) {
            val line = c.hbox(8)
            for ((p, titleRes) in row) {
                val b = c.text(c.getString(titleRes), 15f, 600).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    pad(c, 8, 0, 8, 0)
                    isClickable = true
                    setOnClickListener { pickEqPreset(p) }
                }
                eqPresetBtns.add(b to p)
                line.addView(b, lp(0, c.dp(48), 1f))
            }
            grid.addView(line, lp(MATCH, WRAP))
        }
        body.addView(grid, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.eq_bands)))
        val bands = c.card().apply { pad(c, 0, 6, 0, 6) }
        for ((i, f) in EQ_FREQS.withIndex()) {
            val (row, bar, value) = eqSliderRow(freqLabel(f), EQ_BAND_MIN, EQ_BAND_MAX) { setEqBand(i, it) }
            eqBars.add(bar)
            eqValues.add(value)
            bands.addView(row)
        }
        body.addView(bands, lp(MATCH, WRAP))

        body.addView(c.sectionTitle(c.getString(R.string.eq_preamp)))
        val pre = c.card().apply { pad(c, 0, 6, 0, 6) }
        val (preRow, preBar, preValue) = eqSliderRow("", EQ_PREAMP_MIN, EQ_PREAMP_MAX) { setEqPreamp(it) }
        eqPreBar = preBar
        eqPreValue = preValue
        pre.addView(preRow)
        body.addView(pre, lp(MATCH, WRAP))

        body.addView(c.tonalButton(c.getString(R.string.eq_reset)).apply { setOnClickListener { pickEqPreset(EqPreset.FLAT) } },
            c.lpDp(MATCH, 52).margins(c, 0, 12, 0, 0))
        note(c.getString(R.string.eq_note))
        refreshEq()
    }

    /** Строка «подпись | слайдер | значение в дБ»; onChange только от пальца. */
    private fun eqSliderRow(label: String, min: Int, max: Int, onChange: (Int) -> Unit): Triple<View, SeekBar, TextView> {
        val c = ctx
        val value = c.text("", 14f, 500, c.clr(R.color.on2)).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val bar = SeekBar(c).apply {
            this.max = max - min
            progressTintList = ColorStateList.valueOf(c.clr(R.color.acc))
            thumbTintList = ColorStateList.valueOf(c.clr(R.color.acc))
            progressBackgroundTintList = ColorStateList.valueOf(c.clr(R.color.line))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress + min)
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}

                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        val row = c.hbox(4).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR      // частоты и ползунок физически слева направо
            pad(c, 16, 0, 16, 0)
            if (label.isNotEmpty()) addView(c.text(label, 14f, 500).apply { maxLines = 1 }, c.lpDp(c.dp(64), 48))
            addView(bar, c.lpDp(0, 48, 1f))
            addView(value, c.lpDp(c.dp(64), 48))
        }
        return Triple(row, bar, value)
    }

    private fun freqLabel(f: Int): String {
        if (f < 1000) return ctx.getString(R.string.eq_hz, f.toString())
        val loc = Locale.Builder().setLocale(ctx.resources.configuration.locales[0]).setUnicodeLocaleKeyword("nu", "latn").build()
        val nf = NumberFormat.getInstance(loc).apply { maximumFractionDigits = 1 }
        return ctx.getString(R.string.eq_khz, nf.format(f / 1000.0))
    }

    /** Знак и число в изоляции LTR (U+2066..U+2069): в RTL строке знак не уезжает на другую сторону числа. */
    private fun dbLabel(v: Int): String =
        ctx.getString(R.string.eq_db, "\u2066" + (if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0") + "\u2069")

    /** Любое движение слайдера = «Свой»; его значения запоминаются отдельно. */
    private fun applyCustomEq(s: EqSettings) {
        aa.eq = s
        aa.eqCustom = s
        aa.eqPreset = EqPreset.CUSTOM
        refreshEq()
    }

    private fun setEqBand(i: Int, v: Int) {
        val cur = aa.eq
        applyCustomEq(cur.copy(bands = cur.bands.toMutableList().also { it[i] = v }))
    }

    private fun setEqPreamp(v: Int) = applyCustomEq(aa.eq.copy(preamp = v))

    private fun pickEqPreset(p: EqPreset) {
        aa.eq = p.settings ?: aa.eqCustom
        aa.eqPreset = p
        refreshEq()
    }

    private fun refreshEq() {
        val usbNote = eqUsbNote ?: return
        val s = aa.eq
        for ((i, bar) in eqBars.withIndex()) {
            val v = s.bands[i]
            if (bar.progress != v - EQ_BAND_MIN) bar.progress = v - EQ_BAND_MIN
            eqValues[i].text = dbLabel(v)
        }
        eqPreBar?.let { if (it.progress != s.preamp - EQ_PREAMP_MIN) it.progress = s.preamp - EQ_PREAMP_MIN }
        eqPreValue?.text = dbLabel(s.preamp)
        val preset = aa.eqPreset
        val c = ctx
        for ((b, p) in eqPresetBtns) {
            val on = p == preset
            b.background = c.rippleBg(if (on) c.shape(c.clr(R.color.pric), 24) else c.shape(0, 24, c.clr(R.color.line), 1.5f), 24)
            b.setTextColor(c.clr(if (on) R.color.onpric else R.color.on))
            val title = c.eqPresetName(p)
            b.text = if (on) "✓ $title" else title
        }
        usbNote.visibility = if (aa.usbAudio) View.GONE else View.VISIBLE
    }

    // --- головное устройство ---

    private fun buildHeadunit() {
        val c = ctx
        body.addView(c.sectionTitle(c.getString(R.string.set_cert)))
        body.addView(certCard())
        body.addView(c.sectionTitle(c.getString(R.string.set_car_make)))
        val value = c.text("", 13f, 400, c.clr(R.color.on2))
        makeValue = value
        val row = c.hbox(14).apply {
            pad(c, 16, 0, 16, 0)
            background = c.rippleBg(null, 0)
            isClickable = true
            setOnClickListener { pickCarMake() }
            addView(c.icon(R.drawable.ic_car, 22, c.clr(R.color.on2)))
            addView(c.text(c.getString(R.string.set_car_make), 16f, 500), lp(0, WRAP, 1f))
            addView(value)
            addView(c.icon(R.drawable.ic_chevron, 20, c.clr(R.color.on2)))
            // 08 R4(ج): 56 dp - минимум, при крупном шрифте строка растёт
            minimumHeight = c.dp(56)
            layoutParams = lp(MATCH, WRAP)
        }
        body.addView(c.card().apply { addView(row) }, lp(MATCH, WRAP))
        note(c.getString(R.string.set_car_make_note))
        refreshCarMake()
    }

    private fun pickCarMake() {
        val makes = listOf<String?>(null) + CAR_MAKES
        val labels = makes.map { it ?: ctx.getString(R.string.set_car_make_default) }.toTypedArray()
        AlertDialog.Builder(ctx, R.style.Theme_Headswap_Dialog)
            .setTitle(R.string.set_car_make)
            .setSingleChoiceItems(labels, makes.indexOf(aa.carMake)) { d, i ->
                aa.carMake = makes[i]
                refreshCarMake()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshCarMake() {
        makeValue?.text = aa.carMake ?: ctx.getString(R.string.set_car_make_default_short)
    }

    private fun certCard(): View {
        val c = ctx
        val card = c.vbox(8).apply {
            background = c.shape(c.clr(R.color.surf), 20)
            pad(c, 12, 12, 12, 12)
        }
        val sets = listOf("jvc", "hur")
        val seg = Segmented(c, sets.map { it.uppercase() }, 16f) {
            aa.certSet = sets[it]
            certSeg?.setSelected(it)
        }
        certSeg = seg
        seg.setSelected(sets.indexOf(aa.certSet))
        card.addView(seg.view, lp(MATCH, WRAP))
        card.addView(c.text(c.getString(R.string.set_cert_hint), 14f, 400, c.clr(R.color.on2)).apply { pad(c, 6, 0, 6, 0) })
        return card
    }

    // --- приложения для магнитолы ---

    private fun buildApps() {
        val c = ctx
        body.addView(
            c.hbox(12).apply {
                background = c.shape(c.clr(R.color.warnc), 16)
                pad(c, 14, 12, 14, 12)
                addView(c.icon(R.drawable.ic_alert, 22, c.clr(R.color.warn)))
                addView(c.text(c.getString(R.string.apps_warn_banner), 14f, 500).apply { lineHeightSp(20) }, lp(0, WRAP, 1f))
            },
            lp(MATCH, WRAP).margins(c, 0, 8, 0, 0),
        )

        appsHost = c.vbox(6).also { body.addView(it, lp(MATCH, WRAP)) }

        body.addView(c.sectionTitle(c.getString(R.string.apps_hint_title)))
        note(c.getString(R.string.apps_hint_text))
        refreshApps()
    }

    private fun appButton(label: String, onClick: () -> Unit): TextView {
        val c = ctx
        return c.text(label, 15f, 600, c.clr(R.color.acc)).apply {
            gravity = Gravity.CENTER
            pad(c, 14, 0, 14, 0)
            background = c.rippleBg(null, 20)
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    /** Найденное на телефоне: иконка и имя самого приложения, описание из каталога (если есть), подпись про «Неизвестные источники». */
    private fun installedAppRow(pkg: String, label: CharSequence, icon: Drawable?, catalog: HuApp?): View {
        val c = ctx
        val canOpen = HuApps.launchIntent(c, pkg) != null
        return c.hbox(12).apply {
            pad(c, 16, 12, 12, 12)
            icon?.let { addView(ImageView(c).apply { setImageDrawable(it) }, c.lpDp(c.dp(24), 24)) }
            addView(c.vbox(4).apply {
                addView(c.text(label, 17f, 500))
                catalog?.let { addView(c.text(c.getString(it.descRes), 14f, 400, c.clr(R.color.on2))) }
                if (catalog?.passenger == true) addView(c.text(c.getString(R.string.apps_passenger_parked), 13f, 500, c.clr(R.color.warn)))
                if (catalog != null && HuApps.status(c, catalog).unsupported) {
                    addView(c.text(c.getString(R.string.apps_unsupported), 13f, 400, c.clr(R.color.warn)))
                }
            }, lp(0, WRAP, 1f))
            val carApp = com.yegorkapomidorka.headswap.apps.CarApp.forPkg(pkg)
            if (carApp != null && carAppBusy(carApp)) {
                addView(c.text(carAppProgress(carApp), 14f, 500, c.clr(R.color.on2)))
            } else {
                if (carApp != null && carAppUpdate(carApp) != null) {
                    addView(appButton(c.getString(R.string.capp_update)) { startCarApp(carApp) }, c.lpDp(WRAP, 48))
                }
                if (canOpen) addView(appButton(c.getString(R.string.apps_open)) { HuApps.open(c, pkg) }, c.lpDp(WRAP, 48))
            }
        }
    }

    // --- HOG CarLink: установка AABrowser / Fermata из официального релиза с проверкой подписи (apps/CarAppInstaller) ---

    private var lastCarAppsKey = ""

    /** Снимок состояния установок: экран перерисовывается в tick, только когда он меняется. */
    private fun carAppsKey(): String = com.yegorkapomidorka.headswap.apps.CarApp.values().joinToString("|") { a ->
        val st = com.yegorkapomidorka.headswap.apps.CarAppInstaller.status(a)
        "${st.step}:${st.progress}:${st.error}:${st.latest?.version}:${HuApps.isInstalled(ctx, a.pkg)}"
    }

    private fun carAppBusy(a: com.yegorkapomidorka.headswap.apps.CarApp) =
        com.yegorkapomidorka.headswap.apps.CarAppInstaller.status(a).step != com.yegorkapomidorka.headswap.apps.CarAppInstaller.Step.IDLE

    private fun carAppProgress(a: com.yegorkapomidorka.headswap.apps.CarApp): String {
        val st = com.yegorkapomidorka.headswap.apps.CarAppInstaller.status(a)
        return when (st.step) {
            com.yegorkapomidorka.headswap.apps.CarAppInstaller.Step.CHECKING -> ctx.getString(R.string.capp_checking)
            com.yegorkapomidorka.headswap.apps.CarAppInstaller.Step.DOWNLOADING -> ctx.getString(R.string.capp_downloading, st.progress)
            else -> ctx.getString(R.string.capp_installing)
        }
    }

    /** Версия новее установленной или null. */
    private fun carAppUpdate(a: com.yegorkapomidorka.headswap.apps.CarApp): String? {
        val latest = com.yegorkapomidorka.headswap.apps.CarAppInstaller.status(a).latest?.version
        val installed = com.yegorkapomidorka.headswap.apps.CarAppInstaller.installedVersion(ctx, a)
        return latest?.takeIf { com.yegorkapomidorka.headswap.apps.CarAppsLogic.hasUpdate(installed, it) }
    }

    private fun startCarApp(a: com.yegorkapomidorka.headswap.apps.CarApp) {
        if (!com.yegorkapomidorka.headswap.apps.CarAppInstaller.ensureCanInstall(ctx)) return      // вернётся из настроек и нажмёт ещё раз
        com.yegorkapomidorka.headswap.apps.CarAppInstaller.install(ctx, a)
        refreshApps()
    }

    /** Запись каталога, которой на телефоне нет: описание, требование, «Скачать». */
    private fun recommendedAppRow(app: HuApp): View {
        val c = ctx
        val unsupported = HuApps.status(c, app).unsupported
        return c.vbox(6).apply {
            pad(c, 16, 12, 12, 8)
            addView(c.text(app.name, 17f, 500))
            addView(c.text(c.getString(app.descRes), 14f, 400, c.clr(R.color.on2)))
            if (app.passenger) addView(c.text(c.getString(R.string.apps_passenger_parked), 13f, 500, c.clr(R.color.warn)))
            app.reqRes?.let { addView(c.text(c.getString(it), 13f, 400, c.clr(R.color.on2))) }
            val carApp = com.yegorkapomidorka.headswap.apps.CarApp.forPkg(app.pkg)
            if (unsupported) {
                addView(c.text(c.getString(R.string.apps_unsupported), 13f, 400, c.clr(R.color.warn)))
            } else if (carApp != null) {
                // HOG CarLink: ставим сами из официального релиза, с проверкой подписи автора
                val st = com.yegorkapomidorka.headswap.apps.CarAppInstaller.status(carApp)
                addView(c.text(c.getString(R.string.capp_verified), 13f, 400, c.clr(R.color.on2)).apply { lineHeightSp(18) })
                if (st.error != null && !carAppBusy(carApp)) addView(c.text(c.getString(R.string.capp_failed), 13f, 500, c.clr(R.color.warn)))
                if (carAppBusy(carApp)) {
                    addView(c.text(carAppProgress(carApp), 14f, 500, c.clr(R.color.on2)))
                } else {
                    val size = st.latest?.asset?.size?.let { com.yegorkapomidorka.headswap.apps.CarAppsLogic.sizeMb(it) }.orEmpty()
                    val label = c.getString(R.string.capp_install) + if (size.isEmpty()) "" else " · $size"
                    addView(c.hbox(4).apply {
                        gravity = Gravity.END or Gravity.CENTER_VERTICAL
                        addView(appButton(label) { startCarApp(carApp) }, c.lpDp(WRAP, 48))
                    }, lp(MATCH, WRAP))
                }
            } else {
                addView(c.hbox(4).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    addView(appButton(c.getString(R.string.apps_download)) { HuApps.download(c, app) }, c.lpDp(WRAP, 48))
                }, lp(MATCH, WRAP))
            }
        }
    }

    /** Поиск по PackageManager: зовётся при каждом возврате на экран (после браузера и установщика). */
    private fun refreshApps() {
        val host = appsHost ?: return
        val c = ctx
        val pm = c.packageManager
        val sel = HuApps.detect(c)
        lastCarAppsKey = carAppsKey()
        host.removeAllViews()

        host.addView(c.sectionTitle(c.getString(R.string.apps_installed_title)))
        val rows = sel.installed.mapNotNull { pkg ->
            try {
                val info = pm.getApplicationInfo(pkg, 0)
                Triple(pkg, info.loadLabel(pm), info)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }.sortedBy { it.second.toString().lowercase() }
        if (rows.isEmpty()) {
            host.addView(c.text(c.getString(R.string.apps_installed_empty), 14f, 400, c.clr(R.color.on2)).apply { lineHeightSp(20) })
        } else {
            // одна подпись на всю секцию: в списке только приложения не из Play
            host.addView(c.text(c.getString(R.string.apps_installed_note), 13f, 400, c.clr(R.color.on2)).apply { lineHeightSp(18) },
                lp(MATCH, WRAP).apply { bottomMargin = c.dp(8) })
            val card = c.card()
            for ((i, r) in rows.withIndex()) {
                if (i > 0) card.addView(c.divider())
                val icon = try { r.third.loadIcon(pm) } catch (_: Exception) { null }
                card.addView(installedAppRow(r.first, r.second, icon, HuApps.CATALOG.firstOrNull { it.pkg == r.first }), lp(MATCH, WRAP))
            }
            host.addView(card, lp(MATCH, WRAP))
        }

        if (sel.recommended.isNotEmpty()) {
            host.addView(c.sectionTitle(c.getString(R.string.apps_recommended_title)))
            val card = c.card()
            for ((i, app) in sel.recommended.withIndex()) {
                if (i > 0) card.addView(c.divider())
                card.addView(recommendedAppRow(app), lp(MATCH, WRAP))
            }
            host.addView(card, lp(MATCH, WRAP))
        }
    }

    /** Один раз за установку: видео на ходу не блокируем, ответственность на водителе. */
    private fun maybeShowAppsWarning() {
        if (aa.appsWarningShown) return
        aa.appsWarningShown = true
        AlertDialog.Builder(ctx, R.style.Theme_Headswap_Dialog)
            .setTitle(R.string.apps_warn_title)
            .setMessage(R.string.apps_warn_text)
            .setPositiveButton(R.string.apps_warn_ok, null)
            .show()
    }

    // --- обновления ---

    /** Переключатель проверки + строка состояния с кнопкой «Проверить и обновить» / «Обновить сейчас» (как карточка автозапуска). */
    private fun updateCard(): View {
        val c = ctx
        val prefs = UpdatePrefs(c)
        val card = c.vbox().apply { background = c.shape(c.clr(R.color.surf), 20) }
        card.addView(
            ToggleRow(c, c.getString(R.string.upd_check_title), c.getString(R.string.upd_check_sub), prefs.enabled, 72, false, 17f, 14f) {
                prefs.enabled = it
                if (it) Updater.maybeCheck(c)
            }.view,
            lp(MATCH, WRAP),
        )
        card.addView(c.divider())
        val row = c.hbox(12).apply { pad(c, 16, 10, 12, 10); minimumHeight = c.dp(64) }
        val status = c.text("", 14f, 400, c.clr(R.color.on2))
        val button = c.text("", 15f, 600, c.clr(R.color.acc)).apply {
            gravity = Gravity.CENTER
            pad(c, 14, 0, 14, 0)
            background = c.rippleBg(null, 20)
            isClickable = true
            setOnClickListener { Updater.checkAndUpdate(host) }
        }
        updStatus = status
        updButton = button
        row.addView(status, lp(0, WRAP, 1f))
        row.addView(button, c.lpDp(WRAP, 48))
        card.addView(row, lp(MATCH, WRAP))
        refreshUpdate()
        return card
    }

    private fun refreshUpdate() {
        val status = updStatus ?: return
        val button = updButton ?: return
        val c = ctx
        val (text, color) = c.updateStatus()
        if (status.text.toString() != text) status.text = text
        status.setTextColor(c.clr(color))
        val label = c.getString(if (Updater.available(c) != null) R.string.upd_btn_update_now else R.string.upd_btn_check)
        if (button.text.toString() != label) button.text = label
        button.visibility = if (Updater.step != Updater.Step.IDLE) View.GONE else View.VISIBLE
    }
}
