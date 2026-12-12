package com.yegorkapomidorka.headswap.prayer

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * HOG CarLink (ADR 0048): регионы таблицы Министерства вакфов Иордании (awqaf.gov.jo/ar/Pages/PrayerTime) и выбор
 * региона по месту телефона. Номера - value пунктов списка `DropCompany` на странице (12.12.2026); 1 - общий пункт
 * «عمان، البلقاء، الزرقاء، مادبا». Координаты - приблизительные центры городов региона (не из таблицы министерства):
 * ближайший центр не дальше [MAX_KM] даёт регион, иначе таблицы нет и время считается на телефоне.
 * Иерусалим (33) не берём: таблица в часовом поясе, который мы не проверили.
 */
object AwqafRegions {
    data class Point(val region: Int, val lat: Double, val lon: Double)

    /** Все центры: у составных регионов несколько городов. */
    val POINTS = listOf(
        Point(1, 31.95, 35.91),   // Амман
        Point(1, 32.07, 36.09),   // Зарка
        Point(1, 32.04, 35.73),   // Салт (Балка)
        Point(1, 31.72, 35.79),   // Мадаба
        Point(2, 32.55, 35.85),   // Ирбид
        Point(3, 31.18, 35.70),   // Карак
        Point(4, 30.84, 35.60),   // Тафила
        Point(5, 30.19, 35.73),   // Маан
        Point(6, 29.53, 35.01),   // Акаба
        Point(7, 32.61, 35.61),   // Северный Гор
        Point(8, 32.28, 35.89),   // Джераш
        Point(8, 32.33, 35.75),   // Аджлун
        Point(9, 32.34, 36.21),   // Мафрак
        Point(11, 31.50, 35.78),  // Дибан
        Point(12, 31.83, 36.81),  // Азрак
        Point(13, 32.20, 35.62),  // Средний Гор
        Point(14, 30.52, 35.54),  // Шобак
        Point(14, 30.32, 35.48),  // Петра (Вади Муса)
        Point(15, 32.13, 36.28),  // Дулейль
        Point(15, 32.12, 36.17),  // Хашимия
        Point(19, 32.51, 38.20),  // Рувейшед
    )

    /** Центр Аммана: здесь сверены поправки восхода и Магриба (04b, декабрь 2026). */
    const val AMMAN_LAT = 31.9539
    const val AMMAN_LON = 35.9106
    /** «Амман» для поправок запасного расчёта - не дальше этого от центра (город без пригородов Зарки и Салта). */
    const val AMMAN_KM = 20.0
    const val MAX_KM = 60.0

    /** Регион таблицы для места; null - вне Иордании или слишком далеко от центров. */
    fun regionFor(lat: Double, lon: Double): Int? {
        val best = POINTS.minByOrNull { km(lat, lon, it.lat, it.lon) } ?: return null
        return if (km(lat, lon, best.lat, best.lon) <= MAX_KM) best.region else null
    }

    fun isAmman(lat: Double, lon: Double): Boolean = km(lat, lon, AMMAN_LAT, AMMAN_LON) <= AMMAN_KM

    /** Расстояние по большому кругу, км. */
    fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}
