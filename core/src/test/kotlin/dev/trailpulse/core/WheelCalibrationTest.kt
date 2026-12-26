package dev.trailpulse.core

import kotlin.test.*

class WheelCalibrationTest {
    private fun speed(mm: Double,cadence: Double=80.0,teeth: Int=24)=mm/1000*cadence/60*36/teeth
    @Test fun `known gear recovers circumference across varying cadence and avoids duplicate samples`() {
        val c=WheelCalibrator(36,24)
        for(i in 0..14) {
            val at=10000L+i*1000; val rpm=75.0+i
            c.add(Metric(speed(2243.0,rpm),at,"GPS"),Metric(rpm,at,"bike"),at)
            c.add(Metric(speed(2243.0,rpm),at,"GPS"),Metric(rpm,at,"bike"),at+100)
            assertEquals(i+1,c.progress.count)
            if(i<14) assertNull(c.progress.circumferenceMm)
        }
        assertEquals(2243,c.progress.circumferenceMm)
    }
    @Test fun `noise coasting stale inputs and long gaps cannot complete calibration`() {
        val c=WheelCalibrator(36,24)
        for(i in 0..14) {
            val at=10000L+i*1000
            c.add(Metric(speed(if(i%2==0) 2100.0 else 2400.0),at,"GPS"),Metric(80.0,at,"bike"),at)
        }
        assertNull(c.progress.circumferenceMm)
        assertEquals(0,c.add(Metric(5.0,25000,"GPS"),Metric(0.0,25000,"bike"),25000).count)
        assertEquals(0,c.add(Metric(5.0,10000,"GPS"),Metric(80.0,25000,"bike"),25000).count)
        c.add(Metric(speed(2243.0),26000,"GPS"),Metric(80.0,26000,"bike"),26000)
        assertEquals(1,c.add(Metric(speed(2243.0),31000,"GPS"),Metric(80.0,31000,"bike"),31000).count)
    }
}
