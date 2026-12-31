package app.worktime

import android.Manifest
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Запускает экраны и сохраняет их картинки в build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-420dpi")
class ScreensTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun shot(a: Activity, name: String) {
        val v = a.window.decorView
        val dm = a.resources.displayMetrics
        v.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY),
        )
        v.layout(0, 0, dm.widthPixels, dm.heightPixels)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shotView(v: View, name: String) {
        val w = (340 * v.resources.displayMetrics.density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(3000, View.MeasureSpec.AT_MOST))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun updateIsFound() {
        fun json(name: String) = """{"body":"versionCode=20 versionName=1.5\n\n## 1.5\n- новое","assets":[{"name":"$name","browser_download_url":"https://x/a.apk"}]}"""
        assertEquals(Update.Version(20, "1.5", "https://x/a.apk", "## 1.5\n- новое"), Update.parse(json("WorkTime.apk"), 19))
        assertNull(Update.parse(json("WorkTime.apk"), 20))
        assertNull(Update.parse(json("screens.zip"), 19))
        assertNull(Update.parse("""{"body":"Сборка 12","assets":[]}""", 1))
    }

    @Test fun icon() {
        val b = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        app.getDrawable(R.mipmap.ic_launcher)!!.apply { setBounds(0, 0, 432, 432) }.draw(Canvas(b))
        File("build/screens/8_icon.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun firstRun() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.setupCard).visibility)
        shot(a, "1_first_run")
    }

    @Test fun map() {
        Prefs(app).setPoint(43.238, 76.945)
        val a = Robolectric.buildActivity(MapActivity::class.java).setup().get()
        shot(a, "4_map")
        // Ждём картинки карты; без сети тест всё равно проходит
        // Сначала картинка скачивается в кэш, при следующей отрисовке берётся из него
        repeat(20) { Thread.sleep(500); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); shot(a, "4_map") }
        // Случайная замена места: сначала вопрос, без ответа ничего не меняется
        Prefs(app).setPoint(43.3, 76.945)
        a.findViewById<View>(R.id.btnSave).performClick()
        assertFalse(a.isFinishing)
        assertEquals(43.3, Prefs(app).point!!.first, 0.0)
        val ask = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog
        shotView(ask.window!!.decorView, "7_replace")
        ask.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(a.isFinishing)
        assertEquals(43.238, Prefs(app).point!!.first, 0.0005)
        assertEquals(76.945, Prefs(app).point!!.second, 0.0005)
    }

    @Test fun filledWeekAndSettings() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        Prefs(app).setPoint(43.238, 76.945)
        Prefs(app).wifi = "Office"
        val zone = ZoneId.systemDefault()
        val monday = WorkLogic.monday(LocalDate.now()).minusWeeks(1)
        val store = Store.get(app)
        fun add(d: Long, type: EventType, h: Int, m: Int) =
            assertTrue(store.add(Event(type, monday.plusDays(d).atTime(h, m).atZone(zone).toInstant().toEpochMilli())))
        val i = EventType.ENTER; val o = EventType.EXIT
        add(0, i, 8, 0); add(0, o, 12, 0); add(0, i, 13, 0); add(0, o, 17, 0)
        add(1, i, 7, 56); add(1, o, 17, 4)
        add(2, i, 8, 5); add(2, o, 12, 10); add(2, i, 14, 10); add(2, o, 17, 30)
        add(3, i, 8, 2)
        add(4, i, 8, 1); add(4, o, 16, 40)
        store.setEdit(monday.plusDays(4), DayEdit(end = LocalTime.of(17, 0)))

        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.findViewById<View>(R.id.btnPrev).performClick()
        shot(a, "2_week")
        store.setEdit(monday.plusDays(5), DayEdit(LocalTime.of(10, 0), LocalTime.of(14, 0)))
        a.findViewById<View>(R.id.cardTotal).performClick()
        assertEquals(7, a.findViewById<android.view.ViewGroup>(R.id.rows).childCount)
        a.findViewById<View>(R.id.setupCard).visibility = View.GONE // в тесте нет служб Google
        shot(a, "9_month")
        a.findViewById<View>(R.id.cardTotal).performClick()
        val cal = Robolectric.buildActivity(CalendarActivity::class.java, android.content.Intent().putExtra("month", java.time.YearMonth.from(monday).toString())).setup().get()
        val grid = cal.findViewById<android.view.ViewGroup>(R.id.grid)
        val pos = monday.dayOfMonth + 1 + monday.withDayOfMonth(1).dayOfWeek.value - 1 // среда
        (grid.getChildAt(pos / 7) as android.view.ViewGroup).getChildAt(pos % 7).performClick()
        shot(cal, "10_calendar")
        cal.findViewById<View>(R.id.tvMonth).performClick()
        assertNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog())
        shotView(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView, "11_year")
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        Update.showNews(a)
        shotView(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView, "12_news")
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        store.setEdit(monday.plusDays(5), null)
        shot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "3_settings")

        a.findViewById<android.view.ViewGroup>(R.id.rows).getChildAt(4).performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertEquals("17:00", dialog.findViewById<android.widget.TextView>(R.id.editEnd).text.toString())
        shotView(dialog.window!!.decorView, "5_edit")
        dialog.dismiss()

        val journal = Robolectric.buildActivity(JournalActivity::class.java).setup().get()
        shot(journal, "6_journal")
        val all = store.recent(200)
        assertEquals(13, all.size)
        store.setTime(all.first().id, all.first().time + 60_000)
        assertEquals(all.first().time + 60_000, store.last()!!.time)
        store.delete(all.first().id)
        assertEquals(12, store.recent(200).size)
        store.clear(monday, monday.plusDays(1), zone)
        assertEquals(8, store.recent(200).size)
        assertEquals(1, store.edits().size)
        store.clear(monday, monday.plusDays(7), zone)
        assertTrue(store.recent(200).isEmpty() && store.edits().isEmpty())
    }
}
