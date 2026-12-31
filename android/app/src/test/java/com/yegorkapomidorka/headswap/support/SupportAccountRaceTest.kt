package com.yegorkapomidorka.headswap.support

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** CAPA-1: экран активации и фоновая задача просят токен одновременно, каждый своим SupportCloud. */
class SupportAccountRaceTest {
    @Test
    fun parallelFirstUseCreatesOneAccount() {
        val sp = MemPrefs()
        val signUps = AtomicInteger()
        val net = { _: String, url: String, _: String? ->
            check("accounts:signUp" in url) { url }
            val n = signUps.incrementAndGet()
            Thread.sleep(100)      // пока идёт первый запрос, второй уже ждёт
            """{"idToken":"t$n","refreshToken":"r$n","localId":"u$n","expiresIn":"3600"}"""
        }
        val pool = Executors.newFixedThreadPool(4)
        try {
            val go = CountDownLatch(1)
            val jobs = (1..4).map { pool.submit<String> { go.await(); SupportCloud(sp, net).token() } }
            go.countDown()
            assertEquals(setOf("t1"), jobs.map { it.get(10, TimeUnit.SECONDS) }.toSet())
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, signUps.get())
        assertEquals("u1", SupportCloud(sp, net).uid)
    }

    /** SharedPreferences в памяти: android.jar в unit-тестах - заглушка. */
    private class MemPrefs : SharedPreferences {
        private val m = ConcurrentHashMap<String, Any>()
        override fun getAll(): MutableMap<String, *> = HashMap(m)
        override fun getString(k: String, d: String?): String? = m[k] as String? ?: d
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(k: String, d: MutableSet<String>?): MutableSet<String>? = m[k] as MutableSet<String>? ?: d
        override fun getInt(k: String, d: Int): Int = m[k] as Int? ?: d
        override fun getLong(k: String, d: Long): Long = m[k] as Long? ?: d
        override fun getFloat(k: String, d: Float): Float = m[k] as Float? ?: d
        override fun getBoolean(k: String, d: Boolean): Boolean = m[k] as Boolean? ?: d
        override fun contains(k: String): Boolean = m.containsKey(k)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private fun put(k: String, v: Any?): SharedPreferences.Editor = apply { if (v == null) m.remove(k) else m[k] = v }
            override fun putString(k: String, v: String?) = put(k, v)
            override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v)
            override fun putInt(k: String, v: Int) = put(k, v)
            override fun putLong(k: String, v: Long) = put(k, v)
            override fun putFloat(k: String, v: Float) = put(k, v)
            override fun putBoolean(k: String, v: Boolean) = put(k, v)
            override fun remove(k: String) = put(k, null)
            override fun clear(): SharedPreferences.Editor = apply { m.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }
}
