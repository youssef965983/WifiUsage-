package com.example.wifiusage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db private constructor(c: Context) : SQLiteOpenHelper(c, "usage.db", null, 1) {
    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE usage(day TEXT, ssid TEXT, bytes INTEGER, PRIMARY KEY(day, ssid))")
    }
    override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {}

    fun add(day: String, ssid: String, bytes: Long) {
        val d = writableDatabase
        d.execSQL("INSERT OR IGNORE INTO usage(day, ssid, bytes) VALUES(?, ?, 0)", arrayOf<Any>(day, ssid))
        d.execSQL("UPDATE usage SET bytes = bytes + ? WHERE day = ? AND ssid = ?", arrayOf<Any>(bytes, day, ssid))
    }

    /** مجموع كل شبكة بين تاريخين (yyyy-MM-dd) */
    fun sums(from: String, to: String): List<Pair<String, Long>> {
        val out = mutableListOf<Pair<String, Long>>()
        readableDatabase.rawQuery(
            "SELECT ssid, SUM(bytes) FROM usage WHERE day BETWEEN ? AND ? GROUP BY ssid ORDER BY 2 DESC",
            arrayOf(from, to)
        ).use { while (it.moveToNext()) out.add(it.getString(0) to it.getLong(1)) }
        return out
    }

    fun ssids(): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT DISTINCT ssid FROM usage ORDER BY ssid", null)
            .use { while (it.moveToNext()) out.add(it.getString(0)) }
        return out
    }

    companion object {
        @Volatile private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(c.applicationContext).also { inst = it }
        }
    }
}
