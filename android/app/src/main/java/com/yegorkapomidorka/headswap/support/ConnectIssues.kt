package com.yegorkapomidorka.headswap.support

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.BuildConfig
import com.yegorkapomidorka.headswap.aa.AaPrefs
import com.yegorkapomidorka.headswap.aa.BridgeMode
import com.yegorkapomidorka.headswap.link.diag.ConnectLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * HOG CarLink (ADR 0093): отчёт владельцу о неудачной связи с машиной (connectIssues). Итог попытки приходит из
 * [TripRecorder] на конце рейса; отчёт ложится в очередь и уходит фоновой задачей, когда есть настоящий интернет.
 * Только этап, код события, телефон и ГУ из этой попытки - ни места, ни сети, ни свободного текста.
 */
object ConnectIssues {
    private const val PREFS = "connect_issues"
    private const val K_QUEUE = "queue"           // JSON-массив готовых полей
    private const val K_OPEN_FAIL = "open_fail"   // attemptId отправленного (поставленного) fail без recovered
    private const val K_DAY = "day"
    private const val K_DAY_N = "day_n"
    private const val K_REJ_N = "rejected_n"
    private const val JOB_ID = 4723
    const val DAY_LIMIT = 3
    const val QUEUE_MAX = 5
    private const val MS_DAY = 86_400_000L

    enum class Kind(val key: String) { FAIL("fail"), RECOVERED("recovered") }

    /** Телефон - то, что уходит о нём. */
    data class Device(
        val maker: String, val model: String, val android: String, val sdk: Int, val app: String,
        val gms: Boolean, val activated: Boolean, val desktop: Boolean,
    )

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Чистая: какой отчёт (или никакого) по итогу попытки. [openFail] - fail, ещё не закрытый успехом. */
    fun decide(a: ConnectLog.Attempt, openFail: String?): Kind? = when {
        a.isFailure -> Kind.FAIL
        a.video && openFail != null -> Kind.RECOVERED
        else -> null
    }

    /** Чистая: лимит в сутки. */
    fun allowed(day: Long, sentDay: Long, sentCount: Int): Boolean = day != sentDay || sentCount < DAY_LIMIT

    /** Чистая: поля документа без uid/email/at (их ставит SupportCloud). */
    fun fields(kind: Kind, attemptId: String, a: ConnectLog.Attempt, d: Device): Map<String, Any> = linkedMapOf(
        "attemptId" to attemptId,
        "kind" to kind.key,
        "stage" to a.stage.key,
        "error" to a.error.take(60),
        "endClass" to a.endClass,
        "attempts" to a.attempts.coerceIn(1, 1000),
        "durationS" to (a.durationMs / 1000).coerceIn(0, 86_400).toInt(),
        "transport" to a.transport.takeIf { it == "usb" || it == "wifi" }.orEmpty(),
        "phoneMaker" to ConnectLog.clean(d.maker, 40),
        "phoneModel" to ConnectLog.clean(d.model, 60),
        "android" to d.android.take(12),
        "sdk" to d.sdk.coerceIn(1, 100),
        "app" to d.app.take(40),
        "gms" to d.gms,
        "activated" to d.activated,
        "mode" to if (d.desktop) "desktop" else "aa",
        "huMaker" to a.huMaker.take(60),
        "huModel" to a.huModel.take(60),
        "carlife" to a.carlife.take(30),
        "huSize" to a.huSize.take(20),
    )

    /** Из TripRecorder (нить worker): рейс окончен, вот итог попытки. */
    fun onAttempt(ctx: Context, a: ConnectLog.Attempt) {
        try {
            if (AutoReport.consent(ctx) == AutoReport.Consent.NO) return
            val p = sp(ctx)
            val open = p.getString(K_OPEN_FAIL, null)
            val kind = decide(a, open) ?: return
            val day = System.currentTimeMillis() / MS_DAY
            val sentDay = p.getLong(K_DAY, -1)
            val n = if (sentDay == day) p.getInt(K_DAY_N, 0) else 0
            if (!allowed(day, sentDay, n)) {
                AppLog.i("CONNECT-ISSUE лимит $DAY_LIMIT в сутки, ${kind.key} не ставлю")
                return
            }
            val id = if (kind == Kind.RECOVERED) open!! else java.util.UUID.randomUUID().toString()
            val f = JSONObject(fields(kind, id, a, device(ctx)))
            synchronized(this) {        // очередь общая с upload() (нить задачи)
                val q = queue(p)
                q.put(f)
                val trimmed = JSONArray()
                for (i in maxOf(0, q.length() - QUEUE_MAX) until q.length()) trimmed.put(q.get(i))
                p.edit().putString(K_QUEUE, trimmed.toString())
                    .putString(K_OPEN_FAIL, if (kind == Kind.FAIL) id else null)
                    .putLong(K_DAY, day).putInt(K_DAY_N, n + 1).commit()
            }
            AppLog.i("CONNECT-ISSUE ${kind.key}: этап ${a.stage.key}, код ${a.error.ifEmpty { "-" }}, попыток ${a.attempts}", true)
            schedule(ctx)
        } catch (e: Exception) {
            AppLog.i("CONNECT-ISSUE не поставлен: ${e.javaClass.simpleName}")
        }
    }

