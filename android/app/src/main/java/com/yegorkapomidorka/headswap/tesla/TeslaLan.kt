package com.yegorkapomidorka.headswap.tesla

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.edit
import com.yegorkapomidorka.headswap.AppLog

/**
 * HOG CarLink, 11 R7 (ADR 0069): на Android 17+ входящие из локальной сети (браузер Tesla на точке доступа) требуют
 * ACCESS_LOCAL_NETWORK. Спрашиваем при включении «شاشة تسلا» с объяснением; после окончательного отказа - настройки
 * приложения, без зацикливания.
 */
object TeslaLan {
    const val REQ = 51
    private const val API_17 = 37

    fun needsAsk(sdk: Int, granted: Boolean): Boolean = sdk >= API_17 && !granted

    @SuppressLint("InlinedApi") // ниже API 37 needsAsk() = false и до проверки не доходит
    fun granted(ctx: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < API_17 ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("InlinedApi")
    fun request(act: Activity) {
        val p = Manifest.permission.ACCESS_LOCAL_NETWORK
        val prefs = act.getSharedPreferences("tesla", Context.MODE_PRIVATE)
        if (prefs.getBoolean("lan_asked", false) && !act.shouldShowRequestPermissionRationale(p)) {
            AppLog.i("Tesla: «Локальная сеть» отклонена окончательно - открываю настройки приложения")
            try {
                act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", act.packageName, null)))
            } catch (_: Exception) { }
            return
        }
        prefs.edit { putBoolean("lan_asked", true) }
        act.requestPermissions(arrayOf(p), REQ)
    }
}
