package dev.trailpulse.core

import kotlinx.serialization.encodeToString
import kotlin.test.*

class BikesAndPlotsTest {
    private val a="AA:BB:CC:00:00:01"
    private val b="AA:BB:CC:00:00:02"
    @Test fun `last successful connection and custom settings survive restart and reconnect`() {
        val settings=BikeBatterySettings(false,listOf(70,30),"phone")
        var registry=BikeRegistry().save(BikeProfile(a,"SCE7000 A","Decoy",battery=settings,autoConnect=false))
        registry=registry.connected(a,"SCE7000 A",100,BikeBatterySettings())
            .save(BikeProfile(b,"SCE7000 B","Other bike"))
        assertEquals(a,registry.lastConnectedAddress) // adding does not select a bike
        registry=wire.decodeFromString(wire.encodeToString(registry))
        registry=registry.connected(a.lowercase(),"SCE7000 A",200,BikeBatterySettings())
        assertEquals("Decoy",registry.lastConnected()?.name)
        assertEquals(settings,registry.lastConnected()?.battery)
        assertFalse(registry.lastConnected()!!.autoConnect)
        assertEquals(2,registry.bikes.size)
        registry=registry.connected(b,"SCE7000 B",300,BikeBatterySettings())
        assertEquals(b,registry.lastConnectedAddress)
        assertEquals(settings,registry.find(a)?.battery)
    }
    @Test fun `removing last bike clears reconnect target without deleting ride metadata`() {
        val registry=BikeRegistry().connected(a,"SCE7000 A",100,BikeBatterySettings())
            .connected(b,"SCE7000 B",200,BikeBatterySettings())
        val ride=Ride("ride","Decoy ride",100,bikeAddress=b,bikeName="Decoy")
        val next=wire.decodeFromString<BikeRegistry>(wire.encodeToString(registry.remove(b)))
        assertNull(next.lastConnected()); assertEquals(listOf(a),next.bikes.map { it.address })
        assertEquals("Decoy",wire.decodeFromString<Ride>(wire.encodeToString(ride)).bikeName)
        val old=wire.decodeFromString<Ride>("""{"id":"old","title":"Old ride","startedAt":1}""")
        assertNull(old.bikeAddress)
    }
    @Test fun `battery configuration rejects invalid values and normalizes duplicates`() {
        assertNull(parseBatteryThresholds("0,101")); assertNull(parseBatteryThresholds("80,foo")); assertNull(parseBatteryThresholds(""))
        assertEquals(listOf(80,20),parseBatteryThresholds("20, 80,20"))
        assertFailsWith<IllegalArgumentException> { BikeRegistry().save(BikeProfile(a,"Other device",name=" ")) }
        assertFailsWith<IllegalArgumentException> { BikeRegistry().save(BikeProfile("bad","SCE7000 A")) }
    }
    @Test fun `renamed and unnamed Shimano candidates preserve bike settings across reconnect`() {
        val gear=Gearing(36,listOf(51,45,39,33,28,24,21,18,16,14,12,10),2243,5.0)
        var registry=BikeRegistry().save(BikeProfile(a,"MyDecoy","YT Decoy",notes="Keep",gearing=gear,autoConnect=false))
            .save(BikeProfile(b,"Shimano bike"))
        registry=wire.decodeFromString(wire.encodeToString(registry))
        registry=registry.connected(a,"NewLabel",100,BikeBatterySettings())
        assertEquals("NewLabel",registry.lastConnected()?.advertisedName)
        assertEquals("YT Decoy",registry.lastConnected()?.name)
        assertEquals(gear,registry.lastConnected()?.gearing)
        assertEquals("Keep",registry.lastConnected()?.notes)
        assertFalse(registry.lastConnected()!!.autoConnect)
        assertEquals("Shimano bike",registry.find(b)?.name)
    }
    @Test fun `raw assist uses captured byte with no fabricated power or percentage conversion`() {
        val bytes=byteArrayOf(0x02,0x03,0x60,0x00,0x36,0x1f,0x0c,0x14,0,0)
        val decoded=ShimanoDecoder.decode(ShimanoDecoder.SERVICE,ShimanoDecoder.TELEMETRY,bytes)
        val sample=Sample(1,1,0,0.0,metrics=decoded.mapValues { Metric(it.value,1,"SC-E7000") })
        assertEquals(54.0,Units.IMPERIAL.routeValue(RouteMetric.ASSIST_RAW,sample))
        assertEquals(54.0,Units.METRIC.routeValue(RouteMetric.ASSIST_RAW,sample))
        assertNull(decoded["power"]); assertNull(decoded["torque"])
        assertNull(RouteMetric.ASSIST_RAW.value(sample.copy(metrics=emptyMap())))
        bytes[4]=(-1).toByte()
        assertFalse(ShimanoDecoder.decode(ShimanoDecoder.SERVICE,ShimanoDecoder.TELEMETRY,bytes).containsKey("assistLevelRaw"))
    }
    @Test fun `axes remain valid for empty constant and missing data and show named modes`() {
        for(values in listOf(emptyList(),listOf(0.0),listOf(54.0,54.0),listOf(Double.NaN,Double.POSITIVE_INFINITY))) {
            val axis=plotAxis(RouteMetric.ASSIST_RAW,values)
            assertTrue(axis.min.isFinite() && axis.max.isFinite() && axis.max>axis.min)
            values.filter { it.isFinite() }.forEach { assertTrue(it in axis.min..axis.max) }
        }
        val mode=plotAxis(RouteMetric.MODE,listOf(2.0))
        assertEquals(listOf("Off","Eco","Trail","Boost","Walk"),mode.ticks.map { mode.label(it,RouteMetric.MODE) })
    }
    @Test fun `axis units and curve values agree in miles per hour`() {
        val sample=Sample(1,1,0,0.0,metrics=mapOf("speed" to Metric(4.4704,1,"GPS")))
        val values=listOf(Units.IMPERIAL.routeValue(RouteMetric.SPEED,sample)!!)
        val axis=plotAxis(RouteMetric.SPEED,values)
        assertEquals(10.0,values.single(),1e-8)
        assertTrue(axis.max<16.0) // not accidentally scaled as km/h
        assertEquals("mph",Units.IMPERIAL.routeUnit(RouteMetric.SPEED))
    }
    @Test fun `disconnect clears bike telemetry while retaining GPS and watch samples`() {
        val recorder=Recorder(1000)
        recorder.metric("battery",80.0,2000,"SC-E7000 community profile")
        recorder.metric("cadence",70.0,2000,"BLE test")
        recorder.metric("heart",130.0,2000,"Pixel Watch")
        recorder.metric("speed",4.0,2000,"GPS")
        recorder.clearBikeMetrics()
        assertEquals(setOf("heart","speed"),recorder.sample(2000,1000).metrics.keys)
    }
}
