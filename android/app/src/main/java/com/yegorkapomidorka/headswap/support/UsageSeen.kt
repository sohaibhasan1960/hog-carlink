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
 * HOG CarLink: «последнее использование» для владельца (решение владельца 2026-12-09). Не чаще раза в день.
 * ADR 0091 (2026-12-15): для каждого, у кого есть почта (Google или введённая), в profiles/{uid} пишется почта, проверена
 * ли она, телефон - только если пользователь сам его дал, версия, бренд сборки и время сервера; вошедшим через Google
 * по-прежнему ещё и seen/{uid} (старые правила). Ни места, ни машины. Отправка - фоновой задачей, когда есть настоящий
 * интернет (Wi-Fi машины его не даёт). Владелец считает «сегодня» по profiles.seenAt в консоли Firebase.
 */
object UsageSeen {
    private const val PREFS = "usage_seen"
    private const val K_WANT = "want"
    private const val K_SENT = "sent"
    private const val JOB_ID = 4722
    private const val K_REJ_N = "rejected_n"         // HOG G6 (07 R1 б): сколько раз правила не приняли отметку
    private const val K_REJ_LAST = "rejected_last"   // "код день" последнего отказа

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Отказ правил (400/403): не повторяем до следующего дня и считаем. Чистая, под тестом. */
    fun isRejection(code: Int): Boolean = code == 400 || code == 403

    /** HOG G6 (07 R1 б): счётчик отказов для вкладки диагностики - только на телефоне, никуда не уходит. */
    fun rejections(ctx: Context): Pair<Int, String> = sp(ctx).let { it.getInt(K_REJ_N, 0) to (it.getString(K_REJ_LAST, "") ?: "") }

    /** Чистая логика для тестов: нужна ли отправка за [today]. */
    fun due(today: String, sent: String, email: String): Boolean = email.isNotBlank() && today != sent

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** Приложение используется (открыто или подключена машина). Дёшево: сеть - только из задачи. */
    fun mark(ctx: Context) {
        try {
            val day = today()
            val p = sp(ctx)
            if (!due(day, p.getString(K_SENT, "") ?: "", SupportCloud(ctx).accountEmail)) return
            if (p.getString(K_WANT, "") != day) p.edit().putString(K_WANT, day).apply()
            schedule(ctx)
        } catch (e: Exception) {
            AppLog.i("USAGE отметка не прошла: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** ADR 0091: почта или телефон изменились - отправить профиль заново, не дожидаясь следующего дня. */
    fun profileChanged(ctx: Context) {
        try {
            sp(ctx).edit().remove(K_SENT).apply()
            mark(ctx)
        } catch (e: Exception) {
            AppLog.i("USAGE профиль не запланирован: ${e.javaClass.simpleName}")
        }
    }

    /** Блокирующе, не с главной нити. true - готово или нечего; false - повторить позже. */
    fun upload(ctx: Context): Boolean {
        val p = sp(ctx)
        val day = p.getString(K_WANT, "") ?: ""
        val cloud = SupportCloud(ctx)
        if (day.isEmpty() || !due(day, p.getString(K_SENT, "") ?: "", cloud.accountEmail)) return true
        return try {
            // старая отметка seen (только вошедшие через Google) - первой и отдельно: отказ правил profiles её не губит
            if (cloud.googleEmail.isNotBlank()) try {
                cloud.sendSeen(BuildConfig.VERSION_NAME)
            } catch (e: SupportCloud.HttpError) {
                AppLog.i("USAGE seen не принято (${e.code})")
            }
            cloud.sendProfile(BuildConfig.VERSION_NAME, BuildConfig.BRAND.ifEmpty { "hog" })
            p.edit().putString(K_SENT, day).apply()
            AppLog.i("USAGE отмечено за $day", true)
            true
        } catch (e: SupportCloud.HttpError) {
            // 400/403: правила не приняли (например, ещё не выложены) - не крутим, попробуем на следующий день
            AppLog.i("USAGE не принято (${e.code})", true)
            val rejected = isRejection(e.code)
            if (rejected) p.edit().putString(K_SENT, day).putInt(K_REJ_N, p.getInt(K_REJ_N, 0) + 1)
                .putString(K_REJ_LAST, "${e.code} $day").apply()
            rejected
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
