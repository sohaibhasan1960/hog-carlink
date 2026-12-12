package com.yegorkapomidorka.headswap.about

import android.content.Context
import com.yegorkapomidorka.headswap.R

/** Автор для экрана «О приложении»: имя по языку, ник и страница в Telegram. */
data class Author(val nameRes: Int, val handle: String)

/** Проект с открытой лицензией: правообладатель, лицензия, страница проекта и файл с полным текстом в assets/licenses. */
data class OpenSource(
    val name: String,
    val version: String?,
    val holder: String,
    val license: String,
    val url: String,
    val asset: String,
) {
    /** «Kadb 2.1.5» или просто название, если версия не нужна. */
    val title: String get() = if (version == null) name else "$name $version"
}

/**
 * HOG (05 R11): источник религиозного содержимого для «О приложении»: что взято ([whatRes]), откуда, состояние
 * разрешения (как в реестре assets/licenses/SOURCES.json) и файл с текстом лицензии или заметкой об условиях.
 * Отдельно от [OpenSource]: у mp3quran, everyayah и hisnmuslim нет названной лицензии, придумывать её нельзя.
 */
data class ContentSource(val name: String, val whatRes: Int, val status: String, val url: String, val asset: String)

/** Авторы и сторонние лицензии: один источник для экрана ГУ (лаунчер) и экрана телефона. */
object About {
    val authors = listOf(
        Author(R.string.about_author_yegor, "@YegorkaPomidorka"),
        Author(R.string.about_author_ildar, "@sadykovildar"),
    )

    private const val GPL = "GPL-3.0.txt"
    private const val APACHE = "Apache-2.0.txt"

    /** Версии - те, что реально попадают в APK (gradlew :app:dependencies, releaseRuntimeClasspath). */
    val licenses = listOf(
        OpenSource("Headswap", null, "Yegor, Ildar Sadykov", "GPL-3.0", "https://github.com/YegorkaPomidorka/headswap", GPL),
        OpenSource("headswap_desk", null, "Ildar Sadykov", "GPL-3.0", "https://github.com/SadykovIV/headswap_desk", GPL),
        OpenSource("Kadb", "2.1.5", "Flyfish Studio and contributors", "Apache-2.0", "https://github.com/flyfishxu/Kadb", APACHE),
        OpenSource("spake2-java", "1.1.1", "Muntashir Al-Islam", "GPL-3.0", "https://github.com/Flyfish233/spake2-java", GPL),
        OpenSource("curve25519-elisabeth, ed25519-elisabeth", "0.1.0", "Jack Grigg", "MIT, BSD-3-Clause",
            "https://github.com/cryptography-cafe/curve25519-elisabeth", "MIT-Elisabeth.txt"),
        OpenSource("Bouncy Castle", "1.86", "The Legion of the Bouncy Castle Inc.", "MIT", "https://www.bouncycastle.org", "MIT-BouncyCastle.txt"),
        OpenSource("ZXing", "3.5.3", "ZXing authors", "Apache-2.0", "https://github.com/zxing/zxing", APACHE),
        OpenSource("Morning and Evening Adhkar DB", null, "Seen Arabic", "MIT", "https://github.com/Seen-Arabic/Morning-And-Evening-Adhkar-DB",
            "MIT-AdhkarDB.txt"),
        OpenSource("Beautiful adhan (Wikimedia Commons)", null, "Adam-synagda", "CC0 1.0",
            "https://commons.wikimedia.org/wiki/File:Beautiful_adhan.ogg", "CC0-Adhan.txt"),
        OpenSource("Tanzil Quran Text (Uthmani)", "1.1", "Tanzil Project", "CC BY 3.0", "https://tanzil.net", "CC-BY-3.0-Tanzil.txt"),
        OpenSource("The Adhan - Aaqib Azeez (Wikimedia Commons)", null, "Atcovi", "CC BY-SA 4.0",
            "https://commons.wikimedia.org/wiki/File:The_Adhan_-_Muslim_Call_to_Prayer_-_Aaqib_Azeez.mp3", "CC-BY-SA-4.0-Adhan.txt"),
        OpenSource("Okio", "3.18.2", "Square, Inc.", "Apache-2.0", "https://github.com/square/okio", APACHE),
        OpenSource("AndroidHiddenApiBypass", "6.1", "LSPosed", "Apache-2.0", "https://github.com/LSPosed/AndroidHiddenApiBypass", APACHE),
        OpenSource("Jetpack Compose, AndroidX", "1.9.4", "The Android Open Source Project", "Apache-2.0",
            "https://developer.android.com/jetpack/androidx", APACHE),
        OpenSource("kotlinx.coroutines, Kotlin", "1.11.0", "JetBrains", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines", APACHE),
        OpenSource("JSpecify", "1.0.0", "JSpecify contributors", "Apache-2.0", "https://jspecify.dev", APACHE),
        OpenSource("Golos Text", null, "The Golos Text Project Authors", "SIL OFL 1.1", "https://github.com/googlefonts/golos-text", "OFL-GolosText.txt"),
        OpenSource("JetBrains Mono", null, "The JetBrains Mono Project Authors", "SIL OFL 1.1", "https://github.com/JetBrains/JetBrainsMono",
            "OFL-JetBrainsMono.txt"),
        // HOG (08 R3, G7): запасной арабский шрифт интерфейса, ADR 0060
        OpenSource("Noto Naskh Arabic", "2.021", "The Noto Project Authors", "SIL OFL 1.1", "https://github.com/notofonts/arabic",
            "OFL-NotoNaskhArabic.txt"),
    )

    /**
     * HOG 09 R6(ج): SHA-256 сертификата подписи установленного APK, «AB:CD:…» - техник центра сверяет с опубликованным.
     * Читается при запуске (GET_SIGNING_CERTIFICATES, API 28+); не прочиталось - null.
     */
    fun signingFingerprint(ctx: Context): String? = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
        val certs = info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        certs?.lastOrNull()?.toByteArray()?.let { fingerprint(it) }
    } catch (_: Exception) {
        null
    }

