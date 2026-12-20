package com.ririv.infinity.phonecontrol

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

internal class SqlitePhoneControlHistory(context: Context) :
    SQLiteOpenHelper(context, context.noBackupFilesDir.resolve("phone-control-activity.db").path, null, 2),
    PhoneControlHistoryStore {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                thread_id TEXT NOT NULL,
                time_ms INTEGER NOT NULL,
                operation TEXT NOT NULL,
                result TEXT NOT NULL,
                failure_reason TEXT,
                detail TEXT
            )""",
        )
        createRecordingState(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "不支持升级手机操控记录数据库：$oldVersion → $newVersion" }
        db.execSQL("ALTER TABLE history ADD COLUMN detail TEXT")
        createRecordingState(db)
        prune(db)
    }

    private fun createRecordingState(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE recording (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                enabled INTEGER NOT NULL CHECK (enabled IN (0, 1)),
                generation INTEGER NOT NULL
            )""",
        )
        db.execSQL("INSERT INTO recording (id, enabled, generation) VALUES (1, 1, 0)")
    }

    override fun recording() = recording(readableDatabase)

    private fun recording(db: SQLiteDatabase): PhoneControlRecording =
        db.rawQuery("SELECT enabled, generation FROM recording WHERE id = 1", null).use {
            check(it.moveToFirst()) { "缺少手机操控记录设置" }
            PhoneControlRecording(it.getInt(0) == 1, it.getLong(1))
        }

    override fun setEnabled(enabled: Boolean) {
        val value = if (enabled) 1 else 0
        writableDatabase.execSQL(
            "UPDATE recording SET enabled = ?, generation = generation + 1 WHERE id = 1 AND enabled != ?",
            arrayOf(value, value),
        )
    }

    override fun clear() = transaction { db ->
        db.execSQL("UPDATE recording SET generation = generation + 1 WHERE id = 1")
        db.execSQL("DELETE FROM history")
    }

    override fun append(entry: PhoneControlHistoryEntry, generation: Long) = transaction { db ->
        // 关闭或清空之后，已经在执行的旧操作不能再把记录补回来。
        val state = recording(db)
        if (state.enabled && state.generation == generation) {
            db.insertOrThrow("history", null, ContentValues().apply {
                put("thread_id", entry.threadId)
                put("time_ms", entry.timeMs)
                put("operation", entry.operation.wireName)
                put("result", entry.result.wireName)
                val result = entry.result
                if (result is PhoneControlHistory.Result.Failed) put("failure_reason", result.reason.wireName)
                entry.detail?.let { put("detail", it.toJson().toString()) }
            })
            prune(db)
        }
    }

    override fun list(beforeId: Long?, limit: Int): List<StoredPhoneControlHistoryEntry> = buildList {
        readableDatabase.query(
            "history", arrayOf("id", "thread_id", "time_ms", "operation", "result", "failure_reason", "detail"),
            beforeId?.let { "id < ?" }, beforeId?.let { arrayOf(it.toString()) },
            null, null, "id DESC", limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) add(StoredPhoneControlHistoryEntry(
                cursor.getLong(0),
                PhoneControlHistoryEntry(
                    cursor.getString(1),
                    cursor.getLong(2),
                    PhoneControlHistory.Operation.entries.single { it.wireName == cursor.getString(3) },
                    when (cursor.getString(4)) {
                        "succeeded" -> PhoneControlHistory.Result.Succeeded
                        "interrupted" -> PhoneControlHistory.Result.Interrupted
                        "failed" -> PhoneControlHistory.Result.Failed(
                            PhoneControlHistory.Failure.entries.single { it.wireName == cursor.getString(5) },
                        )
                        else -> error("未知手机操控结果")
                    },
                    if (cursor.isNull(6)) null else decodePhoneControlHistoryDetail(JSONObject(cursor.getString(6))),
                ),
            ))
        }
    }

    private fun transaction(action: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            action(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun prune(db: SQLiteDatabase) {
        db.execSQL(
            "DELETE FROM history WHERE id < (SELECT id FROM history ORDER BY id DESC LIMIT 1 OFFSET ${MAX_ENTRIES - 1})",
        )
    }

    private companion object { const val MAX_ENTRIES = 200 }
}
