package dev.trailpulse.core

/** Full-recording range in RouteMetric.value units, independent of display units or map zoom. */
data class RouteColorScale(val min: Double,val max: Double) {
    fun fraction(value: Double): Double = if(max==min) .5 else ((value-min)/(max-min)).coerceIn(0.0,1.0)
}

fun routeColorScale(samples: List<Sample>,metric: RouteMetric): RouteColorScale? {
    val values=samples.mapNotNull { metric.value(it)?.takeIf(Double::isFinite) }
    return if(values.isEmpty()) null else RouteColorScale(values.min(),values.max())
}
