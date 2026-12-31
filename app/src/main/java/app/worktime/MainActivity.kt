package app.worktime

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {
    private val zone get() = ZoneId.systemDefault()
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")
    private val ru = Locale("ru")
    private var weekShift = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 20_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        weekShift = savedInstanceState?.getLong("week") ?: 0
        findViewById<View>(R.id.btnSettings).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        findViewById<View>(R.id.btnPrev).setOnClickListener { weekShift--; render() }
        findViewById<View>(R.id.btnNext).setOnClickListener { if (weekShift < 0) { weekShift++; render() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("week", weekShift)
    }

    override fun onResume() {
        super.onResume()
        Zone.start(this) { if (!isDestroyed) renderSetup() }
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun millis(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun clock(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(hhmm)
    private fun text(id: Int, s: String) { findViewById<TextView>(id).text = s }

    private fun render() {
        renderSetup()
        val now = System.currentTimeMillis()
        val today = LocalDate.now(zone)
        val store = Store.get(this)
        val rules = Prefs(this).rules
        val edits = store.edits()

        val monday = WorkLogic.monday(today).plusWeeks(weekShift)
        // День запаса с обеих сторон: смена могла перейти через полночь
        val week = WorkLogic.week(monday, store.between(millis(monday.minusDays(1)), millis(monday.plusDays(7))), edits, rules, now, zone)
        val t = WorkLogic.day(today, store.between(millis(today.minusDays(1)), millis(today.plusDays(1))), edits[today], rules, now, zone)

        text(R.id.tvToday, WorkLogic.formatShort(t.workedMin))
        text(R.id.tvTodayNote, when {
            t.start == null -> getString(R.string.today_none)
            t.ongoing -> getString(R.string.today_in, clock(t.start))
            t.end != null -> getString(R.string.today_out, clock(t.end))
            else -> getString(R.string.today_in, clock(t.start))
        })
        text(R.id.tvWeek, WorkLogic.formatShort(week.sumOf { it.workedMin }))
        val range = weekRange(monday)
        text(R.id.tvWeekNote, if (weekShift == 0L) getString(R.string.week_days) else range)
        text(R.id.tvRange, range)
        findViewById<View>(R.id.btnNext).apply { isEnabled = weekShift < 0; alpha = if (weekShift < 0) 1f else 0.25f }

        val done = week.filter { it.start != null && it.end != null }
        fun hour(d: LocalDate, ms: Long) = (ms - millis(d)) / 3_600_000.0
        val (h0, h1) = WorkLogic.axis(
            done.minOfOrNull { Math.floor(hour(it.date, it.start!!)).toInt() },
            done.maxOfOrNull { Math.ceil(hour(it.date, it.end!!)).toInt() },
        )
        listOf(R.id.ax0, R.id.ax1, R.id.ax2, R.id.ax3, R.id.ax4).forEachIndexed { i, id ->
            text(id, "%02d:00".format(h0 + (h1 - h0) / 4 * i))
        }

        val rows = findViewById<ViewGroup>(R.id.rows)
        while (rows.childCount < 5) layoutInflater.inflate(R.layout.row_day, rows, true)
        week.forEachIndexed { i, d ->
            val row = rows.getChildAt(i)
            fun part(ms: Long) = ((hour(d.date, ms) - h0) / (h1 - h0)).toFloat().coerceIn(0f, 1f)
            row.findViewById<TextView>(R.id.rowDay).text = resources.getStringArray(R.array.days)[i]
            val time = when {
                d.start == null -> "–"
                d.missingEnd -> "${clock(d.start)} – ?"
                d.ongoing -> getString(R.string.until_now, clock(d.start))
                else -> "${clock(d.start)} – ${clock(d.end!!)}"
            }
            row.findViewById<TextView>(R.id.rowTime).text = if (d.edited) getString(R.string.edited, time) else time
            row.findViewById<TextView>(R.id.rowSum).apply {
                text = when {
                    d.start == null -> ""
                    d.missingEnd -> getString(R.string.set_end)
                    else -> WorkLogic.formatLong(d.workedMin)
                }
                setTextColor(getColor(if (d.missingEnd) R.color.danger else R.color.ink))
            }
            row.findViewById<DayBar>(R.id.rowBar).set(
                if (d.start != null && d.end != null) part(d.start) to part(d.end) else null,
                d.gaps.map { part(it.start) to part(it.end) },
            )
            row.isEnabled = !d.date.isAfter(today)
            row.setOnClickListener { editDay(d, edits[d.date]) }
        }
    }

    private fun weekRange(monday: LocalDate): String {
        val friday = monday.plusDays(4)
        val full = DateTimeFormatter.ofPattern("d MMMM", ru)
        return if (monday.month == friday.month) "${monday.dayOfMonth}–${friday.format(full)}"
        else "${monday.format(full)} – ${friday.format(full)}"
    }

    // ---------- Ручная правка дня ----------

    private fun editDay(d: DayResult, edit: DayEdit?) {
        val start = d.start?.let(::clock) ?: "–"
        val end = if (d.end != null && !d.ongoing) clock(d.end) else "–"
        val items = mutableListOf(getString(R.string.edit_start, start), getString(R.string.edit_end, end))
        if (d.edited) items += getString(R.string.edit_reset)
        AlertDialog.Builder(this)
            .setTitle(d.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", ru)).replaceFirstChar { it.uppercase(ru) })
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> pick(d.start, 8) { save(d, DayEdit(it, edit?.end)) }
                    1 -> pick(d.end, 17) { save(d, DayEdit(edit?.start, it)) }
                    else -> { Store.get(this).setEdit(d.date, null); render() }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun pick(current: Long?, hour: Int, ok: (LocalTime) -> Unit) {
        val t = current?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() } ?: LocalTime.of(hour, 0)
        TimePickerDialog(this, { _, h, m -> ok(LocalTime.of(h, m)) }, t.hour, t.minute, true).show()
    }

    private fun save(d: DayResult, edit: DayEdit) {
        fun local(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() }
        val s = edit.start ?: local(d.start)
        val e = edit.end ?: if (d.ongoing) null else local(d.end)
        if (s != null && e != null && !e.isAfter(s)) {
            Toast.makeText(this, R.string.edit_wrong, Toast.LENGTH_LONG).show()
            return
        }
        Store.get(this).setEdit(d.date, edit)
        render()
    }

    // ---------- Первая настройка: по одному шагу за раз ----------

    private fun renderSetup() {
        val card = findViewById<View>(R.id.setupCard)
        val (title, note, action) = when {
            !Zone.hasFine(this) -> Triple(R.string.step1_title, R.string.step1_note) { askLocation() }
            !Zone.hasBackground(this) -> Triple(R.string.step2_title, R.string.step2_note) { askBackground() }
            Prefs(this).point == null -> Triple(R.string.step3_title, R.string.step3_note) {
                startActivity(Intent(this, MapActivity::class.java))
            }
            !Zone.locationOn(this) -> Triple(R.string.step4_title, R.string.step4_note) {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            Prefs(this).fenceError != 0 -> Triple(R.string.step5_title, R.string.step5_note) {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            else -> { card.visibility = View.GONE; return }
        }
        card.visibility = View.VISIBLE
        text(R.id.setupTitle, getString(title))
        text(R.id.setupNote, getString(note, Prefs(this).fenceError))
        findViewById<View>(R.id.setupButton).setOnClickListener { action() }
    }

    private fun askLocation() {
        val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(list.toTypedArray(), 1)
    }

    private fun askBackground() = requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isEmpty()) return
        val key = if (requestCode == 1) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.ACCESS_BACKGROUND_LOCATION
        val denied = if (requestCode == 1) !Zone.hasFine(this) else !Zone.hasBackground(this)
        // Отказ «навсегда»: система больше не покажет запрос, ведём в настройки приложения
        if (denied && !shouldShowRequestPermissionRationale(key)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        Zone.start(this)
        renderSetup()
    }
}
