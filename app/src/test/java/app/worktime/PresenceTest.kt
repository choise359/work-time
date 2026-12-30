package app.worktime

import org.junit.Assert.*
import org.junit.Test

class PresenceTest {
    @Test fun normalDay() {
        val a = Presence().onGeoEnter(1); assertEquals(Event(EventType.ENTER, 1), a.event); assertNull(a.checkInMin)
        val b = a.state.onGeoExit(9, false); assertEquals(Event(EventType.EXIT, 9), b.event); assertEquals(Presence(), b.state)
    }
    @Test fun wifiBeatsWrongGps() {
        val s = Presence(geoInside = true).onGeoExit(5, true)
        assertNull(s.event); assertTrue(s.state.wifiHold); assertNotNull(s.checkInMin)
        // ушёл по-настоящему: время берётся из первой пропажи сети
        val lost = s.state.onCheck(20, false); assertNull(lost.event); assertNotNull(lost.checkInMin)
        assertEquals(Event(EventType.EXIT, 20), lost.state.onCheck(25, false).event)
    }
    @Test fun wifiAloneIsEnoughToArrive() {
        val s = Presence().onWifi(3, true); assertEquals(Event(EventType.ENTER, 3), s.event)
        assertNull(s.state.onWifi(4, true).event)
    }
    @Test fun shortWifiDropIsForgiven() {
        val s = Presence(wifiHold = true).onCheck(10, false).state.onCheck(15, true)
        assertNull(s.event); assertEquals(0L, s.state.lostAt)
    }
    @Test fun foreignWifiMeansNothing() = assertEquals(Presence.Step(Presence()), Presence().onWifi(1, false))
    @Test fun checkStopsWhenGpsConfirms() {
        val s = Presence(wifiHold = true).onGeoEnter(7).state
        assertNull(s.onCheck(8, false).event); assertNull(s.onCheck(8, false).checkInMin)
    }
}
