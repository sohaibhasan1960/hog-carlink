package com.yegorkapomidorka.headswap

/**
 * HOG (ADR 0089): можно ли гасить сервис по короткой команде (тип microphone, «домой», стенд лаунчера).
 * Ждать машину по воздуху - тоже работа: между попытками (после «новая сеть, активируй руками», ADR 0081)
 * linkWaiting=false, и открытие приложения гасило сервис вместе с сетью машины - 44 нажатия «تفعيل» падали с
 * NO_WIFI (поездка صهيب 2026-12-15). Пути finish() по таймауту/auto-off уже проверяют !wifiBMode;
 * failStart (USB без аксессуара) и AccountGate в паузе по-прежнему гасят сервис - см. ADR 0089.
 */
internal object ServiceKeep {
    fun idle(session: Boolean, host: Boolean, linkWaiting: Boolean, wifiBMode: Boolean, stopRequested: Boolean): Boolean =
        !session && !host && !linkWaiting && !(wifiBMode && !stopRequested)
}
