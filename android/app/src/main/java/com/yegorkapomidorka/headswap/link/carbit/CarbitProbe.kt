package com.yegorkapomidorka.headswap.link.carbit

import android.os.ParcelFileDescriptor
import com.yegorkapomidorka.headswap.AppLog
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * HOG CarLink: диагностика ГУ Carbit / EasyConnection (USB-аксессуар manufacturer="Carbit", Bestune).
 *
 * Такое ГУ после AOA говорит по протоколу ADB: оно хост, телефон - устройство (у Carbit это libjadbd внутри приложения).
 * Проба отвечает на CNXN, принимает каждый OPEN (OKAY), подтверждает каждый WRTE и пишет в AppLog: версию и баннер
 * CNXN, имена потоков (tcp:10922 и т.п.) и начало первых пакетов в каждом потоке. Сама ничего не шлёт в потоки -
 * только узнаём, чего ГУ ждёт (TLS 0x107c0? JSON CLIENT_INFO?), прежде чем писать настоящую поддержку.
 */
class CarbitProbe(private val pfd: ParcelFileDescriptor, private val label: String) {

    @Volatile private var stop = false

    fun cancel() {
        stop = true
        try { pfd.close() } catch (_: IOException) {}
    }

    /** Блокирует до разрыва, [cancel] или [MAX_MS]. Звать не с главной нити. */
    fun run() {
        AppLog.i("carbit: проба ADB начата ($label)")
        val input = FileInputStream(pfd.fileDescriptor)
        val out = FileOutputStream(pfd.fileDescriptor)
        val parser = AdbParser()
        val buf = ByteArray(16384)
        val started = System.currentTimeMillis()
        val streams = HashMap<Int, StreamLog>()
        var nextLocal = 1
        var packets = 0
        try {
            while (!stop && System.currentTimeMillis() - started < MAX_MS) {
                val n = input.read(buf)
                if (n < 0) { AppLog.i("carbit: конец потока"); break }
                if (n == 0) continue
                for (m in parser.feed(buf, 0, n)) {
                    packets++
                    when (m.cmd) {
                        A_CNXN -> {
                            AppLog.i("carbit: CNXN version=0x${m.arg0.toString(16)} maxdata=${m.arg1} " +
                                "banner=\"${printable(m.payload, 300)}\"")
                            val reply = BANNER.toByteArray(Charsets.US_ASCII) + 0
                            write(out, AdbMsg(A_CNXN, m.arg0, minOf(m.arg1, MAX_PAYLOAD), reply))
                        }
                        A_OPEN -> {
                            val local = nextLocal++
                            val name = printable(m.payload, 120)
                            streams[local] = StreamLog(name)
                            AppLog.i("carbit: OPEN \"$name\" remote=${m.arg0} -> local=$local")
                            write(out, AdbMsg(A_OKAY, local, m.arg0, ByteArray(0)))
                        }
                        A_WRTE -> {
                            val s = streams[m.arg1]
                            if (s != null && s.logged < LOG_PER_STREAM) {
                                s.logged++
                                AppLog.i("carbit: WRTE ${s.name} #${s.logged} len=${m.payload.size} " +
                                    "hex=${hex(m.payload, 64)} txt=\"${printable(m.payload, 400)}\"")
                            }
                            s?.let { it.bytes += m.payload.size }
                            write(out, AdbMsg(A_OKAY, m.arg1, m.arg0, ByteArray(0)))
                        }
                        A_OKAY -> {}
                        A_CLSE -> {
                            val s = streams.remove(m.arg1)
                            AppLog.i("carbit: CLSE ${s?.name ?: "local=${m.arg1}"} bytes=${s?.bytes ?: 0}")
                            if (m.arg1 != 0) write(out, AdbMsg(A_CLSE, m.arg1, m.arg0, ByteArray(0)))
                        }
                        else -> AppLog.i("carbit: команда 0x${m.cmd.toString(16)} arg0=${m.arg0} arg1=${m.arg1} len=${m.payload.size}")
                    }
                }
                parser.desync?.let { AppLog.i("carbit: $it; сырые байты: ${hex(buf.copyOf(n), 48)}"); parser.desync = null }
            }
        } catch (e: IOException) {
            if (!stop) AppLog.i("carbit: обрыв: ${e.message}")
        } finally {
            val open = streams.values.joinToString { "${it.name}:${it.bytes}" }
            AppLog.i("carbit: проба окончена, пакетов=$packets, за ${(System.currentTimeMillis() - started) / 1000} с" +
                if (open.isNotEmpty()) ", открытые потоки: $open" else "")
            try { pfd.close() } catch (_: IOException) {}
        }
    }

