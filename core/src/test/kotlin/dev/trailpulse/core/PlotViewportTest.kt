package dev.trailpulse.core

import kotlin.test.*

class PlotViewportTest {
    @Test fun `zoom preserves anchor and panning stays inside the recorded ranges`() {
        val zoomed=PlotViewport().transform(2.0,.25,.75)
        assertEquals(.125,zoomed.xMin,1e-9); assertEquals(.625,zoomed.xMax,1e-9)
        assertEquals(.375,zoomed.yMin,1e-9); assertEquals(.875,zoomed.yMax,1e-9)
        val panned=zoomed.transform(1.0,panX=50.0,panY=-50.0)
        assertEquals(0.0,panned.xMin); assertEquals(1.0,panned.yMax)
        assertEquals(.5,panned.xMax-panned.xMin,1e-9)
        assertTrue(panned.zoomed)
        assertEquals(PlotViewport(),panned.transform(.01))
    }
    @Test fun `invalid gestures cannot produce invalid or empty axes`() {
        val full=PlotViewport()
        assertEquals(full,full.transform(Double.NaN))
        assertEquals(full,full.transform(0.0))
        assertEquals(full,full.transform(2.0,anchorX=Double.NaN))
        val tiny=full.transform(100000.0)
        assertTrue(tiny.xMax>tiny.xMin && tiny.yMax>tiny.yMin)
        assertEquals(.02,tiny.xMax-tiny.xMin,1e-9)
    }
}
