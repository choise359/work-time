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
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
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
        findViewById<View>(R.id.updateBanner).setOnClickListener { Update.tap(this) }
        findViewById<View>(R.id.cardTotal).setOnClickListener {
            Prefs(this).apply { showMonth = !showMonth }
            render()
        }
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
        Update.listener = ::renderUpdate
        Update.resume(this)
        renderUpdate()
        Update.checkQuietly(this)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        Update.listener = null
        super.onPause()
    }

    private fun renderUpdate() {
        val banner = findViewById<TextView>(R.id.updateBanner)
        banner.text = Update.text(this)
        banner.visibility = if (banner.text.isNullOrEmpty()) View.GONE else View.VISIBLE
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
        val weekEvents = store.between(millis(monday.minusDays(1)), millis(monday.plusDays(8)))
        val week = WorkLogic.week(monday, weekEvents, edits, rules, now, zone)
        val t = WorkLogic.day(today, store.between(millis(today.minusDays(1)), millis(today.plusDays(1))), edits[today], rules, now, zone)

        text(R.id.tvToday, WorkLogic.formatShort(if (WorkLogic.counts(today, edits[today], rules)) t.workedMin else 0))
        text(R.id.tvTodayNote, when {
            !WorkLogic.counts(today, edits[today], rules) -> getString(R.string.today_weekend)
            t.start == null -> getString(R.string.today_none)
            t.ongoing -> getString(R.string.today_in, clock(t.start))
            t.end != null -> getString(R.string.today_out, clock(t.end))
            else -> getString(R.string.today_in, clock(t.start))
        })
        val range = weekRange(monday)
        if (Prefs(this).showMonth) {
            // Неделя на стыке месяцев относится к тому, где большинство её будней
            val month = YearMonth.from(if (weekShift == 0L) today else monday.plusDays(2))
            val events = store.between(millis(month.atDay(1).minusDays(1)), millis(month.atEndOfMonth().plusDays(2)))
            text(R.id.tvTotalTitle, getString(R.string.month))
            text(R.id.tvWeek, WorkLogic.formatShort(WorkLogic.monthMinutes(month, events, edits, rules, now, zone)))
            text(R.id.tvWeekNote, month.format(DateTimeFormatter.ofPattern("LLLL yyyy", ru)))
        } else {
            text(R.id.tvTotalTitle, getString(R.string.week))
            text(R.id.tvWeek, WorkLogic.formatShort(week.sumOf { it.workedMin }))
            text(R.id.tvWeekNote, range)
        }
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
        while (rows.childCount < week.size) layoutInflater.inflate(R.layout.row_day, rows, true)
        week.forEachIndexed { i, d ->
            val row = rows.getChildAt(i)
            fun part(ms: Long) = ((hour(d.date, ms) - h0) / (h1 - h0)).toFloat().coerceIn(0f, 1f)
            val weekend = WorkLogic.isWeekend(d.date)
            row.findViewById<TextView>(R.id.rowDay).apply {
                text = resources.getStringArray(R.array.days)[i]
                setTextColor(getColor(if (weekend) R.color.weekend_text else R.color.ink))
            }
            val time = when {
                d.start == null -> "–"
                d.missingEnd -> "${clock(d.start)} – ?"
                d.ongoing -> getString(R.string.until_now, clock(d.start))
                else -> "${clock(d.start)} – ${clock(d.end!!)}"
            }
            row.findViewById<TextView>(R.id.rowTime).text = time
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
                weekend,
            )
            row.isEnabled = !d.date.isAfter(today)
            row.findViewById<ImageView>(R.id.rowEdit).apply {
                visibility = if (row.isEnabled) View.VISIBLE else View.INVISIBLE
                // Синий карандаш: время указано вручную
                setColorFilter(getColor(if (d.edited) R.color.accent else R.color.muted))
                contentDescription = getString(if (d.edited) R.string.edited else R.string.edit)
            }
            row.setOnClickListener {
                // У выходного, который не вошёл в часы, показываем время по геолокации как подсказку
                val full = if (weekend) WorkLogic.day(d.date, weekEvents, edits[d.date], rules, now, zone) else d
                editDay(full, edits[d.date])
            }
        }
    }

    private fun weekRange(monday: LocalDate): String {
        val sunday = monday.plusDays(6)
        val full = DateTimeFormatter.ofPattern("d MMMM", ru)
        return if (monday.month == sunday.month) "${monday.dayOfMonth}–${sunday.format(full)}"
        else "${monday.format(full)} – ${sunday.format(full)}"
    }

    // ---------- Ручная правка дня ----------

    private fun title(d: LocalDate) =
        d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", ru)).replaceFirstChar { it.uppercase(ru) }

    private fun editDay(d: DayResult, edit: DayEdit?) {
        val view = layoutInflater.inflate(R.layout.edit_day, null)
        // Храним только то, что человек изменил сам: остальное продолжает считаться по геолокации
        var start = edit?.start
        var end = edit?.end
        fun local(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() }
        fun shownStart() = start ?: local(d.start)
        fun shownEnd() = end ?: if (d.ongoing) null else local(d.end)
        fun show() {
            view.findViewById<TextView>(R.id.editStart).text = shownStart()?.format(hhmm) ?: "–:–"
            view.findViewById<TextView>(R.id.editEnd).text =
                shownEnd()?.format(hhmm) ?: if (d.ongoing) getString(R.string.now) else "–:–"
        }
        view.findViewById<View>(R.id.boxStart).setOnClickListener { pick(shownStart() ?: LocalTime.of(8, 0)) { start = it; show() } }
        view.findViewById<View>(R.id.boxEnd).setOnClickListener { pick(shownEnd() ?: LocalTime.of(17, 0)) { end = it; show() } }
        show()
        val builder = AlertDialog.Builder(this)
            .setTitle(title(d.date))
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
        if (d.edited) builder.setNeutralButton(R.string.edit_reset) { _, _ -> Store.get(this).setEdit(d.date, null); render() }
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
                val edited = if (WorkLogic.isWeekend(d.date)) DayEdit(s, e) else DayEdit(start, end)
                Store.get(this).setEdit(d.date, edited)
                dialog.dismiss()
                render()
            }
        }
    }

    private fun pick(t: LocalTime, ok: (LocalTime) -> Unit) =
        TimePickerDialog(this, { _, h, m -> ok(LocalTime.of(h, m)) }, t.hour, t.minute, true).show()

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
