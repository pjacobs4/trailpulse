package dev.trailpulse.core

import kotlin.test.*

class GearingAndWatchTest {
    private val gearing=Gearing(32,listOf(10,12,14,16,18,21,24,28,33,39,45,51),2300,5.0)
    private fun metrics(speed: Double,cadence: Double=90.0,at: Long=10000)=mapOf(
        "bikeSpeed" to Metric(speed,at,"bike"),"cadence" to Metric(cadence,at,"bike"))
    private fun speed(teeth: Int)=90.0/60*32/teeth*2.3
    @Test fun `gear numbers follow lowest to highest and accept configured tolerance`() {
        gearing.cassette.sortedDescending().forEachIndexed { i,teeth ->
            assertEquals((i+1).toDouble(),estimatedGear(gearing,metrics(speed(teeth)),10000)?.value)
        }
        assertEquals(1.0,estimatedGear(gearing,metrics(speed(51)*1.04),10000)?.value)
        assertNull(estimatedGear(gearing.copy(tolerancePercent=2.0),metrics(speed(51)*1.04),10000))
    }
    @Test fun `coasting stale asynchronous ambiguous and absent configuration do not invent a gear`() {
        assertNull(estimatedGear(gearing,metrics(speed(51),0.0),10000))
        assertNull(estimatedGear(gearing,metrics(0.0),10000))
        assertNull(estimatedGear(gearing,metrics(speed(51)),14000))
        assertNull(estimatedGear(gearing,metrics(speed(51))+("cadence" to Metric(90.0,7000,"bike")),10000))
        assertNull(estimatedGear(null,metrics(speed(51)),10000))
        val ambiguous=gearing.copy(cassette=listOf(12,13))
        assertNull(estimatedGear(ambiguous,metrics((speed(12)+speed(13))/2),10000))
        assertNull(estimatedGear(gearing,metrics(Double.NaN),10000))
    }
    @Test fun `prefer bike speed and fall back to fresh GPS while removing obsolete estimates`() {
        val inputs=metrics(speed(51))+("speed" to Metric(speed(10),10000,"GPS"))
        assertEquals(1.0,estimatedGear(gearing,inputs,10000)?.value)
        assertEquals(12.0,estimatedGear(gearing,inputs-"bikeSpeed",10000)?.value)
        assertFalse("estimatedGear" in withEstimatedGear(inputs+("estimatedGear" to Metric(3.0,10000,"old")),null,10000))
        assertFalse(gearing.copy(cassette=listOf(10,10)).valid())
    }
    @Test fun `watch layout tolerates old and unknown data and honors ordering limits`() {
        assertEquals(WatchLayout(),wire.decodeFromString<WatchLayout>("{}").normalized())
        assertEquals(listOf("heart","speed"),WatchLayout(listOf("heart","unknown","heart","speed")).normalized().fields)
        assertEquals(8,WatchLayout(WatchField.entries.map { it.id }).normalized().fields.size)
        assertEquals(WatchLayout(),WatchLayout(emptyList()).normalized())
        val state=RideState(sentAt=10000,speedMps=4.4704,metrics=metrics(speed(51)))
        assertEquals("10.0 mph",WatchField.SPEED.display(state,Units.IMPERIAL,10000,null,0))
        assertEquals("—",WatchField.SPEED.display(state,Units.IMPERIAL,21000,null,0))
        assertEquals("125 bpm",WatchField.HEART.display(state,Units.METRIC,21000,125.0,21000))
    }
    @Test fun `finish boundary excludes later watch heart samples even when acknowledgement is delayed`() {
        val windows=HeartWindows()
        windows.observe(RideState("ride",recording=true,startedAt=1000,sentAt=1000))
        windows.observe(RideState(sentAt=8000,pendingFinishId="ride",finishedAt=5000))
        assertEquals("ride",windows.rideAt(4999))
        assertEquals("",windows.rideAt(5000))
        assertEquals("",windows.rideAt(7000))
    }
    @Test fun `old bikes rides and watch state remain readable with optional new fields`() {
        assertNull(wire.decodeFromString<BikeProfile>("""{"address":"AA:BB:CC:DD:EE:FF","advertisedName":"SCE7000"}""").gearing)
        assertNull(wire.decodeFromString<Ride>("""{"id":"old","title":"Old ride","startedAt":1000}""").gearing)
        assertEquals("",wire.decodeFromString<RideState>("{}").pendingFinishId)
    }
}
