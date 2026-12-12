package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Обзор 08 R3, R6, R7: файл шрифта Naskh, формы чисел в plurals, цифры 0–9 в num(). */
class ArabicTextTest {
    private fun res(path: String) = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.isFile }

    @Test
    fun naskhFileIsTheReleasedOneAndCoversArabic() {
        val bytes = res("res/font/noto_naskh_arabic_vf.ttf").readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        // notofonts/arabic, тег NotoNaskhArabic-v2.021, unhinted/slim-variable-ttf (ADR 0060)
        assertEquals("6d5f74a8c0e1b0e54ae876f0a287690642a1a6c3e84bdcf68ff467f24d799edd", sha)
        val cps = cmap(bytes)
        assertEquals(256, (0x0600..0x06FF).count { it in cps })
        val ofl = res("assets/licenses/OFL-NotoNaskhArabic.txt").readText()
        assertTrue(ofl.startsWith("Copyright 2022 The Noto Project Authors"))
        assertTrue(ofl.contains("SIL OPEN FONT LICENSE Version 1.1"))
    }

    @Test
    fun arabicPluralsHaveAllSixForms() {
        for ((dir, need) in listOf(
            "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
            "values-ru" to setOf("one", "few", "many", "other"),
            "values" to setOf("one", "other"),
        )) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(res("res/$dir/plurals.xml"))
            val plurals = doc.getElementsByTagName("plurals")
            assertTrue(plurals.length > 0)
            for (i in 0 until plurals.length) {
                val items = (plurals.item(i) as org.w3c.dom.Element).getElementsByTagName("item")
                val q = (0 until items.length).map { (items.item(it) as org.w3c.dom.Element).getAttribute("quantity") }.toSet()
                assertEquals("$dir ${plurals.item(i).attributes.getNamedItem("name").nodeValue}", need, q)
            }
        }
    }

    @Test
    fun noCyrillicInArabicFilesOfG7() {
        for (f in listOf("res/values-ar/strings_status.xml", "res/values-ar/plurals.xml")) {
            // комментарии в XML по-русски (договор репозитория), проверяем только видимый текст
            val visible = res(f).readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            assertFalse(f, visible.any { it in '\u0400'..'\u04FF' })
        }
    }

    @Test
    fun numUsesLatinDigitsUnderArabicSystemLocale() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("12.5", num("%.1f", 12.46))
            assertEquals("007.mp3", num("%03d.mp3", 7))
            // G10 (08 R7): адрес суры не зависит от локали
            assertEquals(true, com.yegorkapomidorka.headswap.quran.Quran.Reciter.values().first().url(7).endsWith("/007.mp3"))
        } finally {
            Locale.setDefault(old)
        }
    }

    /** Кодовые точки из таблицы cmap (форматы 4 и 12). */
    private fun cmap(d: ByteArray): Set<Int> {
        val b = ByteBuffer.wrap(d)
        val n = b.getShort(4).toInt() and 0xFFFF
        var off = -1
        for (i in 0 until n) {
            val tag = String(d, 12 + 16 * i, 4, Charsets.US_ASCII)
            if (tag == "cmap") off = b.getInt(12 + 16 * i + 8)
        }
        val cps = HashSet<Int>()
        val tables = b.getShort(off + 2).toInt() and 0xFFFF
        for (i in 0 until tables) {
            val s = off + b.getInt(off + 4 + 8 * i + 4)
            when (b.getShort(s).toInt() and 0xFFFF) {
                4 -> {
                    val segX2 = b.getShort(s + 6).toInt() and 0xFFFF
                    for (k in 0 until segX2 / 2) {
                        val end = b.getShort(s + 14 + 2 * k).toInt() and 0xFFFF
                        val start = b.getShort(s + 16 + segX2 + 2 * k).toInt() and 0xFFFF
                        if (start != 0xFFFF) for (c in start..end) cps.add(c)
                    }
                }
                12 -> {
                    val groups = b.getInt(s + 12)
                    for (g in 0 until groups) for (c in b.getInt(s + 16 + 12 * g)..b.getInt(s + 20 + 12 * g)) cps.add(c)
                }
            }
        }
        return cps
    }
}
