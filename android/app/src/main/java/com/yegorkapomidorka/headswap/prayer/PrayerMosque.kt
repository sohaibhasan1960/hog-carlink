package com.yegorkapomidorka.headswap.prayer

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R

/**
 * HOG CarLink (04 R12): «مسجد قريب» во вкладке «مواقيت» - карты с поиском мечети рядом (Google Карты, если стоят,
 * иначе любое приложение карт). Запуск из медиа-сессии Android Auto не проверен в машине: система может не дать
 * открыть окно из фона, и неизвестно, на каком экране оно откроется. Не открылось - на экране машины подсказка голосом.
 */
object PrayerMosque {
    const val MEDIA_ID = "MOSQUE"
    private const val MAPS = "com.google.android.apps.maps"

    /** geo-запрос поиска рядом с текущим местом (без координат - карты берут своё место). */
    fun uri(query: String): Uri = Uri.parse("geo:0,0?q=" + Uri.encode(query))

    fun open(ctx: Context, session: MediaSession) {
        val q = ctx.getString(R.string.pr_mosque_query)
        val base = Intent(Intent.ACTION_VIEW, uri(q)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val maps = Intent(base).setPackage(MAPS)
        val ok = listOf(maps, base).any { i ->
            try {
                ctx.startActivity(i)
                AppLog.i("намаз: мечеть рядом - запуск карт отдан (${i.`package` ?: "любые"}), открылись ли - не известно", true)
                true
            } catch (e: Exception) {
                AppLog.i("намаз: мечеть рядом - ${i.`package` ?: "любые"}: ${e.javaClass.simpleName}", true)
                false
            }
        }
        // Тихий запрет запуска из фона исключения не даёт - сюда попадаем только при явной ошибке (нет карт, отказ).
        // Сессия общая: если что-то звучит, его состояние не затираем ошибкой.
        if (!ok && !PrayerPlayer.busy) {
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_ERROR, 0, 0f)
                .setErrorMessage(ctx.getString(R.string.pr_mosque_failed)).build())
        }
    }
}
