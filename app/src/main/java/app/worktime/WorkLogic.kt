package app.worktime

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Правила подсчёта. Здесь нет ничего от Android, поэтому всё проверяется обычными тестами. */

enum class EventType { ENTER, EXIT }

data class Event(val type: EventType, val time: Long, val id: Long = 0)

/** Отрезок времени в зоне. end == null: выхода в журнале нет. */
data class Visit(val start: Long, val end: Long?, val open: Boolean = false)

data class DayEdit(val start: LocalTime? = null, val end: LocalTime? = null)

data class Gap(val start: Long, val end: Long)

data class Rules(
    val lunchMin: Int = 60,
    val deductLunch: Boolean = false,
    /** Считать выходные по геолокации. Иначе только те, что добавлены вручную. */
    val autoWeekend: Boolean = false,
)

data class DayResult(
    val date: LocalDate,
    val start: Long? = null,
    val end: Long? = null,
    /** Прямо сейчас на работе */
    val ongoing: Boolean = false,
    /** Приход есть, а ухода нет: нужно указать вручную */
    val missingEnd: Boolean = false,
    val edited: Boolean = false,
    val gaps: List<Gap> = emptyList(),
    val workedMin: Int = 0,
)

object WorkLogic {
    private const val MIN = 60_000L
    /** Выход короче этого считаем скачком GPS */
    const val JITTER = 5 * MIN
    /** Одиночный заход короче этого: просто прошёл мимо */
    const val PASS_BY = 5 * MIN
    /** Дольше подряд на работе не бывают: значит, выход потерялся */
    const val MAX_SHIFT = 16 * 60 * MIN

    /** События входа и выхода превращаем в отрезки «был на месте». */
    fun visits(events: List<Event>, now: Long): List<Visit> {
        val out = mutableListOf<Visit>()
        var cur: Long? = null
        for (e in events.sortedBy { it.time }) {
            // Отбрасываем секунды, чтобы 08:00–17:00 всегда давало ровно 9 часов
            val t = e.time / MIN * MIN
            val c = cur
            when (e.type) {
                EventType.ENTER ->
                    if (c == null) cur = t
                    else if (t - c > MAX_SHIFT) { out += Visit(c, null); cur = t }
                EventType.EXIT ->
                    if (c != null) {
                        out += Visit(c, if (t - c > MAX_SHIFT) null else t)
                        cur = null
                    }
            }
        }
        cur?.let {
            val n = now / MIN * MIN
            out += if (n - it > MAX_SHIFT) Visit(it, null) else Visit(it, maxOf(n, it), open = true)
        }
        return out
    }

    /** Склеиваем скачки GPS и убираем случайные проходы мимо работы. */
    fun clean(visits: List<Visit>, lunchMs: Long): List<Visit> {
        val merged = mutableListOf<Visit>()
        for (v in visits) {
            val last = merged.lastOrNull()
            if (last?.end != null && v.start - last.end <= JITTER) merged[merged.lastIndex] = Visit(last.start, v.end, v.open)
            else merged += v
        }
        return merged.filterIndexed { i, v ->
            val end = v.end
            if (v.open || end == null || end - v.start >= PASS_BY) return@filterIndexed true
            val before = merged.getOrNull(i - 1)?.end?.let { v.start - it }
            val after = merged.getOrNull(i + 1)?.let { it.start - end }
            // Рядом есть работа: это часть дня, а не проход мимо
            (before != null && before <= lunchMs) || (after != null && after <= lunchMs)
        }
    }

