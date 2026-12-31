package app.worktime

import android.app.Activity
import android.app.AlertDialog
import android.location.Location
import java.util.Locale

/**
 * Спрашивает, прежде чем заменить уже заданное место работы.
 * Первую точку и поправку на пару шагов сохраняем сразу.
 */
fun Activity.confirmPoint(lat: Double, lon: Double, save: () -> Unit) {
    val old = Prefs(this).point ?: return save()
    val d = FloatArray(1).also { Location.distanceBetween(old.first, old.second, lat, lon, it) }[0]
    if (d < 20) return save()
    val distance = if (d < 1000) getString(R.string.meters, d.toInt())
    else getString(R.string.kilometers, String.format(Locale("ru"), "%.1f", d / 1000))
    AlertDialog.Builder(this)
        .setTitle(R.string.replace_title)
        .setMessage(getString(R.string.replace_note, distance))
        .setPositiveButton(R.string.replace_yes) { _, _ -> save() }
        .setNegativeButton(R.string.cancel, null)
        .show()
}
