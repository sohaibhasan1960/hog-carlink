package com.yegorkapomidorka.headswap.support

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.MainActivity
import com.yegorkapomidorka.headswap.R

/**
 * HOG CarLink: фоновая проверка поддержки раз в ~30 мин при сети. Владельцу - уведомление о новых запросах,
 * клиенту - о пришедшем ответе. Без сервера и push: опрос Firestore (SupportCloud).
 */
class SupportJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            try {
                check(applicationContext)
            } catch (e: Exception) {
                AppLog.i("поддержка: фоновая проверка не прошла: ${e.javaClass.simpleName}: ${e.message}")
            }
            jobFinished(params, false)
        }.apply { start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return true
    }

    companion object {
        private const val JOB_ID = 4711
        private const val CHANNEL = "support"
        private const val NOTIF_OWNER = 4712
        private const val NOTIF_REPLY = 4713
        const val NOTIF_ACCOUNT = 4714      // ADR 0091: машина рядом, а почты нет
        /** HOG (батарея): раз в 12 часов (было 30 минут). */
        private const val PERIOD_MS = 12 * 60 * 60_000L

        /** Запланировать, если есть что проверять (владелец или клиент с запросами). */
        fun schedule(ctx: Context) {
            val c = SupportCloud(ctx)
            if (!c.isOwner && !c.hasSent && !com.yegorkapomidorka.headswap.AppBrand.isSeller) return
            // планирование не должно ронять приложение (hog.15 падал на старте без ACCESS_NETWORK_STATE)
            try {
                val js = ctx.getSystemService(JobScheduler::class.java) ?: return
                // уже запланирована с прежним периодом (30 мин) или без переживания перезагрузки - переставить
                js.getPendingJob(JOB_ID)?.let { if (it.intervalMillis == PERIOD_MS && it.isPersisted) return else js.cancel(JOB_ID) }
                js.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(ctx, SupportJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(PERIOD_MS)
                        // HOG: переживает перезагрузку (RECEIVE_BOOT_COMPLETED уже есть) - иначе после перезагрузки ни
                        // новых запросов владельцу, ни продления подписки до открытия приложения (ревью п.77)
                        .setPersisted(true)
                        .build(),
                )
            } catch (e: Exception) {
                AppLog.i("поддержка: фоновая проверка не запланирована: ${e.javaClass.simpleName}: ${e.message}", true)
            }
        }

        /** Одна проверка (блокирующая): новые запросы для владельца, новые ответы для клиента. */
        fun check(ctx: Context) {
            val c = SupportCloud(ctx)
            // сборка продавца: продление или остановка подписки доходит до телефона без открытия приложения
            if (com.yegorkapomidorka.headswap.AppBrand.isSeller && c.uid != null) Licensing.refreshQuietly(ctx)
            if (c.isOwner) {
                val list = c.all(50)
                val seen = c.ownerSeen
                val fresh = list.filter { it.status == "new" && it.createdAt > seen }
                if (fresh.isNotEmpty()) notify(ctx, NOTIF_OWNER, ctx.getString(R.string.sup_notif_new_title),
                    ctx.getString(R.string.sup_notif_new_text, fresh.size, fresh.first().name.ifBlank { "?" }))
            }
            if (c.hasSent) {
                val answered = c.mine().filter { it.reply.isNotBlank() && it.repliedAt > c.replySeen(it.id) }
                if (answered.isNotEmpty()) notify(ctx, NOTIF_REPLY, ctx.getString(R.string.sup_notif_reply_title),
                    answered.first().reply.take(120))
            }
        }

        internal fun notify(ctx: Context, id: Int, title: String, text: String, openSupport: Boolean = true,
                            alertOnce: Boolean = false) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.sup_title), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                ctx, id, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SUPPORT, openSupport)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // HOG: имена клиентов и тексты ответов - только на разблокированном телефоне; на экране блокировки - общий
            // заголовок без содержимого (ревью 2026-12-03, п.80)
            val public = android.app.Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_headswap)
                .setContentTitle(ctx.getString(R.string.sup_title))
                .build()
            val n = android.app.Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_headswap)
                .setContentTitle(title)
                .setOnlyAlertOnce(alertOnce)      // ACL и CDM приходят парой: второй раз не звенеть
                .setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .build()
            try {
                nm.notify(id, n)
            } catch (_: SecurityException) {
            }
        }
    }
}
