package com.yegorkapomidorka.headswap.support

import android.content.Context
import com.yegorkapomidorka.headswap.AppBrand
import com.yegorkapomidorka.headswap.R

/**
 * HOG CarLink: активация. Нужна почта и, в сборке продавца, действующая подписка (Licensing). Пока чего-то нет,
 * приложение показывает только экран активации (AccountScreen), а мост к машине не запускается - то есть почта
 * спрашивается до первого подключения к машине (Wi-Fi машины интернета не даёт, на подключении вход не прошёл бы).
 * ADR 0091: почта нужна всем. Вход Google (Android 14+, Credential Manager) даёт проверенную почту; где его нет
 * (Android 13, Huawei) или он не прошёл - почту вводят вручную (contactEmail). Ввод вручную сети не требует.
 * Проверка только по кэшу: годится и для фоновых запусков без сети.
 */
object AccountGate {
    /** Чистая логика для тестов: почты ещё нет - ни Google, ни введённой. */
    fun signInRequired(googleEmail: String, contactEmail: String): Boolean = googleEmail.isBlank() && contactEmail.isBlank()

    /** Чистая логика для тестов: приложение ещё не активировано. */
    fun required(googleEmail: String, contactEmail: String, seller: Boolean, licenseOk: Boolean): Boolean =
        signInRequired(googleEmail, contactEmail) || (seller && !licenseOk)

    fun signInRequired(ctx: Context): Boolean {
        val c = SupportCloud(ctx)
        return signInRequired(c.googleEmail, c.contactEmail)
    }

    fun required(ctx: Context): Boolean = signInRequired(ctx) || (AppBrand.isSeller && !Licensing.valid(ctx))

    /**
     * ADR 0091: мост не поднят, потому что почты нет (обновились и не открыли приложение) - позвать в приложение, а не
     * молчать. Почта есть, но у продавца нет действующей подписки - назвать эту причину, а не просить почту; и сверить
     * подписку с сервером: продление могло ещё не дойти до телефона (CAPA-1).
     */
    fun notifyBlocked(ctx: Context) {
        if (!signInRequired(ctx)) {
            val text = licenceNotice(Licensing.cached(ctx)) ?: return
            SupportJob.notify(ctx, SupportJob.NOTIF_ACCOUNT, ctx.getString(R.string.acc_notif_lic_title, AppBrand.name),
                ctx.getString(text), openSupport = false, alertOnce = true)
            Licensing.refreshInBackground(ctx)
            return
        }
        SupportJob.notify(ctx, SupportJob.NOTIF_ACCOUNT, ctx.getString(R.string.acc_notif_title, AppBrand.name),
            ctx.getString(R.string.acc_notif_text), openSupport = false)
    }

    /** Чистая логика для тестов: чем объяснить, что подписка не даёт подключиться; null - подписка в порядке. */
    fun licenceNotice(state: Licensing.State): Int? = when (state) {
        Licensing.State.OK -> null
        Licensing.State.PENDING -> R.string.acc_lic_pending
        Licensing.State.SUSPENDED -> R.string.acc_lic_suspended
        Licensing.State.EXPIRED -> R.string.acc_lic_expired
        Licensing.State.NONE -> R.string.acc_lic_offline
        Licensing.State.REFUSED -> R.string.acc_lic_refused
    }

    /** Активация прошла - убрать уведомление «нужна почта». */
    fun clearNotice(ctx: Context) {
        try {
            ctx.getSystemService(android.app.NotificationManager::class.java)?.cancel(SupportJob.NOTIF_ACCOUNT)
        } catch (_: Exception) {
        }
    }
}
