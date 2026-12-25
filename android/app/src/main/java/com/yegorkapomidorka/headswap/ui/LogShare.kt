package com.yegorkapomidorka.headswap.ui

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.BuildConfig
import com.yegorkapomidorka.headswap.CarLifeState
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.aa.AaDensity
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.aa.AaState
import com.yegorkapomidorka.headswap.link.car.CarProfile
import com.yegorkapomidorka.headswap.link.car.CarWifi
import com.yegorkapomidorka.headswap.link.diag.NetProbe
import com.yegorkapomidorka.headswap.link.wifi.LanIface
import com.yegorkapomidorka.headswap.support.AutoReport
import com.yegorkapomidorka.headswap.update.UpdatePrefs
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Раздаёт файлы логов и отчётов другим приложениям (ACTION_SEND); без AndroidX FileProvider. Только чтение. */
class LogProvider : ContentProvider() {
    override fun onCreate() = true

    private fun resolve(uri: Uri): File? {
        val name = uri.lastPathSegment ?: return null
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val ctx = context ?: return null
        return LogShare.dirs(ctx).map { File(it, name) }.firstOrNull { it.isFile }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val f = resolve(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = cols.map {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> f.name
                OpenableColumns.SIZE -> f.length()
                else -> null
            }
        }
        return MatrixCursor(cols).apply { addRow(row) }
    }

