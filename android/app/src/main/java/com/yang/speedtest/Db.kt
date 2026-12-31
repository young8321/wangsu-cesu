package com.yang.speedtest

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Result(
    val id: Long = 0,
    val ts: Long,
    val pingMs: Double,
    val jitterMs: Double,
    val downMbps: Double,
    val upMbps: Double,
    val network: String,
    val server: String,
    /** 三网延迟（ms），-1 表示未测/测不了；旧记录迁移后为 -1 */
    val ctMs: Double = -1.0,
    val cuMs: Double = -1.0,
    val cmMs: Double = -1.0,
    val eduMs: Double = -1.0
)

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "speedtest.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE results(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, ping REAL, jitter REAL, down REAL, up REAL, network TEXT, server TEXT, ct REAL DEFAULT -1, cu REAL DEFAULT -1, cm REAL DEFAULT -1, edu REAL DEFAULT -1)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            // v2 新增三网延迟四列，旧历史保留、默认 -1
            for (col in listOf("ct", "cu", "cm", "edu")) {
                db.execSQL("ALTER TABLE results ADD COLUMN $col REAL DEFAULT -1")
            }
        }
    }

    fun insert(r: Result): Long {
        val v = ContentValues().apply {
            put("ts", r.ts); put("ping", r.pingMs); put("jitter", r.jitterMs)
            put("down", r.downMbps); put("up", r.upMbps)
            put("network", r.network); put("server", r.server)
            put("ct", r.ctMs); put("cu", r.cuMs); put("cm", r.cmMs); put("edu", r.eduMs)
        }
        return writableDatabase.insert("results", null, v)
    }

    fun all(limit: Int = 200): List<Result> {
        val out = mutableListOf<Result>()
        readableDatabase.query("results", null, null, null, null, null, "ts DESC", limit.toString()).use { c ->
            fun col(name: String): Int = c.getColumnIndex(name)
            fun dbl(name: String): Double {
                val i = col(name)
                return if (i >= 0 && !c.isNull(i)) c.getDouble(i) else -1.0
            }
            while (c.moveToNext()) {
                out.add(
                    Result(
                        id = c.getLong(col("id")), ts = c.getLong(col("ts")),
                        pingMs = dbl("ping"), jitterMs = dbl("jitter"),
                        downMbps = dbl("down"), upMbps = dbl("up"),
                        network = c.getString(col("network")) ?: "",
                        server = c.getString(col("server")) ?: "",
                        ctMs = dbl("ct"), cuMs = dbl("cu"),
                        cmMs = dbl("cm"), eduMs = dbl("edu")
                    )
                )
            }
        }
        return out
    }

    fun delete(id: Long) {
        writableDatabase.delete("results", "id=?", arrayOf(id.toString()))
    }

    fun clear() {
        writableDatabase.delete("results", null, null)
    }
}
