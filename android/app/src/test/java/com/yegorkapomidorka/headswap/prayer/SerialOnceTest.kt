package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class SerialOnceTest {
    /** Исполнитель, который копит задачи и выполняет их по команде. */
    private class Manual : Executor {
        val tasks = ArrayList<Runnable>()
        override fun execute(command: Runnable) { tasks += command }
        fun runAll() { while (tasks.isNotEmpty()) tasks.removeAt(0).run() }
    }

    @Test
    fun sameKeyIsNotQueuedTwice() {
        val ex = Manual()
        val q = SerialOnce(ex)
        val ran = ArrayList<String>()
        assertTrue(q.submit("v:318") { ran += "318" })
        // пять нажатий «تشغيل» на той же странице - одна сборка
        repeat(4) { assertFalse(q.submit("v:318") { ran += "318" }) }
        assertTrue(q.submit("v:319") { ran += "319" })
        assertEquals(2, ex.tasks.size)
        ex.runAll()
        assertEquals(listOf("318", "319"), ran)
    }

    @Test
    fun keyIsFreeAgainAfterTheTaskEvenIfItFails() {
        val ex = Manual()
        val q = SerialOnce(ex)
        q.submit("v:1") { throw IllegalStateException("сеть") }
        assertTrue(q.isPending("v:1"))
        try { ex.runAll() } catch (_: IllegalStateException) { }
        assertFalse(q.isPending("v:1"))
        assertTrue(q.submit("v:1") { })
    }

    @Test
    fun rejectedTaskDoesNotLeaveTheKeyStuck() {
        val q = SerialOnce { throw java.util.concurrent.RejectedExecutionException() }
        try { q.submit("v:2") { } } catch (_: java.util.concurrent.RejectedExecutionException) { }
        assertFalse(q.isPending("v:2"))
    }
}
