package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkShareTest {
    @Test
    fun fileNameCarriesVersion() {
        assertEquals("HOG-CarLink-4.1.1-hog.74.apk", ApkShare.fileName("4.1.1-hog.74"))
        assertEquals("HOG-CarLink-4.1.1-hog.74-carbit1.apk", ApkShare.fileName("4.1.1-hog.74-carbit1"))
    }

    @Test
    fun fileNameIsSafeForLogProvider() {
        for (v in listOf("../../x", "a/b\\c", "1.0 beta", "v..2", " ", "")) {
            val n = ApkShare.fileName(v)
            assertFalse(n, n.contains('/') || n.contains('\\') || n.contains("..") || n.contains(' '))
            assertTrue(n, n.startsWith("HOG-CarLink-") && n.endsWith(".apk"))
        }
        assertEquals("HOG-CarLink-unknown.apk", ApkShare.fileName(""))
        assertEquals("Car-App-2.0.apk", ApkShare.fileName("2.0", "Car App"))
        assertEquals("HOG-CarLink-1.0.apk", ApkShare.fileName("1.0", "../"))
    }

    @Test
    fun releaseIsNotTestBuild() {
        assertFalse(ApkShare.isTestBuild("4.1.1-hog.74"))
        assertFalse(ApkShare.isTestBuild("4.1.1-hog.100"))
    }

    @Test
    fun suffixAfterHogNumberIsTestBuild() {
        assertTrue(ApkShare.isTestBuild("4.1.1-hog.74-carbit1"))
        assertTrue(ApkShare.isTestBuild("4.1.1-hog.74test"))
        assertTrue(ApkShare.isTestBuild("4.1.1-hog.74-smoke"))
        assertTrue(ApkShare.isTestBuild("4.1.1-hog.74-cx5test1"))
    }

    @Test
    fun versionWithoutHogNumberIsNotFlagged() {
        assertFalse(ApkShare.isTestBuild("1.2.0"))
        assertFalse(ApkShare.isTestBuild(""))
    }

    @Test
    fun splitInstallFallsBackToLink() {
        assertEquals(ApkShare.Route.FILE, ApkShare.route(null))
        assertEquals(ApkShare.Route.FILE, ApkShare.route(emptyArray()))
        assertEquals(ApkShare.Route.LINK, ApkShare.route(arrayOf("/data/app/x/split_config.arm64_v8a.apk")))
    }
}
