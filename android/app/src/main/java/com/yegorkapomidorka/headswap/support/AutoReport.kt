package com.yegorkapomidorka.headswap.support

import android.app.AlertDialog
import android.app.Activity
import android.content.Context
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.ui.LogShare
import java.io.File
import java.io.RandomAccessFile

/**
 * HOG CarLink: автоматический отчёт о падении во «входящие» поддержки владельца (SupportCloud.send).
 * CrashLog помечает падение ([markPending]); на следующем запуске MainActivity один раз спрашивает согласие
 * (в отчёте журнал: имя сети машины, адрес Bluetooth, модель телефона), дальше отчёт уходит сам или не уходит.
 * Один отчёт на падение, не больше [DAY_LIMIT] в сутки.
 */
object AutoReport {
    private const val PREFS = "auto_report"
    private const val K_CONSENT = "consent"        // ask / yes / no
    private const val K_PENDING = "pending"        // причина падения, ещё не отправленного
    private const val K_LOG = "pending_log"        // журнал, в котором случилось падение
    private const val K_SENT_DAY = "sent_day"
    private const val K_SENT_COUNT = "sent_count"
    const val DAY_LIMIT = 3
    private const val LOG_TAIL = 60_000
    private const val MS_DAY = 86_400_000L

    enum class Consent { ASK, YES, NO }

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun consent(ctx: Context): Consent = when (sp(ctx).getString(K_CONSENT, null)) {
        "yes" -> Consent.YES
        "no" -> Consent.NO
        else -> Consent.ASK
    }

    fun setConsent(ctx: Context, yes: Boolean) {
        sp(ctx).edit().putString(K_CONSENT, if (yes) "yes" else "no").apply()
        if (!yes) sp(ctx).edit().remove(K_PENDING).remove(K_LOG).apply()
        sp(ctx).edit().remove(K_FIRST_NOTICE).apply()      // ответили на вопрос: «ушло без вопроса» уже не про это
    }

    /** Падение для отчёта. commit(): после необработанного исключения процесс сейчас умрёт. */
    fun markPending(ctx: Context, reason: String, log: File?) {
        try {
            val p = sp(ctx)
            if (p.getString(K_CONSENT, null) == "no") return
            val prev = p.getString(K_PENDING, null)
            val all = if (prev.isNullOrBlank()) reason else "$prev\n$reason"
            p.edit().putString(K_PENDING, all.takeLast(4000)).putString(K_LOG, log?.absolutePath).commit()
        } catch (_: Throwable) {
        }
    }

    fun pending(ctx: Context): String? = sp(ctx).getString(K_PENDING, null)?.takeIf { it.isNotBlank() }

    // ---------------- HOG: неудачная связь с новой машиной ----------------

    private const val K_CARS_OK = "cars_ok"            // ГУ, с которыми уже было видео: о них не сообщаем
    private const val K_CARS_SENT = "cars_reported"    // "ключ|версия": об этой ГУ в этой версии уже сообщили
    private const val MAX_KEYS = 30

    /** С этой ГУ дошло до видео: её неудачные попытки больше не отчёт о «новой машине». */
    fun markCarOk(ctx: Context, key: String) {
        val p = sp(ctx)
        val set = p.getStringSet(K_CARS_OK, emptySet())!!
        if (key in set) return
        p.edit().putStringSet(K_CARS_OK, capped(set + key)).apply()
    }

    /**
     * Связь с ГУ не дошла до видео (или ГУ не CarLife, как Carbit): отчёт с журналом владельцу - один раз на ГУ и версию
     * приложения, только если с этой ГУ видео ещё не было. Согласие есть - уходит сразу (нет сети - при следующем
     * открытии приложения), согласия ещё не спрашивали - спросит MainActivity при открытии.
     */
    fun linkFailed(ctx: Context, key: String, reason: String) {
        val p = sp(ctx)
        if (consent(ctx) == Consent.NO) return
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
        val tag = "$key|$ver"
        val sent = p.getStringSet(K_CARS_SENT, emptySet())!!
        if (!shouldReportLink(key, tag, p.getStringSet(K_CARS_OK, emptySet())!!, sent)) return
        p.edit().putStringSet(K_CARS_SENT, capped(sent + tag)).apply()
        // HOG: без согласия уходит только этот отчёт: если до него копилось неотправленное (падения), ждём вопроса
        val hadPending = pending(ctx) != null
        markPending(ctx, "LINK-FAIL $reason", AppLog.file)
        AppLog.i("автоотчёт: связь с новой ГУ не удалась ($reason)", true)
        // HOG: ревью п.100 - первый такой отчёт уходит сам, даже если согласия ещё не спрашивали: новая машина обычно
        // у человека, который приложение больше не откроет; следующие - как раньше, после вопроса
        val first = !p.getBoolean(K_FIRST_AUTO, false)
        if (sendWithoutAsking(consent(ctx), firstUsed = !first, hadPending)) {
            if (consent(ctx) == Consent.ASK) {
                p.edit().putBoolean(K_FIRST_AUTO, true).putBoolean(K_FIRST_NOTICE, true).apply()
                AppLog.i("автоотчёт: первый отчёт о новой ГУ отправляю без вопроса", true)
            }
            sendInBackground(ctx.applicationContext)
        }
    }

