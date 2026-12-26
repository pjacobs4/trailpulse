package dev.trailpulse.core

import kotlin.test.*

class WatchFreshnessTest {
    private fun state(at: Long)=RideState(sentAt=at,speedMps=5.0,altitudeM=100.0,
        metrics=mapOf("cadence" to Metric(80.0,at,"bike"),"mode" to Metric(2.0,at,"bike"),
            "battery" to Metric(60.0,at,"bike"),"assistLevelRaw" to Metric(35.0,at,"bike"),"estimatedGear" to Metric(5.0,at,"estimate")))
    @Test fun `arrival between periodic ticks does not blank live phone fields`() {
        val incoming=state(10500)
        for(field in listOf(WatchField.SPEED,WatchField.CADENCE,WatchField.MODE,WatchField.BATTERY,
            WatchField.ASSIST,WatchField.GEAR,WatchField.ALTITUDE)) {
            assertNotEquals("—",field.display(incoming,Units.METRIC,10000,null,0),field.id)
            assertEquals(field.display(incoming,Units.METRIC,10550,null,0),field.display(incoming,Units.METRIC,11000,null,0))
        }
    }
    @Test fun `small cross device offset is tolerated but expired and far future readings stay unavailable`() {
        assertTrue(watchReadingFresh(12000,10000,10000))
        assertFalse(watchReadingFresh(12001,10000,10000))
        assertFalse(watchReadingFresh(0,0,10000))
        assertEquals("—",WatchField.SPEED.display(state(10000),Units.METRIC,20001,null,0))
        assertEquals("—",WatchField.CADENCE.display(state(10000),Units.METRIC,18001,null,0))
        assertEquals("—",WatchField.SPEED.display(state(13000),Units.METRIC,10000,null,0))
        assertEquals("125 bpm",WatchField.HEART.display(state(1),Units.METRIC,20000,125.0,20000))
        assertEquals("—",WatchField.HEART.display(state(20000),Units.METRIC,20000,125.0,9000))
    }
}
