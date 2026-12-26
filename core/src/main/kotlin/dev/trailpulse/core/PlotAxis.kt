package dev.trailpulse.core

import java.util.Locale
import kotlin.math.*

data class PlotAxis(val ticks: List<Double>) {
    val min get()=ticks.first()
    val max get()=ticks.last()
    fun label(value: Double, metric: RouteMetric): String {
        if(metric==RouteMetric.MODE) return metricText("mode",value)
        val step=ticks[1]-ticks[0]
        val decimals=if(step>=1) 0 else ceil(-log10(step)).toInt().coerceIn(0,3)
        return String.format(Locale.US,"%.${decimals}f",value)
    }
}

/** Values and ticks use display units; route coloring continues to use physical SI values. */
fun plotAxis(metric: RouteMetric, displayValues: List<Double>): PlotAxis {
    if(metric==RouteMetric.MODE) return PlotAxis((0..4).map(Int::toDouble))
    val top=(displayValues.filter { it.isFinite() }.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    val rough=top/4
    val magnitude=10.0.pow(floor(log10(rough)))
    val step=listOf(1.0,2.0,5.0,10.0).first { it*magnitude>=rough }*magnitude
    val count=ceil(top/step).toInt().coerceAtLeast(1)
    return PlotAxis((0..count).map { it*step })
}
