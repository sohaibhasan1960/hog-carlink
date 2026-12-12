package com.yegorkapomidorka.headswap.about

import com.yegorkapomidorka.headswap.prayer.Adhkar
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * HOG CarLink: ни один байт защищённого содержимого (Коран, разметка мусхафа, шрифт, азкары, азаны, икама) не меняется
 * незаметно. Отпечатки - в реестре источников assets/licenses/SOURCES.json; тест пересчитывает их по файлам.
 * Отпечаток - по сырым байтам файла, без нормализации концов строк (ревью G4 §2.2): файлы помечены `-text`, поэтому
 * байты в рабочей копии = байты blob в git = байты в APK. Любой изменённый байт, включая CR, роняет тест.
 */
class ProtectedContentFingerprintTest {
    private val register = JSONObject(File("src/main/assets/licenses/SOURCES.json").readText(Charsets.UTF_8))

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Файл совпадает с отпечатком реестра байт в байт. */
    private fun matches(f: File, sha: String) = sha256(f.readBytes()) == sha

    private fun protectedFiles(): List<Triple<String, File, JSONObject>> {
        val sources = register.getJSONArray("sources")
        return (0 until sources.length()).flatMap { i ->
            val s = sources.getJSONObject(i)
            val files = s.getJSONArray("files")
            (0 until files.length()).map { k -> files.getJSONObject(k).let { Triple(s.getString("id"), File(it.getString("path")), it) } }
        }
    }

    @Test
    fun everyProtectedFileMatchesItsRegisteredFingerprint() {
        val all = protectedFiles()
        for ((id, file, f) in all) {
            assertTrue("нет файла ${file.path}", file.isFile)
            assertEquals("отпечаток ${file.path} ($id)", f.getString("sha256"), sha256(file.readBytes()))
            // текст источника - с LF; CR означал бы, что файл пересохранили (или git перевёл концы строк)
            if (f.getBoolean("text")) assertTrue("CR в ${file.path}", file.readBytes().none { it == '\r'.code.toByte() })
        }
        // Коран, hafs.tsv, layout.txt, шрифт мусхафа, азкары, два азана, шрифт Noto Naskh (G7, ADR 0060)
        assertEquals(8, all.size)
    }

    /** Проверка проверки: один изменённый байт (в том числе LF -> CRLF) во временной копии - отпечаток не сходится. */
    @Test
    fun oneChangedByteInACopyFailsTheFingerprint() {
        val (_, file, f) = protectedFiles().first { it.third.getBoolean("text") }
        val sha = f.getString("sha256")
        val tmp = File.createTempFile("protected", ".bin")
        try {
            val b = file.readBytes()
            tmp.writeBytes(b)
            assertTrue(matches(tmp, sha))
            tmp.writeBytes(b.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
            assertTrue(!matches(tmp, sha))
            val lf = b.indexOf('\n'.code.toByte())
            tmp.writeBytes(b.copyOfRange(0, lf) + byteArrayOf('\r'.code.toByte()) + b.copyOfRange(lf, b.size))
            assertTrue(!matches(tmp, sha))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun iqamaTextInCodeMatchesItsRegisteredFingerprint() {
        val sources = register.getJSONArray("sources")
        val iqama = (0 until sources.length()).map { sources.getJSONObject(it) }.first { it.getString("id") == "iqama-text" }
        assertEquals(iqama.getJSONObject("code").getString("sha256"), sha256(Adhkar.IQAMA.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun everySourceHasLicenceStatusAndSeparateApprovalAndSignoffFields() {
        val sources = register.getJSONArray("sources")
        val statuses = setOf("ثابتة", "مستخرجة", "ملتبسة")
        for (i in 0 until sources.length()) {
            val s = sources.getJSONObject(i)
            assertTrue("${s.getString("id")}: licenceStatus", s.getString("licenceStatus") in statuses)
            assertTrue("${s.getString("id")}: sourceApproval", s.has("sourceApproval"))
            assertTrue("${s.getString("id")}: reviewerSignoff", s.has("reviewerSignoff"))
            if (!s.isNull("licenceAsset")) assertTrue(File("src/main/assets/licenses/" + s.getString("licenceAsset")).isFile)
        }
    }

    @Test
    fun protectedFilesAreMarkedBinaryForGitLineEndings() {
        val attrs = File("../../.gitattributes").readText(Charsets.UTF_8)
        for (p in listOf("quran_uthmani.txt", "hafs.tsv", "layout.txt", "adhkar_ar.json", "adhan_default.ogg", "adhan_fast.mp3", "uthmanic_hafs.ttf")) {
            // действует последняя строка с этим путём: она и должна быть с -text
            val last = attrs.lines().lastOrNull { !it.trimStart().startsWith("#") && it.contains(p) }
            assertNotNull("$p нет в .gitattributes", last)
            assertTrue("$p без -text", last!!.contains("-text"))
        }
    }
}
