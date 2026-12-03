package com.yegorkapomidorka.headswap

import android.content.Context
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Лог в три места: logcat (тег Headswap; в релизе - только пометки об ошибках), файл headswap-<timestamp>.log в getExternalFilesDir(null)
 * и кольцо последних строк для экрана. Подробности (hexdump) идут только в logcat и файл.
 *
 * HOG CarLink (ревью 2026-12-03, п.87-88): файл пишет одна фоновая нить через буфер, а не каждая нить с flush на
 * каждую строку под общим замком (60-120 записей в секунду при движении пальца по карте, 12 МБ в день). Буфер
 * сбрасывается не реже [FLUSH_MS] и сразу - при падении ([flushNow]). Файл режется на [MAX_FILE_BYTES], все логи
 * вместе - не больше [MAX_TOTAL_BYTES].
 */
object AppLog {
    const val TAG = "HOGCarLink"

    /** HOG CarLink: имя файлов лога и архивов (раньше headswap-; старые файлы LogShare тоже подбирает). */
    const val LOG_PREFIX = "hogcarlink-"
    private const val RING = 200

    private val ring = ArrayDeque<String>()
    private val tsFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var dir: File? = null
    @Volatile var file: File? = null
        private set

    /** Очередь писателя: строки готовые к записи, или [Flush] - отметка «сбросить и сообщить». */
    private val queue = LinkedBlockingQueue<Any>(QUEUE_MAX)
    private class Flush(val done: CountDownLatch)
    @Volatile private var dropped = 0L
    private var writer: Thread? = null

    @Synchronized
    fun init(ctx: Context) {
        if (writer != null) return
        val d = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        d.mkdirs()
        dir = d
        val f = newFile(d)
        file = f
        writer = Thread({ writeLoop(f) }, "log-writer").apply { isDaemon = true; start() }
        i("лог: ${f.absolutePath}")
        CrashLog.install(ctx)
        prune(d, f)
    }

