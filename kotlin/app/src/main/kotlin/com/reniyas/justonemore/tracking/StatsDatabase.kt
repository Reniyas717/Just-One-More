package com.reniyas.justonemore

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

internal data class ContentTotal(
    val seen: Long = 0,
    val stayed: Long = 0,
    val milliseconds: Long = 0,
    val likes: Long = 0,
    val posts: Long = 0
)

internal data class AppTotal(
    val usage: UsageTotal = UsageTotal(),
    val content: ContentTotal = ContentTotal()
)

internal data class DayUsage(
    val day: LocalDate,
    val milliseconds: Long?,
    val seen: Long = 0L,
    val likes: Long = 0L,
    val posts: Long = 0L
)

internal data class DailyAppStat(
    val day: LocalDate,
    val app: TrackedApp,
    val seen: Long = 0,
    val likes: Long = 0,
    val milliseconds: Long = 0
)

internal class StatsDatabase private constructor(context: Context, name: String) :
    SQLiteOpenHelper(context, name, null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE usage (
                day TEXT NOT NULL, app TEXT NOT NULL,
                milliseconds INTEGER NOT NULL, longest INTEGER NOT NULL,
                collected INTEGER NOT NULL, PRIMARY KEY (day, app)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE content (
                day TEXT NOT NULL, app TEXT NOT NULL,
                seen INTEGER NOT NULL DEFAULT 0, stayed INTEGER NOT NULL DEFAULT 0,
                milliseconds INTEGER NOT NULL DEFAULT 0, likes INTEGER NOT NULL DEFAULT 0, posts INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (day, app)
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion in 1..2 && newVersion == 3)
        if (oldVersion < 2) db.execSQL("ALTER TABLE content ADD COLUMN likes INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE content ADD COLUMN posts INTEGER NOT NULL DEFAULT 0")
    }

    fun saveUsage(totals: Map<LocalDate, Map<TrackedApp, UsageTotal>>, collected: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((day, apps) in totals) for ((app, total) in apps) {
                val values = ContentValues().apply {
                    put("day", day.toString())
                    put("app", app.name)
                    put("milliseconds", total.milliseconds)
                    put("longest", total.longest)
                    put("collected", collected)
                }
                db.insertWithOnConflict("usage", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                db.update(
                    "usage", values, "day = ? AND app = ? AND collected < ?",
                    arrayOf(day.toString(), app.name, collected.toString())
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addContent(day: LocalDate, app: TrackedApp, count: ContentTotal) {
        if (count == ContentTotal()) return
        val db = writableDatabase
        val values = ContentValues().apply {
            put("day", day.toString())
            put("app", app.name)
        }
        db.beginTransaction()
        try {
            db.insertWithOnConflict("content", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            db.execSQL(
                """
                UPDATE content SET seen = seen + ?, stayed = stayed + ?, milliseconds = milliseconds + ?,
                    likes = likes + ?, posts = posts + ?
                WHERE day = ? AND app = ?
                """.trimIndent(),
                arrayOf<Any>(count.seen, count.stayed, count.milliseconds, count.likes, count.posts, day.toString(), app.name)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun totals(from: LocalDate, until: LocalDate): Map<TrackedApp, AppTotal> {
        val args = arrayOf(from.toString(), until.toString())
        val db = readableDatabase
        val results = mutableMapOf<TrackedApp, AppTotal>()
        db.rawQuery(
            "SELECT app, SUM(milliseconds), MAX(longest) FROM usage WHERE day BETWEEN ? AND ? GROUP BY app",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val app = TrackedApp.valueOf(cursor.getString(0))
                results[app] = AppTotal(usage = UsageTotal(cursor.getLong(1), cursor.getLong(2)))
            }
        }
        db.rawQuery(
            """
            SELECT app, SUM(seen), SUM(stayed), SUM(milliseconds), SUM(likes), SUM(posts)
            FROM content WHERE day BETWEEN ? AND ? GROUP BY app
            """.trimIndent(),
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val app = TrackedApp.valueOf(cursor.getString(0))
                results[app] = (results[app] ?: AppTotal()).copy(
                    content = ContentTotal(cursor.getLong(1), cursor.getLong(2), cursor.getLong(3), cursor.getLong(4), cursor.getLong(5))
                )
            }
        }
        return results
    }

    fun week(app: TrackedApp, today: LocalDate): List<DayUsage> {
        val first = today.minusDays(6)
        val recorded = mutableMapOf<LocalDate, Long>()
        readableDatabase.rawQuery(
            "SELECT day, milliseconds FROM usage WHERE app = ? AND day BETWEEN ? AND ?",
            arrayOf(app.name, first.toString(), today.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                recorded[LocalDate.parse(cursor.getString(0))] = cursor.getLong(1)
            }
        }
        val contentByDay = mutableMapOf<LocalDate, ContentTotal>()
        readableDatabase.rawQuery(
            "SELECT day, seen, likes, posts FROM content WHERE app = ? AND day BETWEEN ? AND ?",
            arrayOf(app.name, first.toString(), today.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                contentByDay[LocalDate.parse(cursor.getString(0))] = ContentTotal(
                    seen = cursor.getLong(1),
                    likes = cursor.getLong(2),
                    posts = cursor.getLong(3)
                )
            }
        }
        return List(7) { offset ->
            val day = first.plusDays(offset.toLong())
            val c = contentByDay[day]
            DayUsage(
                day = day,
                milliseconds = recorded[day],
                seen = c?.seen ?: 0L,
                likes = c?.likes ?: 0L,
                posts = c?.posts ?: 0L
            )
        }
    }

    fun dailyAppStats(from: LocalDate, until: LocalDate): List<DailyAppStat> {
        val args = arrayOf(from.toString(), until.toString())
        val db = readableDatabase
        val merged = linkedMapOf<Pair<LocalDate, TrackedApp>, DailyAppStat>()
        db.rawQuery(
            "SELECT day, app, milliseconds FROM usage WHERE day BETWEEN ? AND ?",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val day = LocalDate.parse(cursor.getString(0))
                val app = TrackedApp.entries.firstOrNull { it.name == cursor.getString(1) } ?: continue
                merged[day to app] = DailyAppStat(day = day, app = app, milliseconds = cursor.getLong(2))
            }
        }
        db.rawQuery(
            "SELECT day, app, seen, likes FROM content WHERE day BETWEEN ? AND ?",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val day = LocalDate.parse(cursor.getString(0))
                val app = TrackedApp.entries.firstOrNull { it.name == cursor.getString(1) } ?: continue
                val existing = merged[day to app] ?: DailyAppStat(day = day, app = app)
                merged[day to app] = existing.copy(
                    seen = cursor.getLong(2),
                    likes = cursor.getLong(3)
                )
            }
        }
        return merged.values.toList()
    }

    companion object {
        private var instance: StatsDatabase? = null

        fun open(context: Context, name: String = "activity.db"): StatsDatabase =
            StatsDatabase(context.applicationContext, name)

        @Synchronized
        fun get(context: Context): StatsDatabase =
            instance ?: open(context).also { instance = it }
    }
}
