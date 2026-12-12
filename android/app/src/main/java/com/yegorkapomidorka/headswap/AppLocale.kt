package com.yegorkapomidorka.headswap

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Язык интерфейса приложения: «system», «en», «ru» или «ar». HOG (обзор 08 R15, ADR 0061): кто язык ещё не выбирал,
 * начинает с арабского ([applyDefault]); выбранный раньше язык, в том числе «system», не трогаем.
 * Арабский применяется с расширением «-u-nu-latn» (западные цифры 0–9, как в остальном интерфейсе и на ГУ);
 * [get] возвращает «ar» (сравнение по language).
 * Android 13+: системный per-app язык (LocaleManager, виден и в системных настройках, см. res/xml/locales_config.xml).
 * Android 10–12: выбор хранится в prefs, контексты activity/сервисов оборачиваются через [wrap] в attachBaseContext.
 */
object AppLocale {
    const val SYSTEM = "system"
    val TAGS = listOf(SYSTEM, "en", "ru", "ar")

    /** Язык по умолчанию для тех, кто ещё не выбирал (решение владельца: аудитория в Иордании). */
    const val DEFAULT = "ar"

    /**
     * Языки в списке настроек (обзор 08 R13): русский скрыт, но остаётся тем, у кого он уже выбран, - иначе его строка
     * пропала бы из списка вместе с отметкой. В логах и values-ru русский остаётся как есть.
     */
    fun pickerTags(current: String): List<String> = TAGS.filter { it != "ru" || current == "ru" }

    /** Строки списка языков в настройках: пары (тег, ресурс) из [all], отфильтрованные по [pickerTags]. */
    fun <T> pickerEntries(all: List<Pair<String, T>>, current: String): List<Pair<String, T>> {
        val shown = pickerTags(current)
        return all.filter { it.first in shown }
    }

    /**
     * Что записать тому, кто язык не выбирал, или null (выбор уже есть: в prefs, где и явный «system», или per-app язык
     * системы на 33+). Решение менеджера (ревью G7): у кого система на русском, остаётся «system», то есть русский
     * («русский остаётся тем, кто на нём»); остальные получают [DEFAULT]. Чистая функция для теста.
     */
    fun defaultFor(hasStoredChoice: Boolean, systemListEmpty: Boolean, systemLanguage: String?): String? = when {
        hasStoredChoice || !systemListEmpty -> null
        systemLanguage == "ru" -> SYSTEM
        else -> DEFAULT
    }

    private const val PREFS = "app_locale"
    private const val KEY = "tag"

    /** Текущий выбор: на 33+ из LocaleManager (его могли сменить в системных настройках), ниже из prefs. */
    fun get(ctx: Context): String {
        if (Build.VERSION.SDK_INT >= 33) {
            val list = ctx.getSystemService(LocaleManager::class.java).applicationLocales
            if (list.isEmpty) return SYSTEM
            return list[0].language.takeIf { it in TAGS } ?: SYSTEM
        }
        return stored(ctx)
    }

    /** Сменить язык. На 33+ система сама пересоздаёт activity; ниже вызывающий делает recreate(). */
    fun set(ctx: Context, tag: String) {
        val t = if (tag in TAGS) tag else SYSTEM
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.getSystemService(LocaleManager::class.java).applicationLocales =
                if (t == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(applyTag(t))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, t).apply()
    }

    /**
     * Первый запуск без выбора языка: арабский (с латинскими цифрами). Зовётся из [HeadswapApp.onCreate] до первой
     * activity; после этого выбор записан в prefs, и повторно ничего не меняется.
     */
    fun applyDefault(ctx: Context) {
        try {
            val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY)
            val systemEmpty = Build.VERSION.SDK_INT < 33 || ctx.getSystemService(LocaleManager::class.java).applicationLocales.isEmpty
            val sysLang = android.content.res.Resources.getSystem().configuration.locales[0]?.language
            val tag = defaultFor(stored, systemEmpty, sysLang) ?: return
            set(ctx, tag)
            AppLog.i("язык: выбора не было, система=$sysLang, записано $tag")
        } catch (e: Exception) {
            AppLog.e("язык: арабский по умолчанию не включён", e)
        }
    }

    /** Нужен ли ручной recreate() после [set]. */
    val needsRecreate: Boolean get() = Build.VERSION.SDK_INT < 33

    /** Тег для системы: у арабского принудительно латинские цифры. */
    private fun applyTag(tag: String): String = if (tag == "ar") "ar-u-nu-latn" else tag

    private fun stored(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM) ?: SYSTEM

    /**
     * Контекст с выбранным языком для Android 10–12 (на 33+ система уже подставила per-app язык). На любом API
     * арабский без системы цифр получает западные цифры ([latnDigits]); остальное на 33+ возвращается как есть.
     * Использовать в attachBaseContext и там, где строки берутся из applicationContext.
     */
    fun wrap(base: Context): Context {
        val tag = if (Build.VERSION.SDK_INT >= 33) SYSTEM else stored(base)
        val locale = if (tag != SYSTEM) Locale.forLanguageTag(applyTag(tag)) else latnDigits(base.resources.configuration.locales[0])
        if (locale == null || locale == base.resources.configuration.locales[0]) return base
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocales(LocaleList(locale))
        return base.createConfigurationContext(cfg)
    }

    /**
     * Арабский без явной системы цифр (системный язык ar-SA или per-app «ar» из системных настроек Android 13+)
     * дал бы восточно-арабские цифры в getString(%d) - возвращаем ту же локаль с «nu=latn». Иначе null.
     */
    private fun latnDigits(l: Locale?): Locale? {
        if (l == null || l.language != "ar" || l.getUnicodeLocaleType("nu") != null) return null
        return Locale.Builder().setLocale(l).setUnicodeLocaleKeyword("nu", "latn").build()
    }
}
