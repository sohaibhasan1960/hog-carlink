package com.yegorkapomidorka.headswap.ui

import com.yegorkapomidorka.headswap.CarLifeState
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaCreds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Обзор 08 R2: пользователю - ресурс и короткий код, сырой текст (русский, исключения) не показывается. */
class StatusTextTest {
    @Test
    fun setupErrorNeverRaw() {
        assertNull(StatusText.setupError(null))
        assertEquals(UiText.res(R.string.home_err_no_cert), StatusText.setupError(AaCreds.MISSING_TEXT))
        val generic = UiText.res(R.string.svc_bridge_failed_user)
        assertEquals(
            UiText.res(R.string.st_with_code, generic, "IllegalStateException"),
            StatusText.setupError("IllegalStateException: /data/user/0/x port 5277"),
        )
        assertEquals(generic, StatusText.setupError("ошибка: рабочий стол не стартовал"))
        assertEquals(generic, StatusText.setupError("тайм-аут"))
    }

    @Test
    fun exceptionCodeIsClassNameOnly() {
        assertEquals("IOException", StatusText.exceptionCode("IOException: Broken pipe"))
        assertEquals("OutOfMemoryError", StatusText.exceptionCode(" OutOfMemoryError"))
        assertNull(StatusText.exceptionCode("жду ГУ"))
        assertNull(StatusText.exceptionCode("Exceptional: text"))
    }

    @Test
    fun statusCodeLivesOnlyWithItsStatus() {
        CarLifeState.setStatus("ждём аксессуар", StatusText.WAIT_ACCESSORY)
        assertEquals(StatusText.WAIT_ACCESSORY, CarLifeState.statusCode())
        assertEquals(R.string.st_wait_accessory, StatusText.statusRes(CarLifeState.statusCode()))
        CarLifeState.status = "работает"
        assertNull(CarLifeState.statusCode())
        assertNull(StatusText.statusRes(null))
    }

    @Test
    fun desktopNotificationNeverShowsRawRussianOrExceptions() {
        fun line(err: String?, dex: String?, car: String?, code: String?, ui: String?) = StatusText.desktopText(err, dex, car, code, ui)
        // статус моста по коду - ресурс, русский статус DEX без кода в арабском интерфейсе отброшен
        assertEquals(listOf(UiText.res(R.string.st_wait_accessory)), line(null, "запуск", "ждём аксессуар", StatusText.WAIT_ACCESSORY, "ar"))
        // без кода и без пользовательского текста - общий «включён»
        assertEquals(listOf(UiText.res(R.string.st_desktop_active)), line(null, "запуск", "работает", null, "ar"))
        // строка ресурса на языке интерфейса проходит как есть
        assertEquals(listOf(UiText.raw("جارٍ الاستعادة 2")), line(null, "جارٍ الاستعادة 2", "работает", null, "ar"))
        // ошибка-исключение: общий ресурс и код класса, без сообщения
        assertEquals(
            listOf(UiText.res(R.string.st_with_code, UiText.res(R.string.st_desktop_failed), "IOException")),
            line("IOException: /data/x", null, null, null, "ar"),
        )
        assertEquals(listOf(UiText.res(R.string.st_desktop_failed)), line("рабочий стол не стартовал", null, null, null, "en"))
        // в русском интерфейсе русские строки - это и есть язык пользователя
        assertEquals(listOf(UiText.raw("запуск"), UiText.raw("работает")), line(null, "запуск", "работает", null, "ru"))
    }

    @Test
    fun qrReasonLocalized() {
        assertEquals(R.string.st_cam_no_permission, QrScan.reasonRes("no permission"))
        assertEquals(R.string.st_cam_not_opened, QrScan.reasonRes("open error 3"))
        assertEquals(R.string.st_cam_not_opened, QrScan.reasonRes("no camera"))
        assertEquals(R.string.st_cam_failed, QrScan.reasonRes("CameraAccessException: x"))
    }

    // G10 (08 R2): каждый код из BridgeService/CarLifeSession даёт ресурс; строка журнала не меняется
    @Test
    fun bridgeAndSessionCodesHaveResources() {
        for (code in listOf(StatusText.ACC_NO_PERMISSION, StatusText.ACC_OPEN_FAILED, StatusText.WAIT_HU, StatusText.BRIDGE_FAILED,
            StatusText.CONNECTING, StatusText.CLOSED, StatusText.VIDEO, StatusText.SESSION_ERROR, StatusText.HU_SILENT)) {
            org.junit.Assert.assertNotNull(code, StatusText.statusRes(code))
        }
        CarLifeState.setStatus("видео: мост", StatusText.VIDEO)
        assertEquals("видео: мост", CarLifeState.status)
        assertEquals(R.string.st_video, StatusText.statusRes(CarLifeState.statusCode()))
        val ui = StatusText.desktopText(null, null, CarLifeState.status, CarLifeState.statusCode(), "ar")
        assertEquals(1, ui.size)
    }
}
