package com.yegorkapomidorka.headswap.diag

import com.yegorkapomidorka.headswap.support.AutoReport
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * HOG G6 (07 R3 шаг 2, ADR 0016/0058): тот же разбор, что и LogDiagTest, но по логу после очистки при отправке
 * ([AutoReport.redactLines]). Очистка прячет значения, а не маркеры: причины, баллы и факты обязаны совпасть.
 */
class LogDiagRedactTest {
    private val toolsDir: File = run {
        var d: File? = File(System.getProperty("user.dir")!!).absoluteFile
        while (d != null && !File(d, "tools/logdiag_cases/cases.json").isFile) d = d.parentFile
        File(requireNotNull(d) { "не найден tools/logdiag_cases" }, "tools")
    }
    private val casesDir = File(toolsDir, "logdiag_cases")
    private val rules = LogDiag.parseRules(File(toolsDir, "logdiag_rules.json").readText(Charsets.UTF_8))

    private fun run(text: String, version: String) = LogDiag.run(
        listOf("headswap-20261012-090000.log" to text), LogDiag.Env(version, "Google Pixel 8", "16", 36), rules, false)

    @Test
    fun redactedLogsGiveTheSameDiagnosis() {
        val cases = JSONArray(File(casesDir, "cases.json").readText(Charsets.UTF_8))
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val raw = File(casesDir, c.getString("log")).readText(Charsets.UTF_8)
            val red = AutoReport.redactLines(raw.lineSequence()).joinToString("\n")
            val a = run(raw, c.getString("version"))
            val b = run(red, c.getString("version"))
            val name = c.getString("log")
            assertEquals(name, a.causes.map { it.id to it.score }, b.causes.map { it.id to it.score })
            assertEquals(name, a.facts.toString(), b.facts.toString())
        }
    }
}
