package com.yegorkapomidorka.headswap.launcher

/** Направление строки по её тексту: списки навигатора (места, поиск) рисуются физически слева направо (см. [Ltr]). */
object TextDir {
    /** true - первая буква с направлением пишется справа налево, false - слева направо, null - букв с направлением нет. */
    fun firstStrongRtl(s: String): Boolean? {
        for (ch in s) when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        }
        return null
    }

    /** Строка списка справа налево: по первому тексту с буквами, иначе по языку приложения. */
    fun rowRtl(texts: List<String>, localeRtl: Boolean): Boolean =
        texts.firstNotNullOfOrNull { firstStrongRtl(it) } ?: localeRtl
}
