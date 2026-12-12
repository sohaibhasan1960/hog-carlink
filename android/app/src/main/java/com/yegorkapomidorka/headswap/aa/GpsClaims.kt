package com.yegorkapomidorka.headswap.aa

/** Владельцы просьбы о GPS телефона ([PhoneSpeed.want]): GPS нужен, пока список не пуст. */
internal class GpsClaims {
    private val owners = mutableSetOf<String>()

    fun set(owner: String, on: Boolean) { if (on) owners += owner else owners -= owner }

    val active: Boolean get() = owners.isNotEmpty()

    fun clear() = owners.clear()

    companion object {
        const val AA = "aa"
        const val LAUNCHER = "launcher"
    }
}
