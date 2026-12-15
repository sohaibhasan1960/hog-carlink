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
     * молчать. Только когда не хватает именно почты: у продавца с почтой и ожидающей подпиской этот текст был бы неправдой.
     */
    fun notifyNeedEmail(ctx: Context) {
        if (!signInRequired(ctx)) return
        SupportJob.notify(ctx, SupportJob.NOTIF_ACCOUNT, ctx.getString(R.string.acc_notif_title, AppBrand.name),
            ctx.getString(R.string.acc_notif_text), openSupport = false)
    }

    /** Активация прошла - убрать уведомление «нужна почта». */
    fun clearNotice(ctx: Context) {
        try {
            ctx.getSystemService(android.app.NotificationManager::class.java)?.cancel(SupportJob.NOTIF_ACCOUNT)
        } catch (_: Exception) {
        }
    }
}
