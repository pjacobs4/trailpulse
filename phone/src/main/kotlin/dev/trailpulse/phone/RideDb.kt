package dev.trailpulse.phone

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.trailpulse.core.*
import kotlinx.serialization.encodeToString

class RideDb internal constructor(context: Context, databaseName: String = "rides.db"): SQLiteOpenHelper(context, databaseName, null, 3) {
    companion object {
        @Volatile private var instance: RideDb? = null
        fun get(c: Context) = instance ?: synchronized(this) { instance ?: RideDb(c.applicationContext).also { instance=it } }
    }
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging(); db.execSQL("PRAGMA synchronous=FULL"); db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE rides (id TEXT PRIMARY KEY, json TEXT NOT NULL)")
        db.execSQL("CREATE TABLE samples (ride TEXT NOT NULL, at INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY(ride,at))")
        db.execSQL("CREATE TABLE raw (id INTEGER PRIMARY KEY, ride TEXT NOT NULL, json TEXT NOT NULL)")
        db.execSQL("CREATE TABLE heart (id TEXT PRIMARY KEY, ride TEXT NOT NULL, at INTEGER NOT NULL, json TEXT NOT NULL)")
        db.execSQL("CREATE INDEX heart_time ON heart(ride,at)")
        createManagement(db)
        createFinishDecisions(db)
    }
    private fun createManagement(db: SQLiteDatabase) {
        // Separate metadata keeps the original recording and every telemetry row intact.
        db.execSQL("CREATE TABLE recording_metadata (ride TEXT PRIMARY KEY, title TEXT, hidden_at INTEGER)")
    }
    private fun createFinishDecisions(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pending_finishes (ride TEXT PRIMARY KEY)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if(old<2) createManagement(db)
        if(old<3) createFinishDecisions(db)
    }
    /** Finish and its unresolved choice commit together. No sample/raw/heart row is removed. */
    fun finish(ride: Ride) {
        require(ride.endedAt!=null)
        val db=writableDatabase; db.beginTransaction()
        try {
            put(ride)
            db.insertOrThrow("pending_finishes",null,ContentValues().apply { put("ride",ride.id) })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun pendingFinish(): Ride? = readableDatabase.rawQuery(
        "SELECT r.json FROM pending_finishes p JOIN rides r ON r.id=p.ride ORDER BY p.rowid LIMIT 1",null
    ).use { c -> if(c.moveToFirst()) wire.decodeFromString<Ride>(c.getString(0)) else null }
    /** The first decision wins; repeated/stale watch commands cannot change a saved decision. */
    fun resolveFinish(id: String, deleted: Boolean): Boolean {
        val db=writableDatabase; db.beginTransaction()
        try {
            val pending=db.rawQuery("SELECT 1 FROM pending_finishes WHERE ride=?",arrayOf(id)).use { it.moveToFirst() }
            if(!pending) return false
            if(deleted) changeMetadata(id,ContentValues().apply { put("hidden_at",System.currentTimeMillis()) })
            db.delete("pending_finishes","ride=?",arrayOf(id))
            db.setTransactionSuccessful()
            return true
        } finally { db.endTransaction() }
    }
    fun put(ride: Ride) { writableDatabase.insertWithOnConflict("rides",null,ContentValues().apply { put("id",ride.id); put("json",wire.encodeToString(ride)) },SQLiteDatabase.CONFLICT_REPLACE) }
    fun sample(id: String, s: Sample) { writableDatabase.insertWithOnConflict("samples",null,ContentValues().apply { put("ride",id); put("at",s.at); put("json",wire.encodeToString(s)) },SQLiteDatabase.CONFLICT_IGNORE) }
    fun raw(id: String, event: RawEvent) { writableDatabase.insertOrThrow("raw",null,ContentValues().apply { put("ride",id); put("json",wire.encodeToString(event)) }) }
    fun heart(h: HeartSample) { writableDatabase.insertWithOnConflict("heart",null,ContentValues().apply { put("id",h.id); put("ride",h.rideId); put("at",h.at); put("json",wire.encodeToString(h)) },SQLiteDatabase.CONFLICT_IGNORE) }
    fun rides(deleted: Boolean = false): List<Ride> = readableDatabase.rawQuery(
        "SELECT r.json,m.title FROM rides r LEFT JOIN recording_metadata m ON m.ride=r.id LEFT JOIN pending_finishes p ON p.ride=r.id WHERE p.ride IS NULL AND m.hidden_at IS ${if(deleted) "NOT " else ""}NULL",null
    ).use { c -> buildList { while(c.moveToNext()) {
        val original=wire.decodeFromString<Ride>(c.getString(0))
        add(if(c.isNull(1)) original else original.copy(title=c.getString(1)))
    } } }.sortedByDescending { it.startedAt }
    private fun changeMetadata(id: String, values: ContentValues): Ride {
        val db=writableDatabase
        db.beginTransaction()
        try {
            val original=db.rawQuery("SELECT json FROM rides WHERE id=?",arrayOf(id)).use { c ->
                check(c.moveToFirst()) { "Recording no longer exists." }
                wire.decodeFromString<Ride>(c.getString(0))
            }
            check(original.endedAt!=null) { "Save or finalize this recording before managing it." }
            db.insertWithOnConflict("recording_metadata",null,ContentValues().apply { put("ride",id) },SQLiteDatabase.CONFLICT_IGNORE)
            check(db.update("recording_metadata",values,"ride=?",arrayOf(id))==1)
            val title=db.rawQuery("SELECT title FROM recording_metadata WHERE ride=?",arrayOf(id)).use { c -> c.moveToFirst(); if(c.isNull(0)) original.title else c.getString(0) }
            db.setTransactionSuccessful()
            return original.copy(title=title)
        } finally { db.endTransaction() }
    }
    fun rename(id: String, title: String): Ride {
        val clean=title.trim()
        require(clean.isNotEmpty() && clean.length<=120) { "Use a name between 1 and 120 characters." }
        return changeMetadata(id,ContentValues().apply { put("title",clean) })
    }
    fun setDeleted(id: String, deleted: Boolean) {
        changeMetadata(id,ContentValues().apply { if(deleted) put("hidden_at",System.currentTimeMillis()) else putNull("hidden_at") })
    }
    fun samples(id: String): List<Sample> {
        val ss=readableDatabase.rawQuery("SELECT json FROM samples WHERE ride=? ORDER BY at",arrayOf(id)).use { c -> buildList { while(c.moveToNext()) add(wire.decodeFromString<Sample>(c.getString(0))) } }
        val hs=readableDatabase.rawQuery("SELECT json FROM heart WHERE ride=? ORDER BY at",arrayOf(id)).use { c -> buildList { while(c.moveToNext()) add(wire.decodeFromString<HeartSample>(c.getString(0))) } }
        return mergeHeart(ss,hs)
    }
    fun rawJson(id: String): List<String> = readableDatabase.rawQuery("SELECT json FROM raw WHERE ride=? ORDER BY id",arrayOf(id)).use { c -> buildList { while(c.moveToNext()) add(c.getString(0)) } }
    fun heartJson(id: String): List<String> = readableDatabase.rawQuery("SELECT json FROM heart WHERE ride=? ORDER BY at",arrayOf(id)).use { c -> buildList { while(c.moveToNext()) add(c.getString(0)) } }
}