    private fun newFile(d: File): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var f = File(d, "$LOG_PREFIX$stamp.log")
        var n = 2
        while (f.exists() && f.length() >= MAX_FILE_BYTES) f = File(d, "$LOG_PREFIX$stamp-${n++}.log")
        return f
    }

    /**
     * HOG: новый файл на каждый запуск процесса, а удалялись старые только кнопкой в экране разработчика -
     * память телефона росла. В фоне: оставить [KEEP_FILES] новейших и всё моложе [KEEP_DAYS] дней, и не больше
     * [MAX_TOTAL_BYTES] всего (старые первыми).
     */
    private fun prune(dir: File, current: File) = Thread({
        try {
            val all = dir.listFiles { x -> x.name.startsWith(LOG_PREFIX) && x.name.endsWith(".log") && x != current }.orEmpty()
            val byName = all.associateBy { it.name }
            val victims = pruneVictims(all.map { LogFileInfo(it.name, it.lastModified(), it.length()) }, current.length(), System.currentTimeMillis())
            val gone = victims.mapNotNull { byName[it] }.filter { it.delete() }
            if (gone.isNotEmpty()) i("лог: удалено старых файлов ${gone.size}", ui = false)
        } catch (e: Exception) {
            Log.w(TAG, "очистка логов", e)
        }
    }, "log-prune").apply { isDaemon = true }.start()

    /** HOG: файл журнала для решения об удалении (чистая логика, JVM-тест, ревью п.93). */
    data class LogFileInfo(val name: String, val modifiedMs: Long, val bytes: Long)

    /**
     * Какие старые журналы удалить: сверх [KEEP_FILES] новейших (по имени - в нём время) те, что старше [KEEP_DAYS]
     * дней; затем, от новых к старым, всё, что не влезает в [MAX_TOTAL_BYTES] вместе с текущим файлом.
     */
    fun pruneVictims(files: List<LogFileInfo>, currentBytes: Long, nowMs: Long): List<String> {
        val all = files.sortedByDescending { it.name }
        val edge = nowMs - KEEP_DAYS * 86_400_000L
        val gone = all.drop(KEEP_FILES - 1).filter { it.modifiedMs < edge }.map { it.name }.toMutableList()
        var total = currentBytes
        for (f in all) {
            if (f.name in gone) continue
            total += f.bytes
            if (total > MAX_TOTAL_BYTES) gone += f.name
        }
        return gone
    }

    const val KEEP_FILES = 15
    const val KEEP_DAYS = 3
    const val MAX_FILE_BYTES = 5L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 40L * 1024 * 1024
    private const val FLUSH_MS = 500L

    /**
     * HOG: полный текст журнала в logcat - только в отладочной сборке. Logcat читает любой компьютер с отладкой по USB,
     * а в строках бывают сети, места и адреса; в релизе журнал только в файле приложения (ревью 2026-12-03, п.79).
     */
    private val LOGCAT_FULL = BuildConfig.DEBUG
    private const val QUEUE_MAX = 20_000

    /** Строка для всех приёмников (экран тоже, если ui=true). */
    @Synchronized
    fun i(line: String, ui: Boolean = true) {
        if (LOGCAT_FULL) Log.i(TAG, line)
        write(line)
        if (ui) {
            ring.addLast(tsFmt.format(Date()) + " " + line)
            while (ring.size > RING) ring.removeFirst()
        }
    }

    /** Подробности: только logcat и файл. */
    @Synchronized
    fun detail(text: String) {
        if (LOGCAT_FULL) for (l in text.split('\n')) Log.d(TAG, l)
        write(text)
    }

    @Synchronized
    fun e(line: String, t: Throwable? = null) {
        if (LOGCAT_FULL) Log.e(TAG, line, t) else Log.e(TAG, "ошибка, подробности в журнале: ${t?.javaClass?.name ?: "-"}")
        val full = if (t != null) "$line: ${t.javaClass.simpleName}: ${t.message}" else line
        write("ERROR $full")
        ring.addLast(tsFmt.format(Date()) + " ERROR " + full)
        while (ring.size > RING) ring.removeFirst()
    }

    @Synchronized
    fun lastLines(): List<String> = ring.toList()

    /** Очистить строки на экране (файл лога не трогаем). */
    @Synchronized
    fun clearRing() = ring.clear()

    /** Под замком вызывающих: строка со временем в очередь писателя, порядок сохраняется. Очередь полна - строка теряется (счётчик). */
    private fun write(text: String) {
        if (writer == null) return
        if (!queue.offer(tsFmt.format(Date()) + " " + text + "\n")) dropped++
    }

    /**
     * Дописать всё, что в очереди, на диск и дождаться (не дольше [timeoutMs]). Перед падением процесса и перед тем, как
     * читать хвост файла (отчёт, поделиться логом).
     */
    fun flushNow(timeoutMs: Long = 1_000L) {
        if (writer == null || Thread.currentThread() === writer) return
        val done = CountDownLatch(1)
        if (!queue.offer(Flush(done))) return
        try {
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
    }

    private fun writeLoop(first: File) {
        var f = first
        var size = f.length()
        var o: BufferedOutputStream? = open(f)
        var lastFlush = System.currentTimeMillis()
        var droppedLogged = 0L
        while (true) {
            val item = try {
                queue.poll(FLUSH_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                null
            }
            try {
                when (item) {
                    is String -> {
                        val b = item.toByteArray(Charsets.UTF_8)
                        if (size + b.size > MAX_FILE_BYTES && size > 0) {
                            // файл полон: закрыть и продолжить в новом (тот же префикс - LogShare и отчёты его найдут)
                            o?.flush()
                            o?.close()
                            val d = dir ?: f.parentFile
                            f = newFile(d)
                            file = f
                            size = 0
                            o = open(f)
                            d?.let { prune(it, f) }
                        }
                        o?.write(b)
                        size += b.size
                    }
                    is Flush -> {
                        o?.flush()
                        lastFlush = System.currentTimeMillis()
                        item.done.countDown()
                    }
                }
                val now = System.currentTimeMillis()
                if (item == null || now - lastFlush >= FLUSH_MS) {
                    if (dropped != droppedLogged) {
                        droppedLogged = dropped
                        val line = "${tsFmt.format(Date())} лог: очередь была полна, строк потеряно всего $dropped\n".toByteArray(Charsets.UTF_8)
                        o?.write(line)
                        size += line.size
                    }
                    o?.flush()
                    lastFlush = now
                }
            } catch (e: Exception) {
                Log.w(TAG, "запись лога", e)
            }
        }
    }

    private fun open(f: File): BufferedOutputStream? = try {
        BufferedOutputStream(FileOutputStream(f, true), 64 * 1024)
    } catch (e: Exception) {
        Log.e(TAG, "не открыть файл лога $f", e)
        null
    }

    /** Лог одного сообщения: заголовок + hexdump первых 256 байт inner и декодированный protobuf. */
    fun msg(dir: String, chan: Int, outerLen: Int, type: Int, len: Int, decoded: String?, inner: ByteArray, ui: Boolean = true, note: String = "") {
        val head = "$dir ${Ch.name(chan)} ${Msg.hex(type)} ${Msg.name(type)} len=$len" +
            (if (decoded != null) " $decoded" else "") + note
        i(head, ui)
        // HOG: «тихие» (движение пальца, скорость, GPS - десятки в секунду) без hexdump: его сборка и запись шли
        // на нити чтения ГУ под общим замком лога, до обработки касания
        if (ui) detail("    outer: chan=$chan len=$outerLen\n" + Hex.dump(inner, 256).prependIndent("    "))
    }
}
