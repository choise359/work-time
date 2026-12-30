package app.worktime

/**
 * Решает, на работе вы или нет, по двум источникам: круг геозоны и рабочий Wi‑Fi.
 * Чистая логика: на вход сигнал, на выход новое состояние и, возможно, запись в журнал.
 *
 * Правило простое: чтобы считать «на месте», хватает одного источника,
 * а чтобы считать «ушёл», должны согласиться оба.
 */
data class Presence(
    /** Что в последний раз сказала геозона */
    val geoInside: Boolean = false,
    /** Держимся только на Wi‑Fi: геозона считает, что мы снаружи */
    val wifiHold: Boolean = false,
    /** Когда Wi‑Fi пропал впервые; 0, если он на месте */
    val lostAt: Long = 0,
) {
    data class Step(val state: Presence, val event: Event? = null, val checkInMin: Int? = null)

    fun onGeoEnter(time: Long) = Step(Presence(geoInside = true), Event(EventType.ENTER, time))

    fun onGeoExit(time: Long, onWorkWifi: Boolean): Step =
        // Геолокация «ушла», а телефон всё ещё в рабочей сети: верим сети
        if (onWorkWifi) Step(Presence(wifiHold = true), checkInMin = CHECK_MIN)
        else Step(Presence(), Event(EventType.EXIT, time))

    fun onWifi(time: Long, onWorkWifi: Boolean): Step = when {
        !onWorkWifi || geoInside -> Step(this)
        wifiHold -> Step(copy(lostAt = 0), checkInMin = CHECK_MIN)
        else -> Step(Presence(wifiHold = true), Event(EventType.ENTER, time), CHECK_MIN)
    }

    /** Редкая проверка, нужна только пока держимся на одном Wi‑Fi. */
    fun onCheck(time: Long, onWorkWifi: Boolean): Step = when {
        !wifiHold -> Step(this)
        onWorkWifi -> Step(copy(lostAt = 0), checkInMin = CHECK_MIN)
        // Первый раз не верим: спящий телефон мог ненадолго отключиться от сети
        lostAt == 0L -> Step(copy(lostAt = time), checkInMin = RECHECK_MIN)
        else -> Step(Presence(), Event(EventType.EXIT, lostAt))
    }

    companion object {
        const val CHECK_MIN = 10
        const val RECHECK_MIN = 5
    }
}
