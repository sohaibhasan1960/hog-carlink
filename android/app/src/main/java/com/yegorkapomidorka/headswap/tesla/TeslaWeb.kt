package com.yegorkapomidorka.headswap.tesla

import android.content.Context
import androidx.core.content.edit
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.prayer.HifzPrefs
import com.yegorkapomidorka.headswap.prayer.PrayerIndicatorText
import com.yegorkapomidorka.headswap.prayer.PrayerPlayer
import com.yegorkapomidorka.headswap.prayer.QuranPrefs
import com.yegorkapomidorka.headswap.quran.MadaniData
import com.yegorkapomidorka.headswap.quran.MadaniLayout
import com.yegorkapomidorka.headswap.quran.MushafActivity
import com.yegorkapomidorka.headswap.quran.Quran
import com.yegorkapomidorka.headswap.quran.QuranPages
import org.json.JSONArray
import org.json.JSONObject
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * HOG CarLink: «شاشة تسلا» - у Tesla нет CarLife / Android Auto, зато есть браузер. Телефон раздаёт точку доступа,
 * Tesla к ней подключается и открывает http://<адрес телефона>:[PORT]/ - страницу с мусхафом за чтецом, кнопками
 * плана заучивания и индикатором намаза (assets/tesla/index.html). Звук - с телефона по Bluetooth, как обычно.
 *
 * Свой маленький HTTP-сервер без зависимостей: GET /, /font.ttf, /state, /page?n=, /cmd?a=. Слушает только адрес
 * точки доступа телефона; каждый путь - с ключом ?k= и с Host = адрес телефона ([TeslaGate], ADR 0069).
 */
@android.annotation.SuppressLint("StaticFieldLeak") // держит только applicationContext
object TeslaWeb {
    const val PORT = 8686

    /** Сервер на адресе точки доступа; null - точки доступа нет (или страница выключена). */
    @Volatile private var server: ServerSocket? = null
    @Volatile private var boundIp: String? = null
    @Volatile private var active = false
    @android.annotation.SuppressLint("StaticFieldLeak") // только applicationContext, не Activity
    @Volatile private var appCtx: Context? = null
    private var watcher: Thread? = null

    /** Новый адрес точки доступа (или null - её нет): сервис обновляет уведомление. */
    @Volatile var onAddress: ((String?) -> Unit)? = null

