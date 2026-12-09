package com.yegorkapomidorka.headswap.support

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.BuildConfig
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * HOG CarLink: «последнее использование» для владельца (решение владельца 2026-12-09). Не чаще раза в день, только
 * для вошедшего через Google, в Firestore seen/{uid} пишется его e-mail, версия приложения и время сервера.
 * Ни места, ни машины, ни телефона. Отправка - фоновой задачей, когда есть настоящий интернет
 * (Wi-Fi машины его не даёт). Владелец смотрит коллекцию seen в консоли Firebase.
 */
object UsageSeen {
    private const val PREFS = "usage_seen"
    private const val K_WANT = "want"
    private const val K_SENT = "sent"
    private const val JOB_ID = 4722

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Чистая логика для тестов: нужна ли отправка за [today]. */
    fun due(today: String, sent: String, email: String): Boolean = email.isNotBlank() && today != sent

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** Приложение используется (открыто или подключена машина). Дёшево: сеть - только из задачи. */
    fun mark(ctx: Context) {
        try {
            val day = today()
            val p = sp(ctx)
            if (!due(day, p.getString(K_SENT, "") ?: "", SupportCloud(ctx).googleEmail)) return
            if (p.getString(K_WANT, "") != day) p.edit().putString(K_WANT, day).apply()
            schedule(ctx)
        } catch (e: Exception) {
            AppLog.i("USAGE отметка не прошла: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Блокирующе, не с главной нити. true - готово или нечего; false - повторить позже. */
    fun upload(ctx: Context): Boolean {
        val p = sp(ctx)
        val day = p.getString(K_WANT, "") ?: ""
        val cloud = SupportCloud(ctx)
        if (day.isEmpty() || !due(day, p.getString(K_SENT, "") ?: "", cloud.googleEmail)) return true
        return try {
            cloud.sendSeen(BuildConfig.VERSION_NAME)
            p.edit().putString(K_SENT, day).apply()
            AppLog.i("USAGE отмечено за $day", true)
            true
        } catch (e: SupportCloud.HttpError) {
            // 400/403: правила не приняли (например, ещё не выложены) - не крутим, попробуем на следующий день
            AppLog.i("USAGE не принято (${e.code})", true)
            if (e.code == 400 || e.code == 403) p.edit().putString(K_SENT, day).apply()
            e.code == 400 || e.code == 403
        } catch (e: IOException) {
            AppLog.i("USAGE сеть: ${e.javaClass.simpleName}: ${e.message}")
            false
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
            js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(ctx, UsageSeenJob::class.java))
                    .setRequiredNetwork(net)
                    .setPersisted(false)
                    .build(),
            )
        } catch (e: Exception) {
            AppLog.i("USAGE задача не запланирована: ${e.javaClass.simpleName}: ${e.message}", true)
        }
    }
}

/** HOG CarLink: отправка отметки «последнее использование», когда появился настоящий интернет. */
class UsageSeenJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            val ok = try {
                UsageSeen.upload(applicationContext)
            } catch (e: Exception) {
                AppLog.i("USAGE задача упала: ${e.javaClass.simpleName}: ${e.message}")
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
