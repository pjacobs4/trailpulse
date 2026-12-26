package dev.trailpulse.core

import kotlin.test.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class UpdateTest {
    @Test fun `late callback cannot enqueue after writer closes`() {
        val queue=ClosingWorkQueue(); val completed=AtomicInteger(); val entered=CountDownLatch(1); val release=CountDownLatch(1)
        assertTrue(queue.submit { entered.countDown(); release.await(2,TimeUnit.SECONDS); completed.incrementAndGet() })
        assertTrue(entered.await(2,TimeUnit.SECONDS))
        queue.close()
        repeat(100) { assertFalse(queue.submit { error("Late callback must not run") }) }
        release.countDown(); assertTrue(queue.awaitClosed(2000)); assertEquals(1,completed.get())
    }
    @Test fun `closing concurrently with sensor delivery retains accepted work`() {
        repeat(20) {
            val queue=ClosingWorkQueue(); val accepted=AtomicInteger(); val written=AtomicInteger()
            val thread=Thread { repeat(100) { if(queue.submit { written.incrementAndGet() }) accepted.incrementAndGet() } }
            thread.start(); queue.close(); thread.join(); assertTrue(queue.awaitClosed(2000)); assertEquals(accepted.get(),written.get())
        }
    }
    @Test fun `imperial display converts without altering recorded SI data`() {
        val sample=Sample(1,1,1,1609.344,metrics=mapOf("speed" to Metric(4.4704,1,"test")))
        assertEquals(10.0,Units.IMPERIAL.routeValue(RouteMetric.SPEED,sample)!!,1e-8)
        assertEquals(1.0,Units.IMPERIAL.distance(sample.distanceM),1e-8)
        assertEquals(100.0,Units.IMPERIAL.height(30.48),1e-8)
        assertEquals(4.4704,sample.metrics.getValue("speed").value)
    }
    @Test fun `discovery matches either exact Shimano service without relying on names`() {
        assertTrue(ShimanoDiscovery.matches(listOf("000018ff-5348-494d-414e-4f5f424c4500")))
        assertTrue(ShimanoDiscovery.matches(listOf("000018EF-5348-494D-414E-4F5F424C4500")))
        assertFalse(ShimanoDiscovery.matches(emptyList()))
        assertFalse(ShimanoDiscovery.matches(listOf(ShimanoDecoder.BATTERY_SERVICE,"00001816-0000-1000-8000-00805f9b34fb")))
        assertFalse(ShimanoDiscovery.matches(listOf("000018ef-0000-1000-8000-00805f9b34fb")))
    }
    @Test fun `advertising match alone is insufficient to accept a telemetry connection`() {
        assertFalse(ShimanoDiscovery.hasTelemetry(mapOf(ShimanoDiscovery.ADVERTISING_SERVICE to listOf(ShimanoDecoder.TELEMETRY))))
        assertFalse(ShimanoDiscovery.hasTelemetry(mapOf(ShimanoDecoder.SERVICE to emptyList())))
        assertTrue(ShimanoDiscovery.hasTelemetry(mapOf(ShimanoDecoder.SERVICE.uppercase() to listOf(ShimanoDecoder.TELEMETRY.uppercase()))))
    }
    @Test fun `elevation rejects stationary jitter and counts a climb followed by descent`() {
        val e=ElevationTracker(); var at=1000L
        fun add(value: Double) { e.update(Fix(37.0,-122.0,value,3f,at,4f)); at+=1000 }
        repeat(30) { add(100.0+listOf(-1.0,0.0,1.0)[it%3]) }
        assertEquals(0.0,e.ascentM); assertEquals(0.0,e.descentM)
        (100..120).forEach { add(it.toDouble()) }; repeat(5) { add(120.0) }
        (120 downTo 100).forEach { add(it.toDouble()) }; repeat(5) { add(100.0) }
        assertTrue(e.ascentM!! in 17.0..22.0); assertTrue(e.descentM!! in 17.0..22.0)
    }
    @Test fun `elevation ignores isolated spikes poor fixes and gap offsets`() {
        val e=ElevationTracker(); var at=1000L
        fun add(value: Double,accuracy: Float=4f) { e.update(Fix(37.0,-122.0,value,3f,at,accuracy)); at+=1000 }
        repeat(5) { add(100.0) }; add(500.0); repeat(5) { add(100.0) }
        assertEquals(0.0,e.ascentM); assertEquals(0.0,e.descentM)
        add(800.0,50f); assertNull(e.altitudeM)
        add(200.0); assertEquals(0.0,e.ascentM)
        at+=20000; add(300.0); assertEquals(0.0,e.ascentM)
    }
    @Test fun `old ride samples remain readable without fabricated elevation totals`() {
        val old="""{"at":1,"elapsedMs":1,"movingMs":0,"distanceM":0.0}"""
        val s=wire.decodeFromString<Sample>(old)
        assertNull(s.altitudeM); assertNull(s.ascentM); assertNull(s.descentM)
    }
}
