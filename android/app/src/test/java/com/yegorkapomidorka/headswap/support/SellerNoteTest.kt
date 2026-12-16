package com.yegorkapomidorka.headswap.support

import com.yegorkapomidorka.headswap.AppBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Фраза о сборках продавцов не входит в тексты, которые видит пользователь HOG. */
class SellerNoteTest {
    private val sellerWords = Regex("seller|продав|البائع")

    private fun str(file: String, name: String): String {
        val s = File(file).readText(Charsets.UTF_8)
        return Regex("<string name=\"$name\">(.*?)</string>").find(s)?.groupValues?.get(1)
            ?: error("$name not in $file")
    }

    @Test
    fun hogTextsHaveNoSellerSentence() {
        for (dir in listOf("values", "values-ar", "values-ru")) {
            for ((file, key) in listOf("strings_support.xml" to "acc_note", "strings_privacy.xml" to "priv_account")) {
                val path = "src/main/res/$dir/$file"
                assertFalse("$path $key", sellerWords.containsMatchIn(str(path, key)))
                assertTrue("$path ${key}_seller", sellerWords.containsMatchIn(str(path, "${key}_seller")))
            }
        }
    }

    @Test
    fun sellerNoteOnlyForSeller() {
        assertEquals("a", AppBrand.sellerNote("a", "b", seller = false))
        assertEquals("a b", AppBrand.sellerNote("a", "b", seller = true))
    }
}