    fun day(date: LocalDate, events: List<Event>, edit: DayEdit?, rules: Rules, now: Long, zone: ZoneId): DayResult {
        val lunchMs = rules.lunchMin * MIN
        val visits = clean(
            visits(events, now).filter { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() == date },
            lunchMs,
        )
        fun at(t: LocalTime) = date.atTime(t).atZone(zone).toInstant().toEpochMilli()

        val start = edit?.start?.let(::at) ?: visits.firstOrNull()?.start ?: return DayResult(date)
        val last = visits.lastOrNull()
        val end = edit?.end?.let(::at) ?: last?.end
        val edited = edit?.start != null || edit?.end != null
        if (end == null) return DayResult(date, start, missingEnd = true, edited = edited)

        val gaps = visits.zipWithNext().mapNotNull { (a, b) ->
            val s = maxOf(a.end ?: return@mapNotNull null, start)
            val e = minOf(b.start, end)
            if (e > s) Gap(s, e) else null
        }
        val span = maxOf(0L, end - start)
        val away = gaps.sumOf { it.end - it.start }
        val worked = maxOf(0L, span - deduction(span, away, lunchMs, rules.deductLunch))
        return DayResult(
            date, start, end,
            ongoing = last?.open == true && edit?.end == null,
            edited = edited, gaps = gaps, workedMin = (worked / MIN).toInt(),
        )
    }

    /**
     * Сколько вычесть из дня.
     * Обед входит в рабочее время: вычитаем только отсутствие сверх обеда.
     * Обед вычитается: снимаем его, даже если обедали на месте. Делаем это плавно после
     * четвёртого часа, чтобы короткий день не терял час зря, а счётчик не прыгал назад.
     */
    fun deduction(span: Long, away: Long, lunch: Long, deductLunch: Boolean): Long =
        if (deductLunch) maxOf(away, (span - 4 * 60 * MIN).coerceIn(0L, lunch))
        else maxOf(0L, away - lunch)

    fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun isWeekend(date: LocalDate) = date.dayOfWeek >= DayOfWeek.SATURDAY

    /** Входит ли день в часы: будни всегда, выходной по правилу или если добавлен вручную. */
    fun counts(date: LocalDate, edit: DayEdit?, rules: Rules) = !isWeekend(date) || rules.autoWeekend || edit != null

    /** Каждый день от from до to включительно. Выходной, который не входит в часы, остаётся пустым. */
    fun days(from: LocalDate, to: LocalDate, events: List<Event>, edits: Map<LocalDate, DayEdit>, rules: Rules, now: Long, zone: ZoneId): List<DayResult> {
        fun ms(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { d ->
            if (!counts(d, edits[d], rules)) return@map DayResult(d)
            // Берём записи с запасом в день: смена могла перейти через полночь
            val a = ms(d.minusDays(1))
            val b = ms(d.plusDays(2))
            day(d, events.filter { it.time in a until b }, edits[d], rules, now, zone)
        }.toList()
    }

    fun week(monday: LocalDate, events: List<Event>, edits: Map<LocalDate, DayEdit>, rules: Rules, now: Long, zone: ZoneId) =
        days(monday, monday.plusDays(6), events, edits, rules, now, zone)

    fun monthMinutes(month: YearMonth, events: List<Event>, edits: Map<LocalDate, DayEdit>, rules: Rules, now: Long, zone: ZoneId) =
        days(month.atDay(1), month.atEndOfMonth(), events, edits, rules, now, zone).sumOf { it.workedMin }

    fun formatLong(min: Int): String = when {
        min < 60 -> "$min мин"
        min % 60 == 0 -> "${min / 60} ч"
        else -> "%d ч %02d мин".format(min / 60, min % 60)
    }

    fun formatShort(min: Int): String = if (min < 60) formatLong(min) else formatLong(min).replace("мин", "м")

    /** Границы шкалы: обычно 7–19, но расширяем, если день выходит за них. Шаг подписей всегда целый. */
    fun axis(firstHour: Int?, lastHour: Int?): Pair<Int, Int> {
        var a = minOf(7, firstHour ?: 7)
        var b = maxOf(19, lastHour ?: 19).coerceAtMost(24)
        while ((b - a) % 4 != 0) if (b < 24) b++ else a--
        return a to b
    }

    fun parseCoordinates(text: String): Pair<Double, Double>? {
        val num = """(-?\d{1,3}(?:[.,]\d+)?)"""
        val m = Regex("""^[\s(]*$num°?\s*[,;\s]\s*$num°?[\s)]*$""").find(text) ?: return null
        val lat = m.groupValues[1].replace(',', '.').toDouble()
        val lon = m.groupValues[2].replace(',', '.').toDouble()
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
    }
}
