package com.yegorkapomidorka.headswap.prayer

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * HOG: очередь задач по ключу - задача с ключом, который уже ждёт или выполняется, не ставится второй раз.
 * Порядок и «по одной» задаёт [executor] (для сборки страниц - однопоточный). Чистая, без Android.
 */
class SerialOnce(private val executor: Executor) {
    private val pending = ConcurrentHashMap.newKeySet<String>()

    /** true - задача поставлена; false - с этим ключом уже стоит. Ошибка задачи ключ освобождает. */
    fun submit(key: String, task: () -> Unit): Boolean {
        if (!pending.add(key)) return false
        try {
            executor.execute {
                try { task() } finally { pending.remove(key) }
            }
        } catch (e: RuntimeException) {
            pending.remove(key)    // исполнитель отказал (остановлен) - ключ не должен застрять
            throw e
        }
        return true
    }

    fun isPending(key: String): Boolean = key in pending
}
