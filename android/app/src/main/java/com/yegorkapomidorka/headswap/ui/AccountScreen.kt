package com.yegorkapomidorka.headswap.ui

import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.yegorkapomidorka.headswap.AppBrand
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.support.AccountGate
import com.yegorkapomidorka.headswap.support.GoogleSignIn
import com.yegorkapomidorka.headswap.support.Licensing
import com.yegorkapomidorka.headswap.support.SupportCloud
import com.yegorkapomidorka.headswap.support.SupportJob
import com.yegorkapomidorka.headswap.support.UsageSeen

/**
 * HOG CarLink: экран активации (AccountGate): почта (вход Google или, где его нет, ввод вручную), телефон по желанию,
 * а в сборке продавца ещё и подписка. Обойти нельзя: «назад» закрывает приложение, MainActivity показывает этот экран
 * поверх любого другого, пока не активировано. ADR 0091.
 */
class AccountScreen(host: MainActivity) : Screen(host) {
    override val view: View
    private val main = Handler(Looper.getMainLooper())
    private val box: LinearLayout
    private val result = ctx.text("", 15f, 500, ctx.clr(R.color.on2)).apply {
        visibility = View.GONE
        gravity = Gravity.CENTER
        lineHeightSp(21)
    }
    private var busy = false
    private var signInFailed = false
    private var licState: Licensing.State? = null
    /** ADR 0091: форма «почта вручную» - сразу, где входа Google нет, иначе после неудачного входа по кнопке. */
    private var emailMode = !GoogleSignIn.supported
    /** ADR 0091: после входа Google - один раз шаг «телефон (по желанию)». */
    private var phoneMode = SupportCloud(host).phonePending
    private var emailField: EditText? = null
    private var phoneField: EditText? = null

