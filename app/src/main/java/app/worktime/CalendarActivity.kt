package app.worktime

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Месяц клетками: в каждой видны часы, по нажатию открывается день. */
class CalendarActivity : Activity() {
    private val zone get() = ZoneId.systemDefault()
    private var month: YearMonth = YearMonth.now()
    private var selected: LocalDate? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calendar)
        val s = savedInstanceState
        month = YearMonth.parse(s?.getString("month") ?: intent.getStringExtra("month") ?: YearMonth.now().toString())
        selected = if (s != null) s.getString("day")?.let(LocalDate::parse)
        else LocalDate.now(zone).takeIf { YearMonth.from(it) == month }
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnPrev).setOnClickListener { go(month.minusMonths(1)) }
        findViewById<View>(R.id.btnNext).setOnClickListener { go(month.plusMonths(1)) }
        findViewById<View>(R.id.tvMonth).setOnClickListener { chooseMonth() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("month", month.toString())
        outState.putString("day", selected?.toString())
    }

    override fun onResume() { super.onResume(); render() }

    private fun millis(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun text(id: Int, s: String) { findViewById<TextView>(id).text = s }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun go(m: YearMonth) {
        if (m > YearMonth.now()) return
        month = m
        selected = LocalDate.now(zone).takeIf { YearMonth.from(it) == m }
        render()
    }

    private fun days(from: LocalDate, to: LocalDate): List<DayResult> {
        val store = Store.get(this)
        return WorkLogic.days(
            from, to, store.between(millis(from.minusDays(1)), millis(to.plusDays(2))),
            store.edits(), Prefs(this).rules, System.currentTimeMillis(), zone,
        )
    }

    private fun monthName(m: YearMonth, pattern: String) =
        m.format(DateTimeFormatter.ofPattern(pattern, RU)).replaceFirstChar { it.uppercase(RU) }

    /** Весь год списком: быстро перейти к нужному месяцу и сразу видеть часы. */
    private fun chooseMonth() {
        val now = YearMonth.now()
        val last = if (month.year == now.year) now.monthValue else 12
        val all = days(LocalDate.of(month.year, 1, 1), YearMonth.of(month.year, last).atEndOfMonth())
        val items = (1..last).map { n ->
            val min = all.filter { it.date.monthValue == n }.sumOf { it.workedMin }
            monthName(YearMonth.of(month.year, n), "LLLL") + if (min > 0) ":  ${WorkLogic.formatLong(min)}" else ""
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.year_title, month.year, WorkLogic.formatLong(all.sumOf { it.workedMin })))
            .setItems(items.toTypedArray()) { _, i -> go(YearMonth.of(month.year, i + 1)) }
            .setNegativeButton(R.string.close, null)
            .setNeutralButton(getString(R.string.year_prev, month.year - 1)) { _, _ -> go(YearMonth.of(month.year - 1, 12)); chooseMonth() }
            .show()
    }

    private fun render() {
        val today = LocalDate.now(zone)
        val list = days(month.atDay(1), month.atEndOfMonth())
        text(R.id.tvMonth, monthName(month, "LLLL yyyy"))
        text(R.id.tvSum, getString(R.string.month_sum, WorkLogic.formatLong(list.sumOf { it.workedMin })))
        findViewById<View>(R.id.btnNext).apply {
            isEnabled = month < YearMonth.now(); alpha = if (isEnabled) 1f else 0.25f
        }

        val grid = findViewById<LinearLayout>(R.id.grid)
        grid.removeAllViews()
        val before = month.atDay(1).dayOfWeek.value - 1
        for (w in 0 until (before + list.size + 6) / 7) {
            val row = LinearLayout(this)
            for (c in 0..6) {
                val cell = list.getOrNull(w * 7 + c - before)?.let { cell(it, today) } ?: View(this)
                row.addView(cell, LinearLayout.LayoutParams(0, dp(50), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            }
            grid.addView(row)
        }
        renderDay(selected?.let { s -> list.firstOrNull { it.date == s } })
    }

    private fun cell(d: DayResult, today: LocalDate): View {
        val weekend = WorkLogic.isWeekend(d.date)
        val future = d.date.isAfter(today)
        val chosen = d.date == selected
        val worked = d.start != null
        val color = getColor(when {
            chosen -> android.R.color.white
            future -> R.color.outline
            weekend -> R.color.weekend_text
            worked -> R.color.accent_dark
            else -> R.color.muted_strong
        })
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(when {
                chosen && weekend -> R.drawable.cell_chosen_weekend
                chosen -> R.drawable.cell_chosen
                worked && weekend -> R.drawable.cell_weekend
                worked -> R.drawable.cell_work
                d.date == today -> R.drawable.cell_today
                else -> R.drawable.cell_empty
            })
            addView(TextView(context).apply {
                gravity = Gravity.CENTER
                text = d.date.dayOfMonth.toString()
                textSize = 15f
                setTextColor(color)
                if (worked || d.date == today) setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            if (worked) addView(TextView(context).apply {
                gravity = Gravity.CENTER
                text = if (d.missingEnd) "?" else "%d:%02d".format(d.workedMin / 60, d.workedMin % 60)
                textSize = 11f
                setTextColor(if (d.missingEnd && !chosen) getColor(R.color.warn) else color)
            })
            contentDescription = dayTitle(d.date) + if (worked) ", " + WorkLogic.formatLong(d.workedMin) else ""
            if (!future) setOnClickListener { selected = d.date; render() }
        }
    }

    private fun renderDay(d: DayResult?) {
        val card = findViewById<View>(R.id.dayCard)
        findViewById<View>(R.id.tvHint).visibility = if (d == null) View.VISIBLE else View.GONE
        card.visibility = if (d == null) View.GONE else View.VISIBLE
        if (d == null) return
        text(R.id.dayName, dayTitle(d.date))
        text(R.id.daySum, if (d.start == null || d.missingEnd) "" else WorkLogic.formatLong(d.workedMin))
        text(R.id.dayTime, when {
            d.start == null -> getString(R.string.day_empty)
            d.missingEnd -> "${clock(d.start)} – ?"
            d.ongoing -> getString(R.string.until_now, clock(d.start))
            else -> "${clock(d.start)} – ${clock(d.end!!)}"
        })
        val away = d.gaps.sumOf { it.end - it.start } / 60_000
        findViewById<TextView>(R.id.dayAway).apply {
            visibility = if (away > 0) View.VISIBLE else View.GONE
            text = getString(R.string.day_away, WorkLogic.formatLong(away.toInt()))
        }
        fun hour(ms: Long) = (ms - millis(d.date)) / 3_600_000.0
        val start = d.start
        val end = d.end
        val (h0, h1) = WorkLogic.axis(
            start?.let { Math.floor(hour(it)).toInt() }, end?.let { Math.ceil(hour(it)).toInt() },
        )
        fun part(ms: Long) = ((hour(ms) - h0) / (h1 - h0)).toFloat().coerceIn(0f, 1f)
        findViewById<DayBar>(R.id.dayBar).set(
            if (start != null && end != null) part(start) to part(end) else null,
            d.gaps.map { part(it.start) to part(it.end) }, WorkLogic.isWeekend(d.date),
        )
        findViewById<View>(R.id.btnEdit).setOnClickListener {
            val store = Store.get(this)
            val edit = store.edits()[d.date]
            val events = store.between(millis(d.date.minusDays(1)), millis(d.date.plusDays(2)))
            // Для выходного подставляем время по геолокации, даже если он пока не входит в часы
            val full = WorkLogic.day(d.date, events, edit, Prefs(this).rules, System.currentTimeMillis(), zone)
            editDay(full, edit) { render() }
        }
    }
}