    private class StreamLog(val name: String) {
        var logged = 0
        var bytes = 0L
    }

    private fun write(out: FileOutputStream, m: AdbMsg) {
        out.write(m.header())
        if (m.payload.isNotEmpty()) out.write(m.payload)
        out.flush()
    }

    companion object {
        const val MANUFACTURER = "Carbit"
        const val MAX_MS = 120_000L
        const val MAX_PAYLOAD = 256 * 1024
        const val LOG_PER_STREAM = 6

        /** Баннер как у libjadbd: если ГУ проверяет, что на том конце EasyConnection, так мы это увидим не сразу. */
        const val BANNER = "device::ro.product.name=jadbd"

        const val A_SYNC = 0x434e5953
        const val A_CNXN = 0x4e584e43
        const val A_OPEN = 0x4e45504f
        const val A_OKAY = 0x59414b4f
        const val A_CLSE = 0x45534c43
        const val A_WRTE = 0x45545257
        const val A_AUTH = 0x48545541

        fun isCarbit(manufacturer: String?) = manufacturer == MANUFACTURER

        fun hex(b: ByteArray, max: Int): String =
            b.take(max).joinToString("") { "%02x".format(it) } + if (b.size > max) "…" else ""

        fun printable(b: ByteArray, max: Int): String {
            val sb = StringBuilder()
            for (x in b.take(max)) {
                val c = x.toInt() and 0xff
                sb.append(if (c in 0x20..0x7e) c.toChar() else '.')
            }
            if (b.size > max) sb.append('…')
            return sb.toString()
        }
    }
}

/** Сообщение ADB: 24 байта заголовка LE (cmd, arg0, arg1, len, crc, magic = cmd xor 0xffffffff) и тело. */
class AdbMsg(val cmd: Int, val arg0: Int, val arg1: Int, val payload: ByteArray) {
    fun header(): ByteArray = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(cmd).putInt(arg0).putInt(arg1).putInt(payload.size).putInt(checksum(payload)).putInt(cmd.inv())
        .array()

    companion object {
        fun checksum(b: ByteArray): Int = b.fold(0) { acc, x -> acc + (x.toInt() and 0xff) }
    }
}

/** Склейка сообщений ADB из кусков USB-чтения (заголовок и тело приходят отдельными передачами). Чистая, под тестом. */
class AdbParser {
    private var acc = ByteArray(0)

    /** Описание последней рассинхронизации (неверный magic): буфер сброшен. */
    var desync: String? = null

    fun feed(b: ByteArray, off: Int, len: Int): List<AdbMsg> {
        acc += b.copyOfRange(off, off + len)
        val out = ArrayList<AdbMsg>()
        while (acc.size >= 24) {
            val h = ByteBuffer.wrap(acc, 0, 24).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = h.int; val a0 = h.int; val a1 = h.int; val n = h.int; h.int; val magic = h.int
            if (magic != cmd.inv() || n < 0 || n > CarbitProbe.MAX_PAYLOAD * 4) {
                desync = "рассинхрон ADB: cmd=0x${cmd.toString(16)} len=$n"
                acc = ByteArray(0)
                break
            }
            if (acc.size < 24 + n) break
            out += AdbMsg(cmd, a0, a1, acc.copyOfRange(24, 24 + n))
            acc = acc.copyOfRange(24 + n, acc.size)
        }
        return out
    }
}