    override fun getType(uri: Uri): String? = when {
        uri.lastPathSegment?.endsWith(".zip") == true -> "application/zip"
        uri.lastPathSegment?.endsWith(".apk") == true -> ApkShare.MIME
        else -> "text/plain"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val f = resolve(uri) ?: throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

object LogShare {
    // в манифесте authority = ${applicationId}.logs: у варианта smoke свой id, иначе две установки конфликтуют
    const val AUTHORITY = BuildConfig.APPLICATION_ID + ".logs"
    private const val MAX_FILE_BYTES = 4L * 1024 * 1024
    private const val MAX_LOGS = 5
    private const val WL_MARK = " WL "

    fun logDir(ctx: Context): File = ctx.getExternalFilesDir(null) ?: ctx.filesDir

    private fun reportDir(ctx: Context): File = File(ctx.cacheDir, "reports").also { it.mkdirs() }

    /** HOG (ADR 0095): копия установленного APK для «مشاركة ملف التطبيق»; отдельно от reports/, его чистит buildZip. */
    private fun apkDir(ctx: Context): File = File(ctx.cacheDir, "apk").also { it.mkdirs() }

    fun dirs(ctx: Context): List<File> = listOf(logDir(ctx), reportDir(ctx), apkDir(ctx))

    /** Файлы headswap-*.log, новые первыми. */
    fun logFiles(ctx: Context): List<File> =
        logDir(ctx).listFiles { f -> (f.name.startsWith(AppLog.LOG_PREFIX) || f.name.startsWith("headswap-")) && f.name.endsWith(".log") }
            ?.sortedByDescending { it.name } ?: emptyList()

    fun uriFor(f: File): Uri = Uri.parse("content://$AUTHORITY/${Uri.encode(f.name)}")

    private fun shareFile(ctx: Context, f: File, mime: String, subject: String) {
        val uri = uriFor(f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(f.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            ctx.startActivity(Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            AppLog.e("не открыть меню «Поделиться»", e)
            Toast.makeText(ctx, ctx.getString(R.string.share_failed, e.message), Toast.LENGTH_LONG).show()
        }
    }

    /** HOG (07 R3 шаг 1, 08 R1): один сбор за раз; buildZip чистит reports/, вторая сборка стёрла бы файл первой. */
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * HOG (07 R3 шаг 1, 08 R1): чтение логов, zip и копия в «Загрузки» - на своей нити (раньше на главной: ANR на
     * больших логах). [work] возвращает то, что сделать на главной нити (меню «Поделиться», Toast). Вызывать с главной.
     */
    private fun offMain(ctx: Context, name: String, work: () -> (() -> Unit)) {
        if (!busy.compareAndSet(false, true)) {
            Toast.makeText(ctx, ctx.getString(R.string.share_busy), Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(ctx, ctx.getString(R.string.share_preparing), Toast.LENGTH_SHORT).show()
        Thread({
            val done: () -> Unit = try {
                work()
            } catch (e: Throwable) {
                AppLog.e("поделиться: $name", e);
                { }
            }
            main.post {
                try {
                    done()
                } finally {
                    busy.set(false)
                }
            }
        }, name).start()
    }

    /** Текущий файл headswap-*.log как есть. */
    fun shareLog(ctx: Context) = offMain(ctx, "share-log") {
        AppLog.flushNow()
        val f = AppLog.file?.takeIf { it.isFile } ?: logFiles(ctx).firstOrNull()
            ?: return@offMain { Toast.makeText(ctx, ctx.getString(R.string.share_no_log), Toast.LENGTH_SHORT).show() }
        // HOG: делимся очищенной копией (MAC, координаты, ключи - как в автоотчёте), не сырым файлом (ревью п.69)
        val copy = File(reportDir(ctx), f.name)
        try {
            copy.outputStream().buffered().use { copyTail(f, it) }
        } catch (e: Exception) {
            AppLog.e("не подготовить копию лога", e)
            return@offMain { }
        }
        return@offMain { shareFile(ctx, copy, "text/plain", ctx.getString(R.string.share_subject_log, f.name)) }
    }

    /**
     * HOG (ADR 0095): сам установленный APK (applicationInfo.sourceDir) - копия в cache/apk под именем
     * [ApkShare.fileName], старые копии удаляются. Split-установку сюда не передавать (ApkShare.route).
     * В лог - одна строка: версия и размер, без путей.
     */
    fun shareApk(ctx: Context, versionName: String, prefix: String) = offMain(ctx, "share-apk") {
        val copy = try {
            val dir = apkDir(ctx)
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, ApkShare.fileName(versionName, prefix))
            File(ctx.applicationInfo.sourceDir).inputStream().use { i -> out.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
            out
        } catch (e: Exception) {
            AppLog.i("поделиться APK: не вышло ver=$versionName ${e.javaClass.simpleName}")
            return@offMain { Toast.makeText(ctx, ctx.getString(R.string.share_failed, e.javaClass.simpleName), Toast.LENGTH_LONG).show() }
        }
        AppLog.i("поделиться APK: готово ver=$versionName bytes=${copy.length()}")
        return@offMain { shareFile(ctx, copy, ApkShare.MIME, ctx.getString(R.string.share_apk_subject, prefix, versionName)) }
    }

    /** Архив: логи + сведения об устройстве и настройках. Без контактов и геопозиции. */
    fun shareReport(ctx: Context) = offMain(ctx, "share-report") {
        val zip = try {
            buildZip(ctx)
        } catch (e: Exception) {
            AppLog.e("не собрать архив отчёта", e)
            return@offMain { Toast.makeText(ctx, ctx.getString(R.string.share_report_failed, e.message), Toast.LENGTH_LONG).show() }
        }
        return@offMain { shareFile(ctx, zip, "application/zip", ctx.getString(R.string.share_subject_report)) }
    }

    /** Архив в «Загрузки» (MediaStore, без разрешений); при неудаче - меню «Поделиться». */
    fun saveZip(ctx: Context) = offMain(ctx, "save-zip") {
        val zip = try {
            buildZip(ctx)
        } catch (e: Exception) {
            AppLog.e("не собрать архив", e)
            return@offMain { Toast.makeText(ctx, ctx.getString(R.string.share_zip_failed, e.message), Toast.LENGTH_LONG).show() }
        }
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, zip.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/")
            }
            val dst = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("MediaStore не создал файл")
            ctx.contentResolver.openOutputStream(dst)!!.use { out -> zip.inputStream().use { it.copyTo(out) } }
            AppLog.i("архив сохранён в Загрузки: ${zip.name}")
            return@offMain { Toast.makeText(ctx, ctx.getString(R.string.share_saved, zip.name), Toast.LENGTH_LONG).show() }
        } catch (e: Exception) {
            AppLog.e("не сохранить в Загрузки, делюсь файлом", e)
            return@offMain { shareFile(ctx, zip, "application/zip", ctx.getString(R.string.share_subject_archive)) }
        }
    }

    private fun buildZip(ctx: Context): File {
        AppLog.flushNow()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = reportDir(ctx)
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "${AppLog.LOG_PREFIX}$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry("device.txt"))
            // HOG (07 R3 шаг 2): сводка тоже через redact - серийник USB-аксессуара в строке «аксессуар:»
            z.write(AutoReport.redact(deviceInfo(ctx)).toByteArray(Charsets.UTF_8))
            z.closeEntry()
            val files = logFiles(ctx).take(MAX_LOGS)
            for (f in files) {
                z.putNextEntry(ZipEntry("logs/${f.name}"))
                copyTail(f, z)
                z.closeEntry()
            }
            z.putNextEntry(ZipEntry("wireless.log"))
            z.write(AutoReport.redact(wirelessLog(files.reversed().map { f -> f.name to f.useLines { wirelessLines(it).toList() } })).toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
        return out
    }

    /** wireless.log: на каждый файл (от старых к новым) строка `== имя` и его WL-строки; везде пусто - «WL-строк нет». */
    fun wirelessLog(files: List<Pair<String, List<String>>>): String {
        val sb = StringBuilder()
        var any = false
        for ((name, lines) in files) {
            sb.append("== ").append(name).append('\n')
            for (l in wirelessLines(lines)) {
                sb.append(l).append('\n')
                any = true
            }
        }
        return if (any) sb.toString() else "WL-строк нет\n"
    }

    /** Строки беспровода: `HH:mm:ss.SSS WL <фаза> ...`, ищем метку с пробелами вокруг. */
    fun wirelessLines(lines: Sequence<String>): Sequence<String> = lines.filter { WL_MARK in it }

    fun wirelessLines(lines: List<String>): List<String> = wirelessLines(lines.asSequence()).toList()

    /**
     * Хвост файла (до [MAX_FILE_BYTES]: hexdump'ы раздувают лог) построчно через [AutoReport.redactLines]: в архив и
     * «поделиться» - без личного. internal - для теста.
     */
    internal fun copyTail(f: File, to: java.io.OutputStream) {
        RandomAccessFile(f, "r").use { raf ->
            val len = raf.length()
            if (len > MAX_FILE_BYTES) {
                raf.seek(len - MAX_FILE_BYTES)
                to.write("[... начало обрезано, показаны последние ${MAX_FILE_BYTES / 1024} КиБ ...]\n".toByteArray())
            }
            val reader = java.io.BufferedReader(java.io.InputStreamReader(java.nio.channels.Channels.newInputStream(raf.channel), Charsets.UTF_8))
            val w = to.bufferedWriter(Charsets.UTF_8)
            for (line in AutoReport.redactLines(reader.lineSequence())) {
                w.write(line)
                w.write("\n")
            }
            w.flush()
        }
    }

    fun deviceInfo(ctx: Context): String {
        val aa = AaPrefs(ctx)
        val upd = UpdatePrefs(ctx)
        val ver = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (_: Exception) {
            "?"
        }
        return buildString {
            appendLine("${com.yegorkapomidorka.headswap.AppBrand.name} $ver" + if (com.yegorkapomidorka.headswap.AppBrand.isSeller) " (${com.yegorkapomidorka.headswap.BuildConfig.BRAND}, ${com.yegorkapomidorka.headswap.BuildConfig.APPLICATION_ID})" else "")
            appendLine("الوقت: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
            appendLine("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
            appendLine("مدة التشغيل: ${SystemClock.elapsedRealtime() / 1000} ث")
            // HOG: أول ما يُسأل عنه عند انقطاع الاتصال في الخلفية (Honor وXiaomi)
            val battery = try { if (Readiness.batteryOk(ctx)) "مستثنى (جيد)" else "غير مستثنى: النظام قد يغلق التطبيق في الخلفية" } catch (_: Exception) { "?" }
            appendLine("تحسين البطارية: $battery")
            appendLine()
            appendLine("إعدادات الجسر")
            appendLine("  الفيديو: ${if (aa.transcode) "إعادة ترميز" else "تمرير مباشر"}")
            appendLine("  دقة الفيديو: المختارة ${aa.videoGeometry.label}، في الجلسة: ${CarLifeState.videoMode?.describe(CarLifeState.densityOverride) ?: "لا جلسة"}")
            appendLine("  حجم واجهة AA: ${if (aa.aaDensity == AaDensity.AUTO) "تلقائي" else "${aa.aaDensity} dpi"}")
            appendLine("  معدل الإطارات: ${aa.fpsSetting.name}")
            appendLine("  الصوت عبر USB: ${aa.usbAudio}")
            appendLine("  تردد الموسيقى: ${aa.musicRate.name}")
            appendLine("  حجم حزمة الموسيقى: ${aa.mediaChunk.name}")
            appendLine("  حجم حزمة الصوت: ${aa.voiceChunk.name}")
            appendLine("  صمت قبل التنبيه: ${aa.ttsPreroll.name}")
            appendLine("  تخفيف اللمس: ${aa.touchDecimation.name}")
            appendLine("  اللمس المزدوج: ${aa.dupDownFilter.name}")
            appendLine("  سيارتي: ${aa.carPreset?.let { "${it.name}${if (aa.carSettings == it.settings) "" else "، إعدادات معدّلة يدويًا"}" } ?: "غير محددة"}")
            appendLine("  الشهادة: ${aa.certSet}")
            appendLine("  الميكروفون: ${aa.micMode.label}, MODULE_STATUS VR: ${aa.micVrStatus}")
            appendLine("  فحص التحديثات: ${upd.enabled}، على GitHub: ${upd.release()?.version ?: "لم يُفحص"}")
            appendLine("  البيانات الوصفية: موسيقى ${aa.metaMusic}، ملاحة ${aa.metaNavi}، الحقل 6 NAVI_NEXT_TURN_INFO: ${aa.naviField6}، التقدم بـ ${if (aa.progressSeconds) "ث" else "مث"}")
            appendLine()
            appendLine("بيانات شاشة السيارة والحالة")
            appendLine(CarLifeState.summary())
            appendLine(AaState.summary())
            appendLine()
            appendLine("الاتصال اللاسلكي")
            appendLine("  تجريبي: ${BuildConfig.WIRELESS_BETA}")
            appendLine("  ACCESS_LOCAL_NETWORK: ${NetProbe.localNetworkGranted(ctx)}")
            appendLine("  الشبكات: ${lanText()}")
            appendLine("  الوضع: ${CarLifeState.wireless ?: "متوقف"}")
            appendLine("  Bluetooth carlife: ${CarLifeState.btProbe ?: "لم يبدأ"}")
            val car = CarProfile(ctx)      // без MAC и имени
            appendLine("  السيارة: ${if (car.isSet) "محددة (CDM id ${car.cdmAssociationId})" else "غير محددة"}")
            if (car.isSet) appendLine("  اتصال السيارة: ${car.connMode}")
            appendLine("  مشغّل Bluetooth: ${if (CarProfile.triggerEnabled(ctx)) "مفعّل" else "متوقف"}")
            appendLine("  تلقائي: ${if (CarLifeState.carAuto) "نعم" else "لا"}")
            appendLine("  واي فاي السيارة: ${if (CarWifi(ctx).isSet) "مضبوط" else "غير مضبوط"}")      // без SSID и пароля
            appendLine("  شبكة السيارة: ${CarLifeState.carNet}")
        }
    }

    private fun lanText(): String = try {
        LanIface.scan().joinToString(", ").ifEmpty { "нет" }
    } catch (e: Exception) {
        "ошибка ${e.javaClass.simpleName}"
    }

    /** Очистить: удалить старые файлы headswap-*.log (текущий оставить). */
    fun deleteOldLogs(ctx: Context): Int {
        val cur = AppLog.file
        var n = 0
        for (f in logFiles(ctx)) if (f != cur && f.delete()) n++
        return n
    }

    fun sizeText(ctx: Context, f: File?): String {
        val b = f?.length() ?: return "—"
        return if (b >= 1024 * 1024) ctx.getString(R.string.share_size_mib, "%.1f".format(Locale.US, b / 1048576.0))
        else ctx.getString(R.string.share_size_kib, b / 1024)
    }
}