    /**
     * Запросы - на двух своих нитях низкого приоритета, очередь на 8; лишние соединения закрываются сразу
     * (11 R2: медленные или многочисленные клиенты не держат нити и дескрипторы процесса, где живёт мост AA).
     */
    private val pool = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(8)) { r ->
        Thread(r, "tesla-web").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY }
    }
    /** Сторож общего срока запроса: закрывает сокет, даже если клиент шлёт по байту реже таймаута чтения. */
    private val watchdog = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "tesla-deadline").also { it.isDaemon = true } }
        .apply { removeOnCancelPolicy = true }

    /** Общий срок одного запроса (чтение заголовков и ответ), мс; тест ставит короче. */
    @Volatile internal var requestDeadlineMs = 15_000L
    /** Как часто проверять адрес точки доступа: она часто поднимается после включения страницы. */
    private const val WATCH_MS = 3_000L

    /** Страница включена и сервис держит её (сокет может ждать точку доступа). */
    val running: Boolean get() = active

    @Synchronized
    fun start(ctx: Context) {
        if (active) return
        val app = ctx.applicationContext
        appCtx = app
        active = true
        watcher = Thread({
            while (active) {
                val ip = hotspotAddresses(app).firstOrNull()
                if (ip != boundIp) rebind(app, ip)
                try { Thread.sleep(WATCH_MS) } catch (_: InterruptedException) { break }
            }
        }, "tesla-net").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        active = false
        watcher?.interrupt()
        watcher = null
        try { server?.close() } catch (_: Exception) { }
        server = null
        boundIp = null
    }

    /** Перепривязать сервер к адресу точки доступа [ip]; null - закрыть до её появления. */
    @Synchronized
    private fun rebind(app: Context, ip: String?) {
        if (!active) return
        try { server?.close() } catch (_: Exception) { }
        server = null
        boundIp = null
        if (ip == null) {
            AppLog.i("Tesla: точки доступа нет, страница ждёт", false)
            onAddress?.invoke(null)
            return
        }
        val s = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(ip), PORT))
            }
        } catch (e: Exception) {
            AppLog.e("Tesla: порт $PORT не открылся", e)
            return
        }
        server = s
        boundIp = ip
        Thread({ acceptLoop(app, s) }, "tesla-accept").apply { isDaemon = true }.start()
        // адрес без ключа: ключ - только на экране приложения (11 R5)
        AppLog.i("Tesla: страница работает на точке доступа: http://$ip:$PORT/", true)
        onAddress?.invoke(ip)
    }

    private fun acceptLoop(app: Context, s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (_: Exception) { break }
            // адрес точки доступа проверяем на каждом соединении: она могла смениться или пропасть
            val local = c.localAddress?.hostAddress
            val a = c.inetAddress
            if (!TeslaGate.acceptsLocal(local, hotspotAddresses(app)) ||
                !(a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress)) {
                try { c.close() } catch (_: Exception) { }
                continue
            }
            try {
                pool.execute { serve(app, c) }
            } catch (_: RejectedExecutionException) {
                try { c.close() } catch (_: Exception) { }
            }
        }
    }

    /** IPv4 точки доступа телефона (без неё - пусто): только по ним страница и доступна. */
    fun addresses(): List<String> = appCtx?.let { hotspotAddresses(it) } ?: hotspotAddresses(null)

    private fun hotspotAddresses(ctx: Context?): List<String> = try {
        val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { it.isUp && !it.isLoopback }
            .map { i -> i.name to i.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } }
        TeslaGate.hotspotAddresses(ifaces, ctx?.let(::staIfaces))
    } catch (_: Exception) {
        emptyList()
    }

    /** Интерфейсы сетей Wi-Fi, где телефон клиент (как в HotspotDetect): точка доступа среди них не бывает. */
    @Suppress("DEPRECATION")
    private fun staIfaces(ctx: Context): Set<String>? = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks
            .filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
            .mapNotNull { cm.getLinkProperties(it)?.interfaceName }
            .toSet()
    } catch (_: Throwable) {
        null
    }

    fun url(ctx: Context, ip: String) = "http://$ip:$PORT/?k=${key(ctx)}"

    /**
     * Ключ: случайный (SecureRandom, 16 знаков), один на телефон; нужен на каждый путь страницы. Ключ версий до
     * [KEY_VERSION] стоял в уведомлении и в логе: при первом обращении после обновления он заменяется новым
     * (один раз), старый больше не открывает страницу; новый виден только в приложении (обзор G9 F2, ADR 0069).
     */
    @Synchronized
    fun key(ctx: Context): String {
        val sp = ctx.getSharedPreferences("tesla", Context.MODE_PRIVATE)
        val current = sp.getString("key", null)
        if (!TeslaGate.keyNeedsRotation(current, sp.getInt("key_v", 0), KEY_LEN, KEY_VERSION)) return current!!
        val rnd = java.security.SecureRandom()
        val abc = "abcdefghjkmnpqrstuvwxyz23456789"
        val k = (1..KEY_LEN).map { abc[rnd.nextInt(abc.length)] }.joinToString("")
        sp.edit { putString("key", k); putInt("key_v", KEY_VERSION) }
        if (current != null) AppLog.i("Tesla: ключ страницы заменён (прежний мог остаться в уведомлении старой версии)")
        return k
    }

    /** 11 R5 (д): «Новый ключ» - старый адрес перестаёт открывать страницу. */
    @Synchronized
    fun newKey(ctx: Context): String {
        ctx.getSharedPreferences("tesla", Context.MODE_PRIVATE).edit { remove("key") }
        AppLog.i("Tesla: ключ страницы заменён кнопкой «Новый ключ»")
        return key(ctx)
    }

    /** 2 - ключ больше не показывается в уведомлении и логе. */
    private const val KEY_VERSION = 2

    private const val KEY_LEN = 16
    private const val MAX_LINE = 8 * 1024
    private const val MAX_HEADERS = 64

    var enabled: (Context) -> Boolean = { it.getSharedPreferences("tesla", Context.MODE_PRIVATE).getBoolean("on", false) }

    fun setEnabled(ctx: Context, on: Boolean) =
        ctx.getSharedPreferences("tesla", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()

    // ---------------- HTTP ----------------

    /** Строка запроса и Host. */
    internal class Request(val target: String, val host: String?)

    /** Заголовки запроса; null - обрыв, слишком длинная строка или срок вышел. */
    internal fun readRequest(inp: java.io.InputStream): Request? {
        val line = readLine(inp) ?: return null
        var host: String? = null
        for (i in 0 until MAX_HEADERS) {
            val h = readLine(inp) ?: return null
            if (h.isEmpty()) break
            if (h.regionMatches(0, "Host:", 0, 5, ignoreCase = true)) host = h.substring(5).trim()
        }
        return Request(line.split(' ').getOrNull(1) ?: "/", host)
    }

    /**
     * Прочитать запрос с общим сроком [requestDeadlineMs]: сторож закрывает сокет, когда срок вышел, и чтение
     * обрывается. [handle] отвечает в пределах того же срока.
     */
    internal fun <T> withDeadline(sock: Socket, block: () -> T): T? {
        val guard = watchdog.schedule({ try { sock.close() } catch (_: Exception) { } }, requestDeadlineMs, TimeUnit.MILLISECONDS)
        return try {
            block()
        } catch (_: Exception) {
            null
        } finally {
            guard.cancel(false)
        }
    }

    private fun serve(ctx: Context, c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 10_000
                withDeadline(sock) {
                    val inp = java.io.BufferedInputStream(sock.getInputStream())
                    val req = readRequest(inp) ?: return@withDeadline
                    handle(ctx, sock, req)
                }
            } catch (_: Throwable) {
                // и OutOfMemoryError: сломанный запрос не должен ронять приложение (и Android Auto вместе с ним)
            }
        }
    }

    private fun handle(ctx: Context, sock: Socket, req: Request) {
        val target = req.target
        val path = target.substringBefore('?')
        val q = target.substringAfter('?', "").split('&').filter { it.contains('=') }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val out = sock.getOutputStream()
        val local = sock.localAddress?.hostAddress.orEmpty()
        val mushaf = QuranPrefs(ctx).mushafDriving
        when (TeslaGate.route(path, req.host, q["k"], key(ctx), local, PORT, mushaf)) {
            TeslaGate.Route.INDEX -> send(out, "text/html; charset=utf-8", ctx.assets.open("tesla/index.html").use { it.readBytes() })
            TeslaGate.Route.FONT -> send(out, "font/ttf", fontBytes(ctx), cache = true)
            TeslaGate.Route.STATE -> send(out, "application/json", state(ctx, mushaf).toString().toByteArray())
            TeslaGate.Route.PAGE -> {
                val n = q["n"]?.toIntOrNull()?.coerceIn(1, QuranPages.PAGES) ?: 1
                send(out, "application/json", page(ctx, n, q["r"] == "1").toString().toByteArray(), cache = true)
            }
            TeslaGate.Route.PAGE_HIDDEN ->
                send(out, "application/json", JSONObject().put("hidden", true).toString().toByteArray(), status = "403 Forbidden")
            TeslaGate.Route.CMD -> {
                val ok = command(ctx, q["a"].orEmpty(), q["p"]?.toIntOrNull())
                send(out, "application/json", JSONObject().put("ok", ok).toString().toByteArray(), status = if (ok) "200 OK" else "400 Bad Request")
            }
            TeslaGate.Route.FORBIDDEN -> send(out, "text/plain; charset=utf-8", ctx.getString(R.string.tesla_forbidden).toByteArray(), status = "403 Forbidden")
            TeslaGate.Route.NOT_FOUND -> send(out, "text/plain", "not found".toByteArray(), status = "404 Not Found")
        }
    }

    /** Строка запроса до перевода строки, не длиннее [MAX_LINE] байт; длиннее или обрыв - null (соединение бросаем). */
    internal fun readLine(inp: java.io.InputStream): String? {
        val buf = java.io.ByteArrayOutputStream()
        while (true) {
            val b = inp.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (b == 10) break
            if (buf.size() >= MAX_LINE) return null
            buf.write(b)
        }
        return buf.toString("UTF-8").trimEnd(Char(13))
    }

    /** Шрифт KFGQPC из res/font как есть (лицензия запрещает менять файл); font - тот же raw-файл. */
    @android.annotation.SuppressLint("ResourceType")
    private fun fontBytes(ctx: Context): ByteArray = ctx.resources.openRawResource(R.font.uthmanic_hafs).use { it.readBytes() }

    private fun send(out: OutputStream, type: String, body: ByteArray, status: String = "200 OK", cache: Boolean = false) {
        val head = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            (if (cache) "Cache-Control: max-age=86400\r\n" else "Cache-Control: no-store\r\n") +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(body)
        out.flush()
    }

    // ---------------- данные ----------------

    private fun state(ctx: Context, mushaf: Boolean): JSONObject {
        val now = PrayerPlayer.hifzNowPage
        val o = JSONObject()
            // «Мусхаф на ходу» выключен: страница показывает только индикатор и кнопки звука (ADR 0069)
            .put("mushaf", mushaf)
            .put("playing", PrayerPlayer.quranActive && now > 0 && !PrayerPlayer.quranPausedNow)
            .put("active", PrayerPlayer.quranActive && now > 0)
            .put("page", if (now > 0) now else HifzPrefs(ctx).page)
            .put("lit", if (now > 0) MushafActivity.litCode(PrayerPlayer.hifzNowAyah, PrayerPlayer.hifzNowNext) else 0)
            .put("speed", Quran.speedLabel(QuranPrefs(ctx).speed))
            .put("labels", JSONObject()
                .put("prev", ctx.getString(R.string.mf_prev)).put("next", ctx.getString(R.string.mf_next))
                .put("play", ctx.getString(R.string.mf_play)).put("pause", ctx.getString(R.string.mf_pause))
                .put("passenger", ctx.getString(R.string.tesla_passenger))
                .put("firstUse", ctx.getString(R.string.tesla_first_use))
                .put("firstUseOk", ctx.getString(R.string.tesla_first_use_ok))
                .put("hidden", ctx.getString(R.string.tesla_mushaf_off)))
        PrayerIndicatorText.now(ctx)?.let { p ->
            o.put("prayer", JSONObject().put("phase", p.state.phase.name).put("title", p.title).put("tip", p.tip)
                .put("name", p.name).put("remainMs", p.state.remainMs).put("spanMs", p.state.spanMs)
                .put("left", ctx.getString(R.string.pr_ind_left)))
        }
        return o
    }

    private fun page(ctx: Context, n: Int, reversed: Boolean): JSONObject {
        val p = MadaniData.load(ctx).page(n, reversed) ?: return JSONObject().put("page", n).put("lines", JSONArray())
        val lines = JSONArray()
        for (l in p.lines) lines.put(when (l) {
            is MadaniLayout.Words -> JSONObject().put("n", l.number).put("t", "w").put("c", l.centred)
                .put("w", JSONArray().apply { l.tokens.forEach { put(JSONArray().put(it.text).put(it.code).put(it.isMark)) } })
            is MadaniLayout.Banner -> JSONObject().put("n", l.number).put("t", "b").put("s", l.surah).put("name", "سُورَةُ " + Quran.name(l.surah))
            is MadaniLayout.Basmala -> JSONObject().put("n", l.number).put("t", "m").put("s", l.surah)
        })
        return JSONObject().put("page", n).put("count", p.lineCount).put("lines", lines)
    }

    /** Кнопки страницы: play (с [page]), pause, resume, speed. */
    private fun command(ctx: Context, a: String, page: Int?): Boolean {
        when (a) {
            "play" -> {
                val p = (page ?: HifzPrefs(ctx).page).coerceIn(1, QuranPages.PAGES)
                HifzPrefs(ctx).page = p
                PrayerPlayer.hifz(ctx, p)
            }
            "pause" -> PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_PAUSE)
            "resume" -> PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_RESUME)
            "speed" -> {
                val q = QuranPrefs(ctx)
                q.speed = Quran.nextSpeed(q.speed)
                if (PrayerPlayer.quranActive) PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_SPEED_SET)
            }
            else -> return false
        }
        return true
    }
}
