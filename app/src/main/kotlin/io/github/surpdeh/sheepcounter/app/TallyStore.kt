package io.github.surpdeh.sheepcounter.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.surpdeh.sheepcounter.counting.Tally
import java.time.Instant

data class SavedTally(val id: Long, val savedAt: Instant, val tally: Tally)

/** The saved tallies, on this phone only. */
class TallyStore(context: Context) : AutoCloseable {
    private val helper = object : SQLiteOpenHelper(context, "tallies.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            // AUTOINCREMENT never gives out the id of a deleted tally again, so restore cannot meet another tally.
            db.execSQL(
                "CREATE TABLE tallies (id INTEGER PRIMARY KEY AUTOINCREMENT, saved_at INTEGER NOT NULL, " +
                    "counted INTEGER NOT NULL, correction INTEGER NOT NULL)",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    fun save(at: Instant, tally: Tally) {
        helper.writableDatabase.insertOrThrow("tallies", null, columns(at, tally))
    }

    /** Newest first. */
    fun all(): List<SavedTally> =
        helper.readableDatabase.rawQuery("SELECT id, saved_at, counted, correction FROM tallies ORDER BY saved_at DESC, id DESC", null).use {
            buildList {
                while (it.moveToNext()) {
                    add(SavedTally(it.getLong(0), Instant.ofEpochMilli(it.getLong(1)), Tally(it.getInt(2), it.getInt(3))))
                }
            }
        }

    fun delete(id: Long) {
        helper.writableDatabase.delete("tallies", "id = ?", arrayOf("$id"))
    }

    /** Puts back a deleted tally. Does nothing when it is already there. */
    fun restore(saved: SavedTally) {
        val row = columns(saved.savedAt, saved.tally).apply { put("id", saved.id) }
        helper.writableDatabase.insertWithOnConflict("tallies", null, row, SQLiteDatabase.CONFLICT_IGNORE)
    }

    override fun close() = helper.close()

    private fun columns(at: Instant, tally: Tally) = ContentValues().apply {
        put("saved_at", at.toEpochMilli())
        put("counted", tally.counted)
        put("correction", tally.correction)
    }
}
