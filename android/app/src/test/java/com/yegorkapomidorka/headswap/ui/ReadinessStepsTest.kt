package com.yegorkapomidorka.headswap.ui

import com.yegorkapomidorka.headswap.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReadinessStepsTest {
    private val ids get() = Readiness.STEPS.map { it.id }

    @Test
    fun unknownSourcesFollowsAaDev() {
        assertEquals(ids.indexOf(StepId.AA_DEV) + 1, ids.indexOf(StepId.AA_UNKNOWN))
    }

    @Test
    fun everyStepListedOnceAndKeysUnique() {
        // выбор режима, шаги лаунчера и «Какая у вас машина» лежат в EXTRA_STEPS; HOG CarLink (обзор 12-12): шаг USB вернулся (03 R4)
        val all = ids + Readiness.EXTRA_STEPS.map { it.id }
        assertEquals(StepId.values().toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
        assertEquals(StepId.values().size, StepId.values().map { it.key }.toSet().size)
    }

    @Test
    fun unknownSourcesIsOptionalAndManual() {
        val s = Readiness.info(StepId.AA_UNKNOWN)
        assertEquals("aa_unknown", s.id.key)
        // HOG CarLink (03 R2): «Пропустить» ведёт дальше, но не ставит отметку - чеклист покажет «Пропущено»
        assertEquals(R.string.onb_skip, s.skip)
        assertEquals(R.string.step_aa_unknown_hint, s.hint)
        assertNull(s.extra)
        assertEquals(R.string.step_aa_unknown_short, s.short)
    }

    @Test
    fun serverStepIsManualWithoutExtra() {
        // службы спецвозможностей нет: выполненность шага - ручная отметка «Сделал» после запуска или «Проверить подключение»
        val s = Readiness.info(StepId.AUTOSTART)
        assertEquals(R.string.onb_skip, s.skip)
        assertEquals(R.string.step_autostart_primary, s.primary)
        assertNull(s.extra)
    }

    @Test
    fun onlyCarWifiStepHasBodyInsteadOfList() {
        // HOG CarLink: свои экраны с текстом вместо списка - сеть машины, способ подключения, проверка подключения
        val bodyOnly = mapOf(
            StepId.CAR_WIFI to R.string.step_car_wifi_body,
            StepId.CONN to R.string.step_conn_body,
            StepId.TRY to R.string.step_try_body,
        )
        for (s in Readiness.STEPS) {
            if (s.id in bodyOnly) {
                assertNull(s.list)
                assertEquals(bodyOnly[s.id], s.body)
            } else {
                assertNotNull(s.id.key, s.list)
                assertNull(s.id.key, s.body)
            }
        }
    }

    @Test
    fun extraOnlyOnBackgroundStep() {
        assertEquals(listOf(StepId.BACKGROUND), Readiness.STEPS.filter { it.extra != null }.map { it.id })
        // шаги 1 и 5 без подсказки
        assertNull(Readiness.info(StepId.AA_DEV).hint)
        assertNull(Readiness.info(StepId.BACKGROUND).hint)
    }

    @Test
    fun carWifiThenCarPickAreLastAndPostponable() {
        // HOG CarLink: в пути Android Auto после них только «Проверить подключение» (порядок задаёт OnboardingPath)
        val aa = OnboardingPath.AA
        assertEquals(listOf(StepId.CAR_WIFI, StepId.CAR_PICK, StepId.TRY), aa.takeLast(3))
        assertEquals(R.string.onb_later, Readiness.info(StepId.CAR_PICK).skip)
        assertEquals(R.string.onb_later, Readiness.info(StepId.TRY).skip)
        assertEquals(R.string.onb_later, Readiness.info(StepId.CAR_WIFI).skip)
    }
}
