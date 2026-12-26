package dev.trailpulse.core

/** Fractions of the full time and signal ranges; shared by all overlaid series. */
data class PlotViewport(val xMin: Double=0.0,val xMax: Double=1.0,val yMin: Double=0.0,val yMax: Double=1.0) {
    val zoomed get()=xMax-xMin<.999 || yMax-yMin<.999
    fun transform(zoom: Double,anchorX: Double=.5,anchorY: Double=.5,panX: Double=0.0,panY: Double=0.0): PlotViewport {
        if(!anchorX.isFinite() || !anchorY.isFinite() || !zoom.isFinite() || zoom<=0 || !panX.isFinite() || !panY.isFinite()) return this
        fun range(low: Double,high: Double,anchor: Double,pan: Double): Pair<Double,Double> {
            val span=high-low; val next=(span/zoom).coerceIn(.02,1.0)
            val start=(low+(span-next)*anchor.coerceIn(0.0,1.0)-pan*span).coerceIn(0.0,1.0-next)
            return start to start+next
        }
        val x=range(xMin,xMax,anchorX,panX); val y=range(yMin,yMax,anchorY,panY)
        return PlotViewport(x.first,x.second,y.first,y.second)
    }
}
