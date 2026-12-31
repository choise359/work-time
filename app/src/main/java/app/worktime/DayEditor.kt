package app.worktime

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.view.View
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val RU = Locale("ru")
private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

fun clock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(HHMM)

fun dayTitle(d: LocalDate): String =
    d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", RU)).replaceFirstChar { it.uppercase(RU) }

/** Окно правки одного дня: общее для недели и календаря. */
fun Activity.editDay(d: DayResult, edit: DayEdit?, saved: () -> Unit) {
    val view = layoutInflater.inflate(R.layout.edit_day, null)
    // Храним только то, что человек изменил сам: остальное продолжает считаться по геолокации
    var start = edit?.start
    var end = edit?.end
    fun local(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime() }
    fun shownStart() = start ?: local(d.start)
    fun shownEnd() = end ?: if (d.ongoing) null else local(d.end)
    fun pick(t: LocalTime, ok: (LocalTime) -> Unit) =
        TimePickerDialog(this, { _, h, m -> ok(LocalTime.of(h, m)) }, t.hour, t.minute, true).show()
    fun show() {
        view.findViewById<TextView>(R.id.editStart).text = shownStart()?.format(HHMM) ?: "–:–"
        view.findViewById<TextView>(R.id.editEnd).text =
            shownEnd()?.format(HHMM) ?: if (d.ongoing) getString(R.string.now) else "–:–"
    }
    view.findViewById<View>(R.id.boxStart).setOnClickListener { pick(shownStart() ?: LocalTime.of(8, 0)) { start = it; show() } }
    view.findViewById<View>(R.id.boxEnd).setOnClickListener { pick(shownEnd() ?: LocalTime.of(17, 0)) { end = it; show() } }
    show()
    val builder = AlertDialog.Builder(this)
        .setTitle(dayTitle(d.date))
        .setView(view)
        .setPositiveButton(R.string.save, null)
        .setNegativeButton(R.string.cancel, null)
    if (edit != null) builder.setNeutralButton(R.string.edit_reset) { _, _ -> Store.get(this).setEdit(d.date, null); saved() }
    val dialog = builder.show()
    // Свой обработчик, чтобы окно не закрывалось при ошибке
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val s = shownStart()
        val e = shownEnd()
        val error = when {
            s == null && e != null -> R.string.edit_need_start
            s != null && e != null && !e.isAfter(s) -> R.string.edit_wrong
            else -> null
        }
        if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        else {
            // Выходной входит в часы, только если он записан явно, поэтому сохраняем и то, что подставила геолокация
            Store.get(this).setEdit(d.date, if (WorkLogic.isWeekend(d.date)) DayEdit(s, e) else DayEdit(start, end))
            dialog.dismiss()
            saved()
        }
    }
}
