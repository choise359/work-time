package app.worktime

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Все входы и выходы. Из них считаются часы, поэтому любая правка сразу меняет итог. */
class JournalActivity : Activity() {
    private val zone get() = ZoneId.systemDefault()
    private val store get() = Store.get(this)
    private val dayFormat = DateTimeFormatter.ofPattern("d MMMM, EEEE", Locale("ru"))
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_journal)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnAdd).setOnClickListener { addRecord() }
        findViewById<View>(R.id.btnClear).setOnClickListener { chooseClear() }
    }

    override fun onResume() { super.onResume(); render() }

    private fun name(t: EventType) = getString(if (t == EventType.ENTER) R.string.log_in else R.string.log_out)

    private fun render() {
        val list = findViewById<LinearLayout>(R.id.list)
        list.removeAllViews()
        val events = store.recent(200)
        findViewById<View>(R.id.tvEmpty).visibility = if (events.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnClear).visibility =
            if (events.isEmpty() && store.edits().isEmpty()) View.INVISIBLE else View.VISIBLE
        for ((day, records) in events.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() }) {
            val group = layoutInflater.inflate(R.layout.journal_day, list, false) as ViewGroup
            group.findViewById<TextView>(R.id.dayTitle).text = day.format(dayFormat)
            val card = group.findViewById<ViewGroup>(R.id.dayCard)
            records.forEachIndexed { i, e ->
                if (i > 0) layoutInflater.inflate(R.layout.journal_line, card, true)
                val row = layoutInflater.inflate(R.layout.journal_row, card, false)
                val time = Instant.ofEpochMilli(e.time).atZone(zone).format(timeFormat)
                row.findViewById<TextView>(R.id.recordType).text = name(e.type)
                row.findViewById<TextView>(R.id.recordTime).text = time
                row.setOnClickListener { editRecord(e, day, time) }
                card.addView(row)
            }
            list.addView(group)
        }
    }

    private fun editRecord(e: Event, day: LocalDate, time: String) {
        AlertDialog.Builder(this)
            .setTitle("${name(e.type)} $time")
            .setItems(arrayOf(getString(R.string.record_change), getString(R.string.record_delete))) { _, which ->
                if (which == 0) pickTime(day, LocalTime.parse(time)) { store.setTime(e.id, it); render() }
                else { store.delete(e.id); render() }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun addRecord() {
        AlertDialog.Builder(this)
            .setTitle(R.string.record_add)
            .setItems(arrayOf(name(EventType.ENTER), name(EventType.EXIT))) { _, which ->
                val type = if (which == 0) EventType.ENTER else EventType.EXIT
                val today = LocalDate.now(zone)
                DatePickerDialog(this, { _, y, m, d ->
                    pickTime(LocalDate.of(y, m + 1, d), LocalTime.now(zone)) { store.insert(Event(type, it)); render() }
                }, today.year, today.monthValue - 1, today.dayOfMonth).apply {
                    datePicker.maxDate = System.currentTimeMillis()
                }.show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun pickTime(day: LocalDate, current: LocalTime, ok: (Long) -> Unit) {
        TimePickerDialog(this, { _, h, m ->
            val ms = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
            if (ms > System.currentTimeMillis()) Toast.makeText(this, R.string.record_future, Toast.LENGTH_LONG).show()
            else ok(ms)
        }, current.hour, current.minute, true).show()
    }

    private fun chooseClear() {
        val today = LocalDate.now(zone)
        val options = listOf(
            R.string.clear_today to (today to today.plusDays(1)),
            R.string.clear_old to (LocalDate.of(2000, 1, 1) to WorkLogic.monday(today)),
            R.string.clear_all to (LocalDate.of(2000, 1, 1) to today.plusYears(50)),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_title)
            .setItems(options.map { getString(it.first) }.toTypedArray()) { _, i -> confirmClear(options[i].first, options[i].second) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmClear(title: Int, range: Pair<LocalDate, LocalDate>) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(R.string.clear_note)
            .setPositiveButton(R.string.clear_yes) { _, _ ->
                store.clear(range.first, range.second, zone)
                // Если вы сейчас на работе, система сообщит об этом заново и отсчёт начнётся с этой минуты
                if (store.last() == null) Prefs(this).presence = Presence()
                Zone.start(this)
                render()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
