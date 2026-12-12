package com.yegorkapomidorka.headswap.aa

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import com.yegorkapomidorka.headswap.AppLog

/**
 * HOG: скорость по GPS телефона - запасной источник «стоим ли», когда ГУ свою скорость не шлёт (VW ID.6: CAR_DATA_START
 * игнорирует). Слушает, пока жив мост (BridgeService): GPS раз в секунду и пассивно - чужие запросы (навигатор в AA).
 * В фоне нужны ACCESS_FINE_LOCATION и ACCESS_BACKGROUND_LOCATION («Разрешить всегда»); без них источника просто нет.
 */
object PhoneSpeed {
    /** Скорость, км/ч, и момент (elapsedRealtime) последней точки GPS со скоростью; -1 - не было. */
    @Volatile var kmh = -1f
        private set
    @Volatile var atMs = 0L
        private set
    @Volatile var onUpdate: ((Float) -> Unit)? = null

    private var lm: LocationManager? = null
    private var logged = false
    /** GPS включён (по просьбе мусхафа); пассивные точки идут всегда, пока жив мост. */
    private var gps = false

    private val listener = LocationListener { loc: Location ->
        if (!loc.hasSpeed()) return@LocationListener
        kmh = loc.speed * 3.6f
        atMs = android.os.SystemClock.elapsedRealtime()
        if (!logged) {
            logged = true
            AppLog.i("скорость GPS телефона: первая точка ${"%.1f".format(kmh)} км/ч (${loc.provider})")
        }
        onUpdate?.invoke(kmh)
    }

    fun permitted(ctx: Context): Boolean {
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val bg = Build.VERSION.SDK_INT < 29 ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine && bg
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(ctx: Context) {
        if (lm != null) return
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            AppLog.i("скорость GPS телефона: нет разрешения на геолокацию")
            return
        }
        val m = ctx.getSystemService(LocationManager::class.java) ?: return
        try {
            // HOG (батарея): сам GPS - только по [setGps] (мусхаф на экране машины); здесь - пассивно, чужие точки
            m.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            lm = m
            gps = false
            logged = false
            AppLog.i("скорость GPS телефона: слушаю пассивно (в фоне ${if (permitted(ctx)) "разрешено" else "НЕ разрешено - только при открытом приложении"})")
        } catch (e: Exception) {
            AppLog.e("скорость GPS телефона: подписка", e)
        }
    }

    /** Кто просит GPS (мост AA, лаунчер): GPS горит, пока просит хоть один (HOG, ADR 0068). */
    private val claims = GpsClaims()

    /** Мост AA (BridgeService): включить или выключить сам GPS; пассивная подписка не трогается. */
    fun setGps(on: Boolean) = want(GpsClaims.AA, on)

    /**
     * Просьба владельца [owner] о GPS. Один владелец не гасит GPS другого. Если включить не вышло (GPS выключен
     * в системе), следующий вызов пробует снова.
     */
    @Synchronized
    fun want(owner: String, on: Boolean) {
        claims.set(owner, on)
        apply(claims.active)
    }

    @SuppressLint("MissingPermission")
    private fun apply(on: Boolean) {
        val m = lm ?: return
        if (on == gps) return
        try {
            if (on) {
                if (!m.isProviderEnabled(LocationManager.GPS_PROVIDER)) return
                m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gpsListener, Looper.getMainLooper())
            } else {
                m.removeUpdates(gpsListener)
            }
            gps = on
        } catch (e: Exception) {
            AppLog.e("скорость GPS телефона: GPS ${if (on) "вкл" else "выкл"}", e)
        }
    }

    /** Отдельный слушатель GPS: его можно снять, не трогая пассивную подписку. */
    private val gpsListener = LocationListener { loc -> listener.onLocationChanged(loc) }

    @Synchronized
    fun stop() {
        val m = lm ?: return
        lm = null
        try {
            m.removeUpdates(gpsListener)
        } catch (_: Exception) {
        }
        gps = false
        claims.clear()
        try {
            m.removeUpdates(listener)
        } catch (_: Exception) {
        }
        kmh = -1f
        atMs = 0L
    }
}
