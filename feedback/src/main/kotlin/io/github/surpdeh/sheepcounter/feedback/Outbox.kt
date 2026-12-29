package io.github.surpdeh.sheepcounter.feedback

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.surpdeh.sheepcounter.counting.Tally
import java.io.File
import java.time.Instant
import java.util.UUID

/** The reports, on this phone only. */
internal class Outbox(context: Context) : AutoCloseable {
    private val helper = object : SQLiteOpenHelper(context, "feedback.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE reports (id INTEGER PRIMARY KEY AUTOINCREMENT, report_id TEXT NOT NULL UNIQUE, " +
                    "created_at INTEGER NOT NULL, comment TEXT NOT NULL, video TEXT NOT NULL, " +
                    "counted INTEGER NOT NULL, correction INTEGER NOT NULL, app_version TEXT NOT NULL, " +
                    "model_version TEXT NOT NULL, phone_model TEXT NOT NULL, video_bytes INTEGER, " +
                    "state TEXT NOT NULL, reason TEXT, issue_number INTEGER, issue_url TEXT)",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    fun add(content: NewReport, phoneModel: String, at: Instant): Long {
        val row = ContentValues().apply {
            put("report_id", newReportId())
            put("created_at", at.toEpochMilli())
            put("comment", content.comment)
            put("video", content.video.path)
            put("counted", content.tally.counted)
            put("correction", content.tally.correction)
            put("app_version", content.appVersion)
            put("model_version", content.modelVersion)
            put("phone_model", phoneModel)
            put("state", WAITING)
        }
        return helper.writableDatabase.insertOrThrow("reports", null, row)
    }

    /** Newest first. */
    fun all(): List<Report> = helper.readableDatabase.rawQuery("SELECT * FROM reports ORDER BY id DESC", null).use {
        buildList { while (it.moveToNext()) add(it.toReport()) }
    }

    fun find(id: Long): Report? = all().find { it.id == id }

    fun setVideoBytes(id: Long, bytes: Long) = change(id) { put("video_bytes", bytes) }

    fun setSent(id: Long, issue: Issue?) = change(id) {
        put("state", SENT)
        put("issue_number", issue?.number)
        put("issue_url", issue?.url)
    }

    fun setFailed(id: Long, reason: FailureReason) = change(id) {
        put("state", FAILED)
        put("reason", reason.name)
    }

    /** Lets a failed report go again. It is the same report to the service, except after a conflict. */
    fun retry(id: Long) {
        val failure = find(id)?.state as? ReportState.Failed ?: return
        change(id) {
            put("state", WAITING)
            putNull("reason")
            if (failure.reason == FailureReason.Conflict) {
                put("report_id", newReportId())
                putNull("video_bytes")
            }
        }
    }

    override fun close() = helper.close()

    private fun change(id: Long, columns: ContentValues.() -> Unit) {
        helper.writableDatabase.update("reports", ContentValues().apply(columns), "id = ?", arrayOf("$id"))
    }

    private fun newReportId() = UUID.randomUUID().toString()

    private fun Cursor.toReport() = Report(
        id = getLong(column("id")),
        reportId = getString(column("report_id")),
        createdAt = Instant.ofEpochMilli(getLong(column("created_at"))),
        content = NewReport(
            comment = getString(column("comment")),
            video = File(getString(column("video"))),
            tally = Tally(getInt(column("counted")), getInt(column("correction"))),
            appVersion = getString(column("app_version")),
            modelVersion = getString(column("model_version")),
        ),
        phoneModel = getString(column("phone_model")),
        videoBytes = column("video_bytes").let { if (isNull(it)) null else getLong(it) },
        state = when (val state = getString(column("state"))) {
            WAITING -> ReportState.Waiting
            SENT -> ReportState.Sent(column("issue_number").let { if (isNull(it)) null else Issue(getInt(it), getString(column("issue_url"))) })
            FAILED -> ReportState.Failed(FailureReason.valueOf(getString(column("reason"))))
            else -> error("Unknown state $state")
        },
    )

    private fun Cursor.column(name: String) = getColumnIndexOrThrow(name)

    private companion object {
        const val WAITING = "waiting"
        const val SENT = "sent"
        const val FAILED = "failed"
    }
}
