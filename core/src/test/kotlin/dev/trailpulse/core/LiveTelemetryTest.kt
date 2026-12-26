package dev.trailpulse.core

import kotlin.test.*

class LiveTelemetryTest {
    @Test fun `live preview works without a ride and expires every signal independently`() {
        val values=mapOf("battery" to Metric(80.0,1000,"bike"),"cadence" to Metric(72.0,1000,"bike"),
            "heart" to Metric(130.0,1200,"watch"),"future" to Metric(9.0,3000,"test"))
        assertEquals(setOf("battery","cadence","heart"),freshMetrics(values,2000).keys)
        assertEquals(setOf("battery","future"),freshMetrics(values,10000).keys)
        assertTrue(freshMetrics(values,62000).isEmpty())
    }
    @Test fun `starting from preview retains a fresh reading without accumulating earlier time or distance`() {
        val recorder=Recorder(5000)
        freshMetrics(mapOf("cadence" to Metric(72.0,4000,"SC-E7000")),5000).forEach { (k,m) -> recorder.metric(k,m.value,m.at,m.source) }
        val first=recorder.sample(5000,0)
        assertEquals(72.0,first.metrics["cadence"]?.value)
        assertEquals(0,first.movingMs); assertEquals(0.0,first.distanceM)
    }
    @Test fun `preview heart rate can be saved only inside an actual recording`() {
        val h=HeartSample("","h",1500,125.0)
        val ride=Ride("r","Ride",1000)
        assertNull(heartForRide(h,null,2000))
        assertEquals("r",heartForRide(h,ride,2000)?.rideId)
        assertNull(heartForRide(h.copy(at=900),ride,2000))
        assertNull(heartForRide(h.copy(at=2100),ride,2000))
        assertNull(heartForRide(h.copy(rideId="another"),ride,2000))
        assertNull(heartForRide(h,ride.copy(endedAt=1700),2000))
        assertNull(heartForRide(h.copy(bpm=Double.NaN),ride,2000))
    }
    @Test fun `late heart batches stay in their own ride across preview and a second recording`() {
        val windows=HeartWindows()
        windows.observe(RideState("a",recording=true,sentAt=1100,startedAt=1000))
        windows.observe(RideState("a",recording=false,sentAt=2000,startedAt=1000))
        windows.observe(RideState("b",recording=true,sentAt=3100,startedAt=3000))
        assertEquals("",windows.rideAt(999))
        assertEquals("a",windows.rideAt(1500))
        assertEquals("",windows.rideAt(2000))
        assertEquals("",windows.rideAt(2500))
        assertEquals("b",windows.rideAt(3000))
        windows.observe(RideState("a",recording=true,sentAt=1200,startedAt=1000))
        assertEquals("b",windows.rideAt(4000)) // stale phone state cannot reopen a saved ride
    }
    @Test fun `recording windows survive restart and repeated state updates`() {
        val a=HeartWindows()
        a.observe(RideState("r",recording=true,sentAt=1000,startedAt=900))
        a.observe(RideState("r",recording=true,paused=true,sentAt=1500,startedAt=900))
        assertEquals(1,a.windows.size)
        val restored=HeartWindows(a.windows)
        restored.observe(RideState("r",recording=false,sentAt=2000,startedAt=900))
        assertEquals("r",restored.rideAt(1600))
        assertEquals("",restored.rideAt(2100))
    }
}
