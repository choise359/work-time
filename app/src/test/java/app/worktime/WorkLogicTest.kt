package app.worktime

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class WorkLogicTest {
    private val z = ZoneId.of("Asia/Almaty")
    private val mon = LocalDate.of(2026, 12, 14)
    private fun t(h: Int, m: Int = 0, d: LocalDate = mon, s: Int = 0) = d.atTime(h, m, s).atZone(z).toInstant().toEpochMilli()
    private fun i(h: Int, m: Int = 0, d: LocalDate = mon, s: Int = 0) = Event(EventType.ENTER, t(h, m, d, s))
    private fun o(h: Int, m: Int = 0, d: LocalDate = mon, s: Int = 0) = Event(EventType.EXIT, t(h, m, d, s))
    private val later = t(12, 0, mon.plusDays(20))
    private fun day(vararg e: Event, now: Long = later, edit: DayEdit? = null, rules: Rules = Rules()) =
        WorkLogic.day(mon, e.toList(), edit, rules, now, z)

    @Test fun plainDay() = assertEquals(540, day(i(8), o(17)).workedMin)
    @Test fun secondsDoNotStealMinute() = assertEquals(540, day(i(8, s = 50), o(17, s = 5)).workedMin)

    @Test fun lunchOutsideCounts() {
        val d = day(i(8), o(12), i(13), o(17))
        assertEquals(540, d.workedMin); assertEquals(1, d.gaps.size)
    }
    @Test fun extraAbsenceIsDeducted() = assertEquals(480, day(i(8), o(12), i(14), o(17)).workedMin)
    @Test fun severalAbsencesShareOneLunch() = assertEquals(510, day(i(8), o(10), i(10, 40), o(12), i(12, 50), o(17)).workedMin)

    @Test fun deductLunchOption() {
        val r = Rules(60, true)
        assertEquals(480, day(i(8), o(17), rules = r).workedMin)
        assertEquals(480, day(i(8), o(12), i(13), o(17), rules = r).workedMin)
        assertEquals(420, day(i(8), o(12), i(14), o(17), rules = r).workedMin)
        assertEquals(180, day(i(8), o(11), rules = r).workedMin)
    }
    @Test fun counterNeverGoesBack() {
        for (dl in listOf(false, true)) {
            var prev = 0
            for (m in 0..600) {
                val w = day(i(8), now = t(8) + m * 60_000L, rules = Rules(60, dl)).workedMin
                assertTrue(w >= prev); prev = w
            }
        }
    }

    @Test fun gpsJumpIsGlued() {
        val d = day(i(8), o(8, 3), i(8, 7), o(17))
        assertEquals(540, d.workedMin); assertTrue(d.gaps.isEmpty())
    }
    @Test fun walkingPastInEvening() {
        val d = day(i(8), o(17), i(20), o(20, 2))
        assertEquals(t(17), d.end); assertEquals(540, d.workedMin)
    }
    @Test fun walkingPastOnly() = assertNull(day(i(20), o(20, 2)).start)
    @Test fun shortVisitNextToWorkIsKept() = assertEquals(t(8), day(i(8), o(8, 3), i(8, 12), o(17)).start)

    @Test fun repeatedEventsAreHarmless() =
        assertEquals(t(17), day(i(8), i(9), i(10), o(17), o(18), o(19)).end)

    @Test fun ongoing() {
        val d = day(i(8, 2), now = t(14, 20))
        assertTrue(d.ongoing); assertEquals(378, d.workedMin)
    }
    @Test fun outNow() {
        val d = day(i(8), o(12), now = t(12, 30))
        assertFalse(d.ongoing); assertEquals(240, d.workedMin)
    }
    @Test fun lostExit() {
        val d = day(i(8), i(8, d = mon.plusDays(1)))
        assertTrue(d.missingEnd); assertEquals(0, d.workedMin)
        assertEquals(540, day(i(8), edit = DayEdit(end = LocalTime.of(17, 0))).workedMin)
    }
    @Test fun manualDay() {
        assertEquals(540, day(edit = DayEdit(LocalTime.of(8, 0), LocalTime.of(17, 0))).workedMin)
        val d = day(i(8, 20), o(12), i(14), o(17), edit = DayEdit(start = LocalTime.of(8, 0)))
        assertEquals(480, d.workedMin); assertTrue(d.edited)
    }

    @Test fun weekSum() {
        val ev = (0L..6L).flatMap { listOf(i(8, d = mon.plusDays(it)), o(17, d = mon.plusDays(it))) }
        val w = WorkLogic.week(mon, ev, emptyMap(), Rules(), later, z)
        assertEquals(5, w.size); assertEquals(45 * 60, w.sumOf { it.workedMin })
        assertEquals(mon, WorkLogic.monday(mon.plusDays(6)))
        val auto = WorkLogic.week(mon, ev, emptyMap(), Rules(autoWeekend = true), later, z)
        assertEquals(7, auto.size); assertEquals(63 * 60, auto.sumOf { it.workedMin })
        val sat = mapOf(mon.plusDays(5) to DayEdit(LocalTime.of(10, 0), LocalTime.of(14, 0)))
        val withSat = WorkLogic.week(mon, ev, sat, Rules(), later, z)
        assertEquals(6, withSat.size); assertEquals(49 * 60, withSat.sumOf { it.workedMin })
    }
    @Test fun monthSum() {
        // декабрь 2026: 23 будних дня; 30 ноября и 1 января в сумму не попадают
        val first = LocalDate.of(2026, 11, 30)
        val ev = (0L..32L).flatMap { listOf(i(8, d = first.plusDays(it)), o(17, d = first.plusDays(it))) }
        val end = t(12, 0, LocalDate.of(2027, 1, 15)); val dec = YearMonth.of(2026, 12)
        assertEquals(23 * 540, WorkLogic.monthMinutes(dec, ev, emptyMap(), Rules(), end, z))
        assertEquals(31 * 540, WorkLogic.monthMinutes(dec, ev, emptyMap(), Rules(autoWeekend = true), end, z))
    }
    @Test fun formats() {
        assertEquals("9 ч", WorkLogic.formatLong(540)); assertEquals("9 ч 08 мин", WorkLogic.formatLong(548))
        assertEquals("33 ч 51 м", WorkLogic.formatShort(2031)); assertEquals("0 мин", WorkLogic.formatLong(0)); assertEquals("0 мин", WorkLogic.formatShort(0))
    }
    @Test fun axis() {
        assertEquals(7 to 19, WorkLogic.axis(8, 18)); assertEquals(7 to 19, WorkLogic.axis(null, null))
        assertEquals(6 to 22, WorkLogic.axis(6, 20)); assertEquals(0 to 24, WorkLogic.axis(3, 24))
    }
    @Test fun coordinates() {
        assertEquals(43.238 to 76.945, WorkLogic.parseCoordinates("43.238, 76.945"))
        assertEquals(43.238 to 76.945, WorkLogic.parseCoordinates("43,238, 76,945"))
        assertEquals(43.238 to 76.945, WorkLogic.parseCoordinates("(43.238 76.945)"))
        assertNull(WorkLogic.parseCoordinates("Алматы")); assertNull(WorkLogic.parseCoordinates("143.2, 76.9"))
    }
}
