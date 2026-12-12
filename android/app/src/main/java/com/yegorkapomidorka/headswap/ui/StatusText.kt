package com.yegorkapomidorka.headswap.ui

import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaCreds

/**
 * HOG (обзор 08 R2, ADR 0061): что видит пользователь вместо внутренних строк состояния. Строки CarLifeState.status и
 * тексты исключений остаются как есть в журнале (язык журнала - договор ADR 0016), а на экран и в уведомление идёт
 * ресурс на языке интерфейса и, где есть, короткий код для поддержки.
 */
object StatusText {
    /** Код состояния «ждём аксессуар» (USB-аксессуар ГУ не найден): Actions.scan. */
    const val WAIT_ACCESSORY = "wait_accessory"

    /** Ресурс для кода из CarLifeState.statusCode(); неизвестный код - null (вызывающий показывает общий текст). */
    fun statusRes(code: String?): Int? = when (code) {
        WAIT_ACCESSORY -> R.string.st_wait_accessory
        else -> null
    }

    private val CYRILLIC = Regex("[\u0400-\u04FF]")

    /**
     * Можно ли показать строку как есть: не текст исключения и, вне русского интерфейса, без кириллицы
     * (внутренние строки состояния пишутся по-русски для журнала). Ресурсы на языке интерфейса проходят.
     */
    fun isUserText(raw: String, uiLanguage: String?): Boolean =
        raw.isNotBlank() && exceptionCode(raw) == null && (uiLanguage == "ru" || !CYRILLIC.containsMatchIn(raw))

    /**
     * Текст уведомления рабочего стола (обзор 08 R2 а, ревью G7 F2): ошибка - как есть, если это текст для пользователя,
     * иначе общий ресурс с кодом класса; без ошибки - статус DEX и статус моста. Статус моста по коду
     * ([statusRes]), без кода - как есть, только если это текст для пользователя. Пусто - «рабочий стол включён».
     */
    fun desktopText(dexError: String?, dexStatus: String?, carStatus: String?, carCode: String?, uiLanguage: String?): List<UiText> {
        if (dexError != null) {
            if (isUserText(dexError, uiLanguage)) return listOf(UiText.raw(dexError))
            val generic = UiText.res(R.string.st_desktop_failed)
            val code = exceptionCode(dexError) ?: return listOf(generic)
            return listOf(UiText.res(R.string.st_with_code, generic, code))
        }
        val parts = ArrayList<UiText>()
        if (dexStatus != null && isUserText(dexStatus, uiLanguage)) parts.add(UiText.raw(dexStatus))
        val res = statusRes(carCode)
        when {
            res != null -> parts.add(UiText.res(res))
            carStatus != null && isUserText(carStatus, uiLanguage) -> parts.add(UiText.raw(carStatus))
        }
        return parts.ifEmpty { listOf(UiText.res(R.string.st_desktop_active)) }
    }

    private val EXCEPTION = Regex("""^([A-Z][A-Za-z0-9_]*(?:Exception|Error))\b""")

    /** Короткий код из «IOException: …» - имя класса без сообщения (в сообщении бывают пути и адреса). Иначе null. */
    fun exceptionCode(raw: String): String? = EXCEPTION.find(raw.trim())?.groupValues?.get(1)

    /**
     * Ошибка запуска моста на главной: нет сертификата - свой текст; любое другое (сообщение исключения, русская строка
     * рабочего стола) - общий «мост не запустился» с кодом класса исключения, если он есть.
     */
    fun setupError(raw: String?): UiText? {
        if (raw == null) return null
        if (raw == AaCreds.MISSING_TEXT) return UiText.res(R.string.home_err_no_cert)
        val generic = UiText.res(R.string.svc_bridge_failed_user)
        val code = exceptionCode(raw) ?: return generic
        return UiText.res(R.string.st_with_code, generic, code)
    }
}