    init {
        val c = ctx
        box = c.vbox(16).apply {
            pad(c, 24, 40, 24, 24)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        view = ScrollView(c).apply {
            isFillViewport = true
            addView(box)
        }
        render()
    }

    private fun render() {
        val c = ctx
        box.removeAllViews()
        (result.parent as? LinearLayout)?.removeView(result)
        if (AppBrand.isSeller) box.addView(SellerCard.logo(c), lp(MATCH, c.dp(110)))
        box.addView(c.text(c.getString(R.string.acc_title), 26f, 600).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        if (phoneMode) {
            renderPhoneStep()
        } else if (AccountGate.signInRequired(c) && emailMode) {
            renderEmailForm()
        } else if (AccountGate.signInRequired(c)) {
            box.addView(centered(c.getString(R.string.acc_why), 16f), lp(MATCH, WRAP))
            // HOG CarLink (обзор 12-12, 03 R8): в центре вход делают на чужом телефоне - напоминаем, чей нужен аккаунт
            box.addView(centered(c.getString(R.string.acc_owner), 15f), lp(MATCH, WRAP))
            box.addView(c.primaryButton(c.getString(R.string.sup_google_btn)).apply { setOnClickListener { signIn() } },
                lp(MATCH, WRAP).apply { topMargin = c.dp(16) })
            box.addView(result, lp(MATCH, WRAP))
            // ADR 0091: вход Google не прошёл (нет аккаунта, Huawei и т.п.) - почта вручную, в обеих сборках
            if (signInFailed || offlineWarned) {      // без сети - не ждать падения Credential Manager
                box.addView(c.tonalButton(c.getString(R.string.acc_no_google)).apply {
                    setOnClickListener {
                        emailMode = true
                        render()
                    }
                }, lp(MATCH, WRAP))
            }
            box.addView(centered(AppBrand.sellerNote(c.getString(R.string.acc_note), c.getString(R.string.acc_note_seller)), 13f), lp(MATCH, WRAP).apply { topMargin = c.dp(24) })
            // HOG (07 R9): что уходит с телефона и куда
            box.addView(c.containerButton(c.getString(R.string.priv_title)).apply { setOnClickListener { host.showPrivacy() } },
                lp(MATCH, WRAP).apply { topMargin = c.dp(8) })
        } else {
            val text = when (licState) {
                null -> R.string.acc_lic_checking
                Licensing.State.PENDING -> R.string.acc_lic_pending
                Licensing.State.SUSPENDED -> R.string.acc_lic_suspended
                Licensing.State.EXPIRED -> R.string.acc_lic_expired
                Licensing.State.NONE -> R.string.acc_lic_offline
                Licensing.State.REFUSED -> R.string.acc_lic_refused
                Licensing.State.OK -> R.string.acc_lic_checking
            }
            box.addView(centered(c.getString(text), 17f), lp(MATCH, WRAP))
            box.addView(result, lp(MATCH, WRAP))      // HOG CarLink (03 R8): подсказка «назад» видна и здесь
            if (licState != null && !busy) {
                box.addView(c.primaryButton(c.getString(R.string.acc_retry)).apply { setOnClickListener { checkLicense() } },
                    lp(MATCH, WRAP).apply { topMargin = c.dp(8) })
            }
        }
        if (AppBrand.isSeller) box.addView(SellerCard.contacts(c), lp(MATCH, WRAP).apply { topMargin = c.dp(16) })
    }

    /** ADR 0091: почта (обязательно) и телефон (по желанию) вручную. Сети не требует - профиль уйдёт задачей. */
    private fun renderEmailForm() {
        val c = ctx
        box.addView(centered(c.getString(R.string.acc_email_why), 16f), lp(MATCH, WRAP))
        val cloud = SupportCloud(c)
        val email = field(c.getString(R.string.acc_email_hint), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
            .apply { setText(cloud.contactEmail) }
        val phone = phoneInput(cloud.phone)
        emailField = email
        phoneField = phone
        box.addView(email, lp(MATCH, c.dp(52)).apply { topMargin = c.dp(8) })
        box.addView(phone, lp(MATCH, c.dp(52)))
        box.addView(c.primaryButton(c.getString(R.string.acc_continue)).apply { setOnClickListener { saveEmail() } },
            lp(MATCH, WRAP).apply { topMargin = c.dp(8) })
        box.addView(result, lp(MATCH, WRAP))
        if (GoogleSignIn.supported) {
            box.addView(c.tonalButton(c.getString(R.string.acc_use_google)).apply {
                setOnClickListener {
                    emailMode = false
                    render()
                }
            }, lp(MATCH, WRAP))
        }
        box.addView(centered(c.getString(R.string.acc_email_note), 13f), lp(MATCH, WRAP).apply { topMargin = c.dp(16) })
        box.addView(c.containerButton(c.getString(R.string.priv_title)).apply { setOnClickListener { host.showPrivacy() } },
            lp(MATCH, WRAP).apply { topMargin = c.dp(8) })
    }

    private fun saveEmail() {
        val e = emailField?.text?.toString()?.trim().orEmpty()
        val p = phoneField?.text?.toString()?.trim().orEmpty()
        if (!SupportCloud.emailOk(e)) {
            say(ctx.getString(R.string.acc_email_bad), R.color.warn)
            return
        }
        if (!SupportCloud.phoneOk(p)) {
            say(ctx.getString(R.string.acc_phone_bad), R.color.warn)
            return
        }
        val cloud = SupportCloud(ctx)
        cloud.contactEmail = e
        cloud.phone = p
        cloud.phoneAsked = true
        AppLog.i("активация: почта введена вручную${if (p.isEmpty()) "" else ", с телефоном"}", true)
        UsageSeen.profileChanged(ctx)
        emailMode = false
        say("", R.color.on2)
        afterEmail()
    }

    /** ADR 0091: после входа Google - телефон по желанию, один раз. */
    private fun renderPhoneStep() {
        val c = ctx
        box.addView(centered(c.getString(R.string.acc_phone_why), 16f), lp(MATCH, WRAP))
        val phone = phoneInput(SupportCloud(c).phone)
        phoneField = phone
        box.addView(phone, lp(MATCH, c.dp(52)).apply { topMargin = c.dp(8) })
        box.addView(c.primaryButton(c.getString(R.string.acc_continue)).apply { setOnClickListener { savePhone(skip = false) } },
            lp(MATCH, WRAP).apply { topMargin = c.dp(8) })
        box.addView(result, lp(MATCH, WRAP))
        box.addView(c.tonalButton(c.getString(R.string.acc_phone_skip)).apply { setOnClickListener { savePhone(skip = true) } },
            lp(MATCH, WRAP))
    }

    private fun savePhone(skip: Boolean) {
        val p = if (skip) "" else phoneField?.text?.toString()?.trim().orEmpty()
        if (!SupportCloud.phoneOk(p)) {
            say(ctx.getString(R.string.acc_phone_bad), R.color.warn)
            return
        }
        val cloud = SupportCloud(ctx)
        cloud.phone = p
        cloud.phoneAsked = true
        cloud.phonePending = false
        AppLog.i("активация: телефон ${if (p.isEmpty()) "не дан" else "дан"}", true)
        UsageSeen.profileChanged(ctx)
        phoneMode = false
        say("", R.color.on2)
        afterEmail()
    }

    /** Почта есть: в сборке продавца - подписка, иначе готово. */
    private fun afterEmail() {
        if (AccountGate.required(ctx)) {
            render()
            checkLicense()
        } else {
            host.accountDone()
        }
    }

    private fun phoneInput(value: String) = field(ctx.getString(R.string.acc_phone_hint), InputType.TYPE_CLASS_PHONE).apply { setText(value) }

    private fun field(hint: String, type: Int): EditText = EditText(ctx).apply {
        this.hint = hint
        inputType = type
        isSingleLine = true
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(ctx.clr(R.color.on))
        setHintTextColor(ctx.clr(R.color.on2))
        background = ctx.shape(ctx.clr(R.color.surf2), 14)
        pad(ctx, 14, 0, 14, 0)
        typeface = ctx.sans(400)
        textDirection = View.TEXT_DIRECTION_LTR      // почта и номер - всегда слева направо, и в арабском интерфейсе
    }

    private fun centered(s: String, sp: Float) = ctx.text(s, sp, 400, ctx.clr(R.color.on2)).apply {
        gravity = Gravity.CENTER
        lineHeightSp(sp * 1.5f)
    }

    private fun say(text: String, color: Int) {
        result.text = text
        result.setTextColor(ctx.clr(color))
        result.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun signIn() {
        if (busy) return
        // HOG CarLink (03 R8): без интернета вход Google падает с непонятной ошибкой - говорим заранее. Только
        // предупреждение: VALIDATED бывает ложным (VPN, только что подключились), второе нажатие входит всё равно
        if (!offlineWarned && !online()) {
            offlineWarned = true
            AppLog.i("активация: нет интернета (VALIDATED), предупредили")
            render()
            say(ctx.getString(R.string.acc_offline), R.color.warn)
            return
        }
        busy = true
        say(ctx.getString(R.string.sup_google_wait), R.color.on2)
        GoogleSignIn.start(host) { r ->
            busy = false
            when (r) {
                is GoogleSignIn.Result.Ok -> {
                    AppLog.i("активация: вход Google выполнен", true)
                    SupportJob.schedule(ctx)
                    UsageSeen.profileChanged(ctx)
                    if (!SupportCloud(ctx).phoneAsked) {
                        SupportCloud(ctx).phonePending = true
                        phoneMode = true
                        say("", R.color.on2)
                        render()
                    } else {
                        afterEmail()
                    }
                }
                is GoogleSignIn.Result.Cancelled -> say("", R.color.on2)
                is GoogleSignIn.Result.Failed -> {
                    signInFailed = true
                    render()
                    say(when {
                        "NoCredential" in r.why -> ctx.getString(R.string.sup_google_no_account)
                        "ProviderConfiguration" in r.why || "Unsupported" in r.why -> ctx.getString(R.string.sup_google_no_provider)
                        else -> ctx.getString(R.string.sup_google_failed, r.why)
                    }, R.color.warn)
                }
            }
        }
    }

    /** Сборка продавца: проверить (или создать) лицензию на сервере. */
    private fun checkLicense() {
        if (busy) return
        busy = true
        licState = null
        render()
        val app = ctx.applicationContext
        Thread({
            val s = Licensing.refreshQuietly(app)
            main.post {
                busy = false
                licState = s
                if (!AccountGate.required(ctx)) host.accountDone() else render()
            }
        }, "license-check").start()
    }

    override fun onShow() {
        if (phoneMode) return
        when {
            !AccountGate.required(ctx) -> host.accountDone()
            AppBrand.isSeller && !AccountGate.signInRequired(ctx) -> checkLicense()
        }
    }

    private fun online(): Boolean = try {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    } catch (e: Exception) {
        true      // не смогли узнать - не мешаем входу
    }

    private var backAt = 0L
    private var offlineWarned = false

    /**
     * Без активации приложением пользоваться нельзя: «назад» закрывает его. HOG CarLink (03 R8): не молча - первое
     * нажатие объясняет, второе в течение 3 с закрывает.
     */
    override fun onBack(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - backAt < BACK_AGAIN_MS) {
            host.finish()
        } else {
            backAt = now
            say(ctx.getString(R.string.acc_back_hint), R.color.warn)
        }
        return true
    }

    private companion object {
        const val BACK_AGAIN_MS = 3_000L
    }
}
