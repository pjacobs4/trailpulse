package dev.trailpulse.core

import kotlin.test.*

class RouteColorScaleTest {
    private fun sample(value: Double?)=Sample(1000,0,0,0.0,metrics=value?.let { mapOf("speed" to Metric(it,1000,"Test")) }?:emptyMap())
    @Test fun `range uses all valid ride values and maps its endpoints to blue and red`() {
        val scale=routeColorScale(listOf(sample(null),sample(2.0),sample(8.0),sample(Double.NaN)),RouteMetric.SPEED)!!
        assertEquals(7.2,scale.min,1e-9); assertEquals(28.8,scale.max,1e-9)
        assertEquals(0.0,scale.fraction(7.2)); assertEquals(1.0,scale.fraction(28.8))
        assertEquals(.5,scale.fraction(18.0),1e-9)
        assertEquals(0.0,scale.fraction(-1.0)); assertEquals(1.0,scale.fraction(50.0))
    }
    @Test fun `missing and constant signals do not invent a range`() {
        assertNull(routeColorScale(listOf(sample(null),sample(Double.NaN)),RouteMetric.SPEED))
        val scale=routeColorScale(listOf(sample(0.0),sample(0.0)),RouteMetric.SPEED)!!
        assertEquals(0.0,scale.min); assertEquals(0.0,scale.max)
        assertEquals(.5,scale.fraction(0.0))
    }
}
