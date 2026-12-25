package com.yegorkapomidorka.headswap.ui

/**
 * HOG CarLink: «مشاركة ملف التطبيق» - чистая часть (ADR 0095). Сам файл копирует и отдаёт [LogShare.shareApk],
 * диалог - SettingsScreen.
 */
object ApkShare {
    enum class Route { FILE, LINK }

    const val MIME = "application/vnd.android.package-archive"
    const val HOG_PREFIX = "HOG-CarLink"

    private val HOG_RELEASE = Regex("""hog\.\d+""")
    private val UNSAFE = Regex("""[^A-Za-z0-9._-]+""")

    /**
     * Имя копии: `HOG-CarLink-<versionName>.apk`. Только [A-Za-z0-9._-] и без «..»: LogProvider не отдаёт имена с
     * `/`, `\` и `..`, а у продавца versionName и имя приходят из brand.properties.
     */
    fun fileName(versionName: String, prefix: String = HOG_PREFIX): String {
        val p = safe(prefix).ifEmpty { HOG_PREFIX }
        val v = safe(versionName).ifEmpty { "unknown" }
        return "$p-$v.apk"
    }

    private fun safe(s: String): String {
        var r = UNSAFE.replace(s.trim(), "-")
        while (".." in r) r = r.replace("..", ".")
        return r.trim('-', '.')
    }

    /**
     * Тестовая сборка: после `hog.NN` что-то ещё (`-carbit1`, `test`, `-smoke`). Релиз HOG кончается на `hog.NN`.
     * Без `hog.NN` (линия версий продавца) - не тестовая: у неё своя схема, предупреждать не о чем.
     */
    fun isTestBuild(versionName: String): Boolean {
        val m = HOG_RELEASE.findAll(versionName).lastOrNull() ?: return false
        return m.range.last + 1 < versionName.trim().length
    }

    /** Установка из нескольких APK (split): base.apk без остальных частей не встанет - отправляем ссылку. */
    fun route(splitSourceDirs: Array<String>?): Route =
        if (splitSourceDirs.isNullOrEmpty()) Route.FILE else Route.LINK
}