    /** SHA-256 байтов сертификата в виде «AB:CD:…» (32 пары). Чистая. */
    fun fingerprint(cert: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(cert).joinToString(":") { "%02X".format(it) }

    /**
     * HOG (05 R11, 06 R11): откуда текст, страницы, шрифт и звук. Состояние - как в SOURCES.json: «CC BY 3.0» и т.п. -
     * лицензия названа; «إذن عام» - общее разрешение без названной лицензии; «بلا شروط منشورة» - условий нет.
     */
    val contentSources = listOf(
        ContentSource("Tanzil Project", R.string.about_src_text, "CC BY 3.0", "https://tanzil.net", "CC-BY-3.0-Tanzil.txt"),
        ContentSource("Tanzil quran-data", R.string.about_src_pages, "CC BY 3.0", "https://tanzil.net/docs/", "CC-BY-3.0-Tanzil.txt"),
        ContentSource("mushaf-text (sherifshabans)", R.string.about_src_mushaf, "MIT", "https://github.com/sherifshabans/mushaf-text", "MIT-mushaf-text.txt"),
        ContentSource("KFGQPC HAFS Uthmanic Script 0.18", R.string.about_src_font, "KFGQPC", "https://qurancomplex.gov.sa", "KFGQPC-UthmanicHafs.txt"),
        ContentSource("mp3quran.net", R.string.about_src_mp3quran, "إذن عام", "https://www.mp3quran.net", "mp3quran-rights.txt"),
        ContentSource("everyayah.com", R.string.about_src_everyayah, "بلا شروط منشورة", "https://everyayah.com", "everyayah-notice.txt"),
        ContentSource("hisnmuslim.com", R.string.about_src_hisnmuslim, "بلا شروط منشورة", "https://www.hisnmuslim.com", "hisnmuslim-notice.txt"),
    )

    /** Полный текст лицензии из assets/licenses; не прочитался - пустая строка (экран покажет только ссылку на проект). */
    fun readText(ctx: Context, asset: String): String =
        try {
            ctx.assets.open("licenses/$asset").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            ""
        }

    private val RULE = Regex("^[-=_*]{4,}$")
    private val LIST_MARK = Regex("""^\s*(\(?[0-9A-Za-z]{1,2}[.)]|[0-9]+\.)\s""")

    /**
     * Тексты лицензий набраны в 80 колонок: на узком экране строки рвутся как попало. Склеиваем строки одного абзаца,
     * абзацы (пустая строка), пункты списка и отступы заголовков не трогаем, линии из дефисов сворачиваем.
     */
    fun reflow(raw: String): String {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var prevIndented = false
        fun flush() {
            if (cur.isNotEmpty()) out += cur.toString()
            cur.setLength(0)
        }
        for (line in raw.replace("\r\n", "\n").split('\n')) {
            val t = line.trim()
            val indented = line.length - line.trimStart().length >= 8
            when {
                t.isEmpty() -> {
                    flush()
                    if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
                    prevIndented = false
                }
                RULE.matches(t) -> {
                    flush()
                    out += "———"
                    prevIndented = false
                }
                else -> {
                    if (cur.isNotEmpty() && (LIST_MARK.containsMatchIn(line) || (indented && !prevIndented))) flush()
                    if (cur.isNotEmpty()) cur.append(' ')
                    cur.append(t)
                    prevIndented = indented
                }
            }
        }
        flush()
        return out.joinToString("\n").trim()
    }
}
