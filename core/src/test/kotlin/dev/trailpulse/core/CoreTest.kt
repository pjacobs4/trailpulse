package dev.trailpulse.core

import kotlin.test.*
import javax.xml.parsers.DocumentBuilderFactory

class CoreTest {
    @Test fun `telemetry expires and never fills future values`() {
        val r=Recorder(1000); r.metric("cadence",80.0,2000,"test")
        assertNull(r.sample(1500,500).metrics["cadence"])
        assertEquals(80.0,r.sample(3000,2000).metrics["cadence"]?.value)
        assertNull(r.sample(11000,10000).metrics["cadence"])
    }
    @Test fun `GPS gaps and pauses do not add impossible distance`() {
        val r=Recorder(0)
        r.location(Fix(37.0,-122.0,null,4f,1000),5.0)
        r.location(Fix(37.0,-121.99995,null,4f,2000),5.0)
        val distance=r.distanceM; assertTrue(distance in 4.0..5.0)
        r.location(Fix(38.0,-120.0,null,4f,3000),5.0); assertEquals(distance,r.distanceM)
        r.pause(true); r.location(Fix(39.0,-120.0,null,4f,4000),5.0); r.pause(false)
        r.location(Fix(39.0,-120.0,null,4f,5000),5.0); assertEquals(distance,r.distanceM)
        r.location(Fix(40.0,-120.0,null,4f,30000),5.0); assertEquals(distance,r.distanceM)
        assertTrue(r.segment>=3)
    }
    @Test fun `moving time does not count first fix or unknown gaps`() {
        val r=Recorder(0); r.metric("speed",5.0,1000,"GPS")
        r.sample(1000,1000); assertEquals(0,r.movingMs)
        r.sample(2000,2000); assertEquals(1000,r.movingMs)
        r.sample(20000,20000); assertEquals(1000,r.movingMs)
    }
    @Test fun `Shimano packet guards protect field interpretation`() {
        val d=ShimanoDecoder.decode(ShimanoDecoder.SERVICE,ShimanoDecoder.TELEMETRY,byteArrayOf(2,2,250.toByte(),0,45,80,0,0,0,0))
        assertEquals(2.0,d["mode"]); assertEquals(80.0,d["cadence"]); assertEquals(25/3.6,d["bikeSpeed"])
        assertNull(d["torque"])
        assertTrue(ShimanoDecoder.decode("other",ShimanoDecoder.TELEMETRY,ByteArray(10)).isEmpty())
        assertTrue(ShimanoDecoder.decode(ShimanoDecoder.SERVICE,ShimanoDecoder.TELEMETRY,byteArrayOf(2,2)).isEmpty())
        assertEquals(62.0,ShimanoDecoder.decode(ShimanoDecoder.BATTERY_SERVICE,ShimanoDecoder.BATTERY,byteArrayOf(62))["battery"])
    }
    @Test fun `cadence counter wrap and malformed power packets`() {
        val d=BleDecoder(); val uuid="00002a5b-0000-1000-8000-00805f9b34fb"
        d.decode(uuid,byteArrayOf(2,255.toByte(),255.toByte(),0,252.toByte()))
        assertEquals(60.0,d.decode(uuid,byteArrayOf(2,0,0,0,0))["cadence"])
        assertTrue(d.decode("00002a63-0000-1000-8000-00805f9b34fb",byteArrayOf(32,0,50)).isEmpty())
        assertTrue(d.decode("00002a19-1234-1000-8000-00805f9b34fb",byteArrayOf(50)).isEmpty())
    }
    @Test fun `battery thresholds cross once and handle skipped levels`() {
        val t=BatteryThresholds(setOf(80,60,40,20))
        assertNull(t.update(95)); assertEquals(80,t.update(80)); assertNull(t.update(79))
        assertNull(t.update(81)); assertNull(t.update(78)); assertEquals(40,t.update(35)); assertNull(t.update(36))
        assertNull(t.update(101)); assertEquals(20,t.update(19))
    }
    @Test fun `delayed heart data respects timestamps and freshness`() {
        val ss=listOf(1000L,2000L,3000L,15000L).map { Sample(it,it,0,0.0) }
        val result=mergeHeart(ss,listOf(HeartSample("r","h",2500,145.0)))
        assertNull(result[0].metrics["heart"]); assertNull(result[1].metrics["heart"])
        assertEquals(145.0,result[2].metrics["heart"]?.value); assertNull(result[3].metrics["heart"])
    }
    @Test fun `TCX includes sensor values and separates interrupted tracks`() {
        val r=Ride("r","Ride",1000,5000)
        val samples=demoSamples(1000).take(3).mapIndexed { i,s -> s.copy(segment=if(i==2) 1 else 0) }
        val xml=tcx(r,samples)
        val dom=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        assertEquals(2,dom.getElementsByTagName("Track").length)
        assertEquals(3,dom.getElementsByTagName("HeartRateBpm").length)
        assertTrue(xml.contains("Sport=\"Biking\"")); assertFalse(xml.contains("NaN"))
    }
}
