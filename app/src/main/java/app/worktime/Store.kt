package app.worktime

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.LocalTime

/** Журнал событий и ручные правки. Всё лежит только на телефоне. */
class Store private constructor(context: Context) : SQLiteOpenHelper(context, "worktime.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE event(id INTEGER PRIMARY KEY, type TEXT NOT NULL, time INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX event_time ON event(time)")
        db.execSQL("CREATE TABLE edit(day TEXT PRIMARY KEY, start_min INTEGER, end_min INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Записывает событие. false: оно повторяет предыдущее и ничего не меняет. */
    @Synchronized
    fun add(e: Event): Boolean {
        val last = last()
        if (last == null && e.type == EventType.EXIT) return false
        if (last != null && last.type == e.type && (e.type == EventType.EXIT || e.time - last.time < WorkLogic.MAX_SHIFT)) return false
        writableDatabase.insertOrThrow("event", null, ContentValues().apply {
            put("type", e.type.name); put("time", e.time)
        })
        return true
    }

    fun last(): Event? = query("ORDER BY time DESC, id DESC LIMIT 1").firstOrNull()

    fun recent(n: Int): List<Event> = query("ORDER BY time DESC, id DESC LIMIT $n")

    fun between(from: Long, to: Long): List<Event> = query("WHERE time >= $from AND time < $to ORDER BY time, id")

    private fun query(tail: String): List<Event> =
        readableDatabase.rawQuery("SELECT type, time FROM event $tail", null).use { c ->
            buildList { while (c.moveToNext()) add(Event(EventType.valueOf(c.getString(0)), c.getLong(1))) }
        }

    fun edits(): Map<LocalDate, DayEdit> =
        readableDatabase.rawQuery("SELECT day, start_min, end_min FROM edit", null).use { c ->
            fun time(i: Int) = if (c.isNull(i)) null else LocalTime.of(c.getInt(i) / 60, c.getInt(i) % 60)
            buildMap { while (c.moveToNext()) put(LocalDate.parse(c.getString(0)), DayEdit(time(1), time(2))) }
        }

    fun setEdit(day: LocalDate, edit: DayEdit?) {
        if (edit == null || (edit.start == null && edit.end == null)) {
            writableDatabase.delete("edit", "day = ?", arrayOf(day.toString()))
            return
        }
        fun LocalTime?.min() = this?.let { it.hour * 60 + it.minute }
        writableDatabase.replaceOrThrow("edit", null, ContentValues().apply {
            put("day", day.toString()); put("start_min", edit.start.min()); put("end_min", edit.end.min())
        })
    }

    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
