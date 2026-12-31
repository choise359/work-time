package app.worktime

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val point: Pair<Double, Double>?
        get() {
            val lat = p.getString("lat", null)?.toDoubleOrNull() ?: return null
            val lon = p.getString("lon", null)?.toDoubleOrNull() ?: return null
            return lat to lon
        }

    fun setPoint(lat: Double, lon: Double) = p.edit().putString("lat", lat.toString()).putString("lon", lon.toString()).apply()

    var radius: Int
        get() = p.getInt("radius", 150)
        set(v) = p.edit().putInt("radius", v).apply()
    var wifi: String?
        get() = p.getString("wifi", null)
        set(v) = p.edit().putString("wifi", v).apply()
    var lunchMin: Int
        get() = p.getInt("lunch", 60)
        set(v) = p.edit().putInt("lunch", v).apply()
    var deductLunch: Boolean
        get() = p.getBoolean("deduct", false)
        set(v) = p.edit().putBoolean("deduct", v).apply()
    var notify: Boolean
        get() = p.getBoolean("notify", true)
        set(v) = p.edit().putBoolean("notify", v).apply()

    /** Код ошибки последнего включения слежения; 0, если всё в порядке */
    var fenceError: Int
        get() = p.getInt("fence_error", 0)
        set(v) = p.edit().putInt("fence_error", v).apply()

    var autoWeekend: Boolean
        get() = p.getBoolean("weekend", false)
        set(v) = p.edit().putBoolean("weekend", v).apply()
    /** Что показывает правая карточка: неделю или месяц */
    var showMonth: Boolean
        get() = p.getBoolean("month", false)
        set(v) = p.edit().putBoolean("month", v).apply()

    val rules get() = Rules(lunchMin, deductLunch, autoWeekend)

    var presence: Presence
        get() = Presence(p.getBoolean("geo", false), p.getBoolean("hold", false), p.getLong("lost", 0))
        set(v) = p.edit().putBoolean("geo", v.geoInside).putBoolean("hold", v.wifiHold).putLong("lost", v.lostAt).apply()
}