    private fun queue(p: android.content.SharedPreferences): JSONArray =
        try { JSONArray(p.getString(K_QUEUE, "[]")) } catch (_: Exception) { JSONArray() }

    private fun device(ctx: Context): Device {
        val gms = try { ctx.packageManager.getPackageInfo("com.google.android.gms", 0); true } catch (_: Exception) { false }
        val desktop = try {
            BridgeMode.effective(AaPrefs(ctx).bridgeMode, Build.VERSION.SDK_INT) == BridgeMode.DESKTOP
        } catch (_: Exception) { false }
        val activated = try { !AccountGate.required(ctx) } catch (_: Exception) { false }
        return Device(Build.MANUFACTURER ?: "", Build.MODEL ?: "", Build.VERSION.RELEASE ?: "", Build.VERSION.SDK_INT,
            BuildConfig.VERSION_NAME, gms, activated, desktop)
    }

    /** Блокирующе, не с главной нити. true - очередь пуста или выброшена; false - повторить позже (нет сети). */
    fun upload(ctx: Context): Boolean {
        val p = sp(ctx)
        // отказался от отчётов после того, как отчёт встал в очередь: не отправлять
        if (AutoReport.consent(ctx) == AutoReport.Consent.NO) {
            synchronized(this) { p.edit().remove(K_QUEUE).remove(K_OPEN_FAIL).commit() }
            return true
        }
        val q = synchronized(this) { queue(p) }
        if (q.length() == 0) return true
        val cloud = SupportCloud(ctx)
        while (true) {
            val o = synchronized(this) { queue(p).let { if (it.length() == 0) null else it.getJSONObject(0) } } ?: return true
            try {
                val m = LinkedHashMap<String, Any>()
                for (k in o.keys()) m[k] = o.get(k)
                cloud.sendConnectIssue(m)
                AppLog.i("CONNECT-ISSUE отправлен (${o.optString("kind")}, ${o.optString("stage")})", true)
            } catch (e: SupportCloud.HttpError) {
                // 400/403: правило не выложено или поле не прошло - выбросить и посчитать, не крутить
                if (!UsageSeen.isRejection(e.code)) {
                    AppLog.i("CONNECT-ISSUE ошибка сервера (${e.code}), повторю позже", true)
                    return false
                }
                // 400 бывает и на повторе уже записанного (тот же id, exists:false) - тоже выбросить
                AppLog.i("CONNECT-ISSUE не принят (${e.code}), выброшен", true)
                p.edit().putInt(K_REJ_N, p.getInt(K_REJ_N, 0) + 1).apply()
            } catch (e: IOException) {
                AppLog.i("CONNECT-ISSUE сеть: ${e.javaClass.simpleName}")
                return false
            }
            // снять отправленный по совпадению (в очередь могли добавить новый, пока шла отправка)
            synchronized(this) {
                val cur = queue(p)
                val rest = JSONArray()
                var removed = false
                for (i in 0 until cur.length()) {
                    val x = cur.getJSONObject(i)
                    if (!removed && x.toString() == o.toString()) removed = true else rest.put(x)
                }
                p.edit().putString(K_QUEUE, rest.toString()).commit()
            }
        }
    }

    /** При старте процесса: в очереди что-то осталось (задача не переживает перезагрузку) - запланировать. */
    fun kick(ctx: Context) {
        try {
            if (queue(sp(ctx)).length() > 0) schedule(ctx)
        } catch (_: Exception) {
        }
    }

    private fun schedule(ctx: Context) {
        try {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(JOB_ID) != null) return
            val net = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build()
            js.schedule(JobInfo.Builder(JOB_ID, ComponentName(ctx, ConnectIssuesJob::class.java))
                .setRequiredNetwork(net).setPersisted(false).build())
        } catch (e: Exception) {
            AppLog.i("CONNECT-ISSUE задача не запланирована: ${e.javaClass.simpleName}", true)
        }
    }
}

/** HOG CarLink (ADR 0093): отправка очереди connectIssues, когда появился настоящий интернет. */
class ConnectIssuesJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            val ok = try { ConnectIssues.upload(applicationContext) } catch (e: Exception) {
                AppLog.i("CONNECT-ISSUE задача упала: ${e.javaClass.simpleName}")
                false
            }
            jobFinished(params, !ok)
        }.apply { start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return true
    }
}