    private const val K_FIRST_AUTO = "first_auto_sent"
    private const val K_FIRST_NOTICE = "first_auto_notice"     // показать, что отчёт ушёл без вопроса
    const val NOTIF_FIRST = 7311

    /** Чистая проверка: согласие есть, или его ещё не спрашивали и первый отчёт без вопроса не уходил. */
    fun sendWithoutAsking(c: Consent, firstUsed: Boolean, hadPending: Boolean = false): Boolean =
        c == Consent.YES || (c == Consent.ASK && !firstUsed && !hadPending)

    /** Чистая проверка (под тестом): с ГУ ещё не было видео и в этой версии о ней не сообщали. */
    fun shouldReportLink(key: String, tag: String, ok: Set<String>, sent: Set<String>): Boolean = key !in ok && tag !in sent

    private val ACC = Regex("""manufacturer="([^"]*)" model="([^"]*)"""")

    /** Ключ ГУ: для USB - производитель/модель аксессуара (без серийника), иначе вид транспорта. Чистая, под тестом. */
    fun carKey(label: String, kind: String): String =
        ACC.find(label)?.let { "usb:${it.groupValues[1]}/${it.groupValues[2]}" } ?: kind

    private fun capped(s: Set<String>): Set<String> = if (s.size <= MAX_KEYS) s else s.toList().takeLast(MAX_KEYS).toSet()

    /** Лимит в сутки: day - номер суток, count - сколько уже ушло в эти сутки. */
    fun allowed(day: Long, sentDay: Long, sentCount: Int): Boolean = day != sentDay || sentCount < DAY_LIMIT

    /** Из MainActivity.onResume: спросить один раз или отправить в фоне. */
    fun onAppVisible(act: Activity) {
        val reason = pending(act) ?: return
        when (consent(act)) {
            Consent.NO -> sp(act).edit().remove(K_PENDING).apply()
            Consent.YES -> sendInBackground(act.applicationContext)
            Consent.ASK -> {
                if (asking) return
                asking = true
                AlertDialog.Builder(act)
                    .setTitle(R.string.ar_title)
                    .setMessage(act.getString(R.string.ar_text))
                    .setPositiveButton(R.string.ar_yes) { _, _ -> setConsent(act, true); sendInBackground(act.applicationContext) }
                    .setNegativeButton(R.string.ar_no) { _, _ -> setConsent(act, false) }
                    .setCancelable(false)       // ответ нужен один раз: «назад» не откладывает вопрос до следующего входа
                    .setOnDismissListener { asking = false }
                    .show()
                AppLog.i("автоотчёт: спрашиваю согласие, причина: ${reason.lineSequence().first()}")
            }
        }
    }

    @Volatile private var asking = false
    @Volatile private var sending = false

    private fun sendInBackground(ctx: Context) {
        if (sending) return
        sending = true
        Thread({
            try {
                send(ctx)
            } catch (e: Exception) {
                AppLog.i("автоотчёт не отправлен: ${e.javaClass.simpleName}: ${e.message}", true)
            } finally {
                sending = false
            }
        }, "auto-report").start()
    }

    private fun send(ctx: Context) {
        AppLog.flushNow()      // HOG: хвост лога на диск до чтения (запись через буфер)
        val p = sp(ctx)
        val reason = pending(ctx) ?: return
        val day = System.currentTimeMillis() / MS_DAY
        val sentDay = p.getLong(K_SENT_DAY, -1)
        val count = if (sentDay == day) p.getInt(K_SENT_COUNT, 0) else 0
        if (!allowed(day, sentDay, count)) {
            AppLog.i("автоотчёт: лимит $DAY_LIMIT в сутки, этот не отправляю")
            p.edit().remove(K_PENDING).remove(K_LOG).remove(K_FIRST_NOTICE).apply()
            return
        }
        val ver = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        val log = p.getString(K_LOG, null)?.let { File(it) }?.takeIf { it.isFile }
        // HOG (решение руководителя проекта, 2026-12-03, изменено 2026-12-12 по 07 R5 (б)): отчёт без вопроса -
        // технический счёт без лога и без сводки устройства: модель ГУ, причина, версия. Лог - только после согласия.
        val unasked = p.getBoolean(K_FIRST_NOTICE, false) && consent(ctx) == Consent.ASK
        val hu = AaPrefs(ctx).lastHuLabel
        val out = if (unasked) unaskedReport(hu, reason, ver) else buildString {
            // HOG: причина (текст исключения) тоже через redact - раньше уходила как есть (ревью п.71); сводка
            // устройства тоже через redact (07 R3: серийник USB-аксессуара в строке «аксессуар:»)
            append(redact(LogShare.deviceInfo(ctx))).append("\n\n=== ").append(redact(reason)).append('\n')
            // HOG: конец лога без шума протокола (как в запросе поддержки) - минуты событий, а не секунды пакетов (п.74)
            if (log != null) append("\n=== ").append(log.name).append(" (конец)\n").append(meaningfulTail(log, LOG_TAIL, dropTrip = true))
        }
        SupportCloud(ctx).send(ctx.getString(R.string.ar_name), "", if (unasked) redactStrict(redact(hu)) else redact(hu), ver,
            (if (unasked) redactStrict(redact(reason)) else redact(reason)).take(2000), out)
        p.edit().remove(K_PENDING).remove(K_LOG).putLong(K_SENT_DAY, day).putInt(K_SENT_COUNT, count + 1).apply()
        AppLog.i("автоотчёт отправлен (${out.length} символов${if (unasked) ", без вопроса, минимум" else ""})", true)
        // HOG: отчёт ушёл без вопроса - сказать об этом (и где выключить), один раз
        if (p.getBoolean(K_FIRST_NOTICE, false) && consent(ctx) == Consent.ASK) {
            p.edit().remove(K_FIRST_NOTICE).apply()
            SupportJob.notify(ctx, NOTIF_FIRST, ctx.getString(R.string.ar_first_title), ctx.getString(R.string.ar_first_count_text))
        }
    }

    /**
     * HOG (07 R5 (б)): тело отчёта, ушедшего без вопроса - технический счёт: модель ГУ, версия, причина. Ни сводки
     * устройства (модель телефона, настройки, сети), ни лога. Чистая, под тестом (FirstReportTest).
     */
    fun unaskedReport(huLabel: String, reason: String, ver: String): String =
        "HU: ${redactStrict(redact(huLabel)).ifBlank { "?" }}\nversion: $ver\n=== ${redactStrict(redact(reason)).take(2000)}\n"

    /**
     * HOG (07 R3, 07 R4): текст запроса в поддержку - сводка устройства и конец лога, оба через [redact]. Один источник
     * для отправки и для «Показать, что уйдёт», чтобы они не разошлись. Блокирующе (читает лог), не с главной нити.
     */
    fun requestReport(ctx: Context, log: File?): String =
        redact(LogShare.deviceInfo(ctx)) + (if (log == null) "" else "\n\n=== ${log.name} (конец)\n" + requestTail(log))

    /** Конец лога для запроса в поддержку: как автоотчёт, без строк поездки (09 R1 - на решении владельца, ADR 0040). */
    fun requestTail(log: File): String = meaningfulTail(log, REQUEST_TAIL, dropTrip = true)

    const val REQUEST_TAIL = 95_000

    fun tail(f: File, max: Int): String = RandomAccessFile(f, "r").use { r ->
        val start = maxOf(0L, r.length() - max)
        r.seek(start)
        val b = ByteArray((r.length() - start).toInt())
        r.readFully(b)
        String(b, Charsets.UTF_8)
    }

    /**
     * Конец лога для запроса в поддержку без шума протокола: в сессии с машиной 86 % байт - пакеты AA/CarLife
     * (статус плеера дважды в секунду, hex-дампы), и 80 КБ сырого конца покрывали меньше минуты. Без них то же
     * место - 6-7 минут событий. Читаем последние [scan] байт, выбрасываем шум, оставляем последние [max].
     */
    fun meaningfulTail(f: File, max: Int, scan: Int = 3_000_000, dropTrip: Boolean = false): String {
        // первая строка обрезана посередине, только если файл длиннее окна
        val lines = tail(f, scan).split('\n').drop(if (f.length() > scan) 1 else 0)
            .filterNot { noise(it) || (dropTrip && tripLine(it)) }
        val out = ArrayDeque<String>()
        var size = 0
        for (l in lines.asReversed()) {
            if (size + l.length + 1 > max) break
            out.addFirst(l)
            size += l.length + 1
        }
        return redact(out.joinToString("\n"))
    }

    private val MAC = Regex("""\b([0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2})[:-][0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2}\b""")
    private val PLACE = Regex("""(место[^:\n]*:? )(-?\d+)\.(\d)\d*, (-?\d+)\.(\d)\d*""")
    private val USB_SERIAL = Regex("""(serial=)"[^"]*"""")
    private val TESLA_KEY = Regex("""([?&]k=)[A-Za-z0-9]+""")
    /** Название города после координат в старых строках «намаз: место …» - оставить только код страны. */
    private val PLACE_NAME = Regex("""(место[^:\n]*:? -?\d+\.\d, -?\d+\.\d) [^\n]*?(\b[A-Z]{2}|-)?$""", RegexOption.MULTILINE)
    /** Имя сети машины в старых строках «сеть «…»» (с 2026-12-03 в лог не пишется). */
    private val SSID = Regex("""(сеть «)[^»\n]{1,64}(»)""")
    /**
     * HOG (07 R3 шаг 2): улица манёвра (META манёвр, NAVI_NEXT_TURN_INFO), что звучало (MEDIA_INFO), имя Bluetooth-
     * пары и постоянный cuid ГУ (STATISTIC_INFO). Значение скрыто, имя поля остаётся (контракт формата, ADR 0016).
     */
    // поля: AaMeta (road/song/artist/album), Schemas CarLife (roadName, huBtName, cuid, name/address/passKey/hash/
    // randomizer пары BT, token/cid DEVICE_INFO), AapMessages AA (road name, address назначения, playlist), carapp Trip
    // (cue, «дорога»). Граница - не буква/цифра/_ слева: \b в Java ASCII-шный и не видит «дорога», display_name не трогаем.
    private val QUOTED = Regex(
        """(?<![\p{L}\p{N}_])(road|roadName|song|artist|album|title|name|huBtName|cuid|address|playlist|passKey|hash|randomizer|token|cid|cue|дорога)="[^"]*"""")
    private val CUID_BARE = Regex("""\b(cuid=)(?!")\S+""")
    /** `btName=<как есть> btMAC=` в строке FEATURE_CONFIG: имя без кавычек, может быть с пробелами. null оставляем. */
    private val BT_NAME = Regex("""\b(btName=)(.*?)( btMAC=)""")
    /** Вызов и ответ авторизации CarLife: значение скрыто, признак "2.0;" (маркер auth_v2 в logdiag_rules) остаётся. */
    private val AUTH_HEX = Regex("""(randomValue=(?:"[^"]*"|\S+)) hex=[0-9A-Fa-f]{2}(?: [0-9A-Fa-f]{2})*(?: \.\.\.\(\+\d+\))?""")
    private val AUTH_RANDOM_Q = Regex("""(randomValue=")(2\.0;)?[^"]*"""")
    private val AUTH_RANDOM = Regex("""(randomValue=)(2\.0;)?[^"\s]+""")
    private val AUTH_ENC_Q = Regex("""(encryptValue=")[^"]*"""")
    private val AUTH_ENC = Regex("""(encryptValue=)[^"\s]+""")
    /** G10 (решение менеджера M1): метка «умер в рейсе» из строки EXIT остаётся на телефоне - в отправляемое не идёт. */
    private val TRIP_MARK = Regex(""" в_рейсе=[01-]""")

    /**
     * HOG: личное перед отправкой в поддержку. MAC - только производитель (первые 3 байта), место для намаза -
     * до 0,1° (~10 км, для времени намаза хватает) без названия города, имя сети машины и ключ страницы Tesla - скрыты.
     */
    fun redact(s: String): String = s
        .replace(MAC) { "${it.groupValues[1]}:xx:xx:xx" }
        .replace(PLACE) { m -> val g = m.groupValues; "${g[1]}${g[2]}.${g[3]}, ${g[4]}.${g[5]}" }
        .replace(PLACE_NAME) { m -> m.groupValues[1] + " " + m.groupValues[2].ifEmpty { "-" } }
        .replace(SSID) { "${it.groupValues[1]}***${it.groupValues[2]}" }
        .replace(TESLA_KEY) { "${it.groupValues[1]}***" }
        .replace(USB_SERIAL) { "${it.groupValues[1]}\"***\"" }
        .replace(QUOTED) { "${it.groupValues[1]}=\"***\"" }
        .replace(CUID_BARE) { "${it.groupValues[1]}***" }
        .replace(BT_NAME) { m -> if (m.groupValues[2] == "null") m.value else "${m.groupValues[1]}***${m.groupValues[3]}" }
        .replace(AUTH_HEX) { "${it.groupValues[1]} hex=***" }
        .replace(AUTH_RANDOM_Q) { "${it.groupValues[1]}${it.groupValues[2]}***\"" }
        .replace(AUTH_RANDOM) { "${it.groupValues[1]}${it.groupValues[2]}***" }
        .replace(AUTH_ENC_Q) { "${it.groupValues[1]}***\"" }
        .replace(AUTH_ENC) { "${it.groupValues[1]}***" }
        .replace(TRIP_MARK, "")

    /** Строка hexdump'а (Hex.dump через AppLog.detail): отступ, смещение 4 hex, два пробела; первая - со временем. */
    private val DUMP_LINE = Regex("""^(\d\d:\d\d:\d\d\.\d{3})?\s+[0-9A-F]{4}  """)

    /**
     * HOG (07 R3 шаг 2): лог построчно для архива и «поделиться логом» - [redact], а каждый hexdump целиком заменён
     * одной строкой «hex скрыт»: в байтах сообщений улицы, треки, имена пар, cuid и авторизация, и по заголовку их не
     * отличить надёжно - заголовок и дамп пишутся разными вызовами AppLog и могут перемежаться строками других нитей.
     * Разборщики (logdiag, logdigest, LogDiag) hexdump'ы не читают.
     */
    fun redactLines(lines: Sequence<String>): Sequence<String> = sequence {
        var inDump = false
        for (l in lines) {
            if (DUMP_LINE.containsMatchIn(l)) {
                if (!inDump) yield("    [hex скрыт]")
                inDump = true
                continue
            }
            inDump = false
            yield(redact(l))
        }
    }

    private val MAC_PREFIX = Regex("""\b[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:xx:xx:xx\b""")
    private val PLACE_LEFT = Regex("""(место[^:\n]*:? )-?\d+\.\d, -?\d+\.\d[^\n]*""")
    /**
     * HOG: отчёт, ушедший без согласия (п.100) - только технический минимум (минимизация данных: закон о защите
     * персональных данных Иордании № 24/2023, ISO/IEC 27701): без производителя Bluetooth, без района намаза, без улиц
     * маршрута и названий того, что звучало. Применяется поверх [redact].
     */
    fun redactStrict(s: String): String = s
        .replace(USB_SERIAL) { "${it.groupValues[1]}\"***\"" }
        .replace(CUID_BARE) { "${it.groupValues[1]}***" }
        .replace(MAC_PREFIX, "xx:xx:xx:xx:xx:xx")
        .replace(PLACE_LEFT) { "${it.groupValues[1]}***" }
        .replace(QUOTED) { "${it.groupValues[1]}=\"***\"" }

    private val NOISE = Regex(
        """^\d\d:\d\d:\d\d\.\d{3} (""" +
            """AA RX MEDIA_PLAYBACK\(|AA META MEDIA_PLAYBACK|META -> MEDIA_PROGRESS|TX CMD 0x00010036|""" +
            """TX VIDEO|RX TOUCH|TX TTS 0x00040003|TX MEDIA 0x00030003|AA RX NAVIGATION\(|AA META NAVIGATION|""" +
            """TX CMD 0x00010030|META -> NAVI_NEXT_TURN_INFO|AA TX INPUT\(|BRIDGE тач MOVE|""" +
            // звук и микрофон в обе стороны: MIC идёт TX DATA / RX ACK
            """AA [RT]X [A-Z_]+\(\d+\) MEDIA_(DATA|ACK)|""" +
            // проба сервера AA без машины: пакеты пробы (итог SRVCHECK ИТОГ остаётся)
            """SRVCHECK \| aa |""" +
            """[0-9A-F]{2} [0-9A-F]{2} |\s+outer: |\s+[0-9A-F]{4}  )|^\s+(outer: |[0-9A-F]{4}  )""",
    )

    /**
     * HOG G6 (решение руководителя по ревью G1, ADR 0040): сводка поездки сама с телефона не уходит. Строки `WL trip …`
     * и итоговая строка «ملخص الرحلة: trip-summary» выбрасываются из автоотчёта и из запроса в поддержку (до решения
     * владельца, 09 R1). Архив, который человек отправляет сам куда хочет, - как был.
     */
    private val TRIP = Regex("""^(\d\d:\d\d:\d\d\.\d{3} )?(WL trip(\s|$)|ملخص الرحلة: trip-summary)""")

    fun tripLine(line: String): Boolean = TRIP.containsMatchIn(line)

    /** Строка пакетного шума (тест проверяет на образцах из лога). */
    fun noise(line: String): Boolean = NOISE.containsMatchIn(line)
}
