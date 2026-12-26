package dev.trailpulse.phone

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.trailpulse.core.*
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RecordingManagementTest {
    private lateinit var context: Context
    private lateinit var name: String
    private lateinit var db: RideDb
    private val ride=Ride("saved-ride","Original ride",1000,5000,bikeName="Test bike")
    @Before fun setup() {
        context=InstrumentationRegistry.getInstrumentation().targetContext
        name="management-test-${UUID.randomUUID()}.db"
        db=RideDb(context,name)
    }
    @After fun cleanup() { db.close(); context.deleteDatabase(name) }
    private fun seed() {
        db.put(ride)
        db.sample(ride.id,Sample(2000,1000,1000,12.0,Fix(37.0,-122.0,100.0,3f,2000)))
        db.raw(ride.id,RawEvent(2000,"BLE","notification","010203"))
        db.heart(HeartSample(ride.id,"heart-1",2000,90.0))
    }
    private fun originalRows(): List<List<String>> = listOf("rides","samples","raw","heart").map { table ->
        db.readableDatabase.rawQuery("SELECT * FROM $table ORDER BY 1,2",null).use { c ->
            buildList { while(c.moveToNext()) add((0 until c.columnCount).joinToString("|") { c.getString(it).orEmpty() }) }
        }
    }
    @Test fun renameRemoveReopenAndRestorePreserveEveryOriginalRow() {
        seed(); val before=originalRows()
        assertEquals("Weekend climb",db.rename(ride.id,"  Weekend climb  ").title)
        db.setDeleted(ride.id,true)
        assertTrue(db.rides().isEmpty())
        assertEquals("Weekend climb",db.rides(deleted=true).single().title)
        assertEquals(before,originalRows())
        db.close(); db=RideDb(context,name)
        assertTrue(db.rides().isEmpty())
        assertEquals(ride.id,db.rides(deleted=true).single().id)
        assertEquals(1,db.samples(ride.id).size)
        db.setDeleted(ride.id,false)
        assertTrue(db.rides(deleted=true).isEmpty())
        assertEquals("Weekend climb",db.rides().single().title)
        assertEquals(before,originalRows())
    }
    @Test fun hiddenRecordingsStillAcceptDelayedHeartData() {
        seed(); db.setDeleted(ride.id,true)
        val late=HeartSample(ride.id,"late-heart",3000,105.0)
        db.heart(late); db.heart(late)
        assertTrue(db.rides().isEmpty())
        db.setDeleted(ride.id,false)
        assertEquals(2,db.heartJson(ride.id).size)
        assertEquals(ride.id,db.rides().single().id)
    }
    @Test fun invalidNamesAndUnfinishedRidesCannotChangeMetadata() {
        seed(); val before=originalRows()
        assertThrows(IllegalArgumentException::class.java) { db.rename(ride.id,"  ") }
        assertThrows(IllegalArgumentException::class.java) { db.rename(ride.id,"a".repeat(121)) }
        assertThrows(IllegalStateException::class.java) { db.rename("missing","Name") }
        assertEquals(before,originalRows())
        val active=Ride("active","In progress",6000); db.put(active)
        assertThrows(IllegalStateException::class.java) { db.setDeleted(active.id,true) }
        assertThrows(IllegalStateException::class.java) { db.rename(active.id,"Name") }
        assertTrue(db.rides(deleted=true).isEmpty())
        assertEquals(active,db.rides().first())
    }
    @Test fun versionOneUpgradeKeepsLegacyData() {
        db.close()
        context.openOrCreateDatabase(name,Context.MODE_PRIVATE,null).use { sql ->
            sql.execSQL("CREATE TABLE rides (id TEXT PRIMARY KEY,json TEXT NOT NULL)")
            sql.execSQL("CREATE TABLE samples (ride TEXT NOT NULL,at INTEGER NOT NULL,json TEXT NOT NULL,PRIMARY KEY(ride,at))")
            sql.execSQL("CREATE TABLE raw (id INTEGER PRIMARY KEY,ride TEXT NOT NULL,json TEXT NOT NULL)")
            sql.execSQL("CREATE TABLE heart (id TEXT PRIMARY KEY,ride TEXT NOT NULL,at INTEGER NOT NULL,json TEXT NOT NULL)")
            sql.execSQL("CREATE INDEX heart_time ON heart(ride,at)")
            sql.execSQL("INSERT INTO rides(id,json) VALUES(?,?)",arrayOf(ride.id,wire.encodeToString(ride)))
            sql.version=1
        }
        db=RideDb(context,name)
        assertEquals(ride,db.rides().single())
        assertTrue(db.rides(deleted=true).isEmpty())
        assertEquals(3,db.readableDatabase.version)
        db.rename(ride.id,"Upgraded ride"); db.setDeleted(ride.id,true); db.setDeleted(ride.id,false)
        assertEquals("Upgraded ride",db.rides().single().title)
        db.readableDatabase.rawQuery("SELECT json FROM rides WHERE id=?",arrayOf(ride.id)).use { c ->
            assertTrue(c.moveToFirst()); assertEquals(ride,wire.decodeFromString<Ride>(c.getString(0)))
        }
    }
    @Test fun finishDecisionSurvivesRestartAndDeleteRetainsEveryRecordingRow() {
        seed(); val before=originalRows()
        db.finish(ride)
        assertTrue(db.rides().isEmpty())
        assertEquals(ride,db.pendingFinish())
        db.close(); db=RideDb(context,name)
        assertEquals(ride,db.pendingFinish())
        assertTrue(db.resolveFinish(ride.id,true))
        assertNull(db.pendingFinish())
        assertEquals(before,originalRows())
        assertEquals(ride.id,db.rides(deleted=true).single().id)
        assertFalse(db.resolveFinish(ride.id,false)) // delayed duplicate cannot undo Delete
        db.setDeleted(ride.id,false)
        assertEquals(ride,db.rides().single())
    }
    @Test fun finishSaveIsIdempotentAndVersionTwoUpgradePreservesRecordings() {
        seed(); val before=originalRows()
        db.writableDatabase.execSQL("DROP TABLE pending_finishes")
        db.writableDatabase.version=2
        db.close(); db=RideDb(context,name)
        assertEquals(3,db.readableDatabase.version)
        assertEquals(before,originalRows())
        db.finish(ride)
        assertTrue(db.resolveFinish(ride.id,false))
        assertFalse(db.resolveFinish(ride.id,true))
        assertNull(db.pendingFinish())
        assertTrue(db.rides(deleted=true).isEmpty())
        assertEquals(ride,db.rides().single())
        assertEquals(before,originalRows())
    }

}
