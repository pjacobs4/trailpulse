package dev.trailpulse.core

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable data class Gearing(
    val chainring: Int,
    val cassette: List<Int>,
    val wheelCircumferenceMm: Int,
    val tolerancePercent: Double = 5.0
) {
    fun valid() = chainring in 20..70 && cassette.size in 2..20 && cassette.all { it in 9..60 } &&
        cassette.distinct().size==cassette.size && wheelCircumferenceMm in 1000..3000 &&
        tolerancePercent.isFinite() && tolerancePercent in 1.0..20.0
}

/** Gear 1 is the largest rear sprocket. Ambiguous ratios and coasting have no estimate. */
fun estimatedGear(gearing: Gearing?, metrics: Map<String,Metric>, now: Long): Metric? {
    if(gearing==null || !gearing.valid()) return null
    val fresh=freshMetrics(metrics,now)
    val speed=fresh["bikeSpeed"] ?: fresh["speed"] ?: return null
    val cadence=fresh["cadence"] ?: return null
    if(speed.value !in 0.7..35.0 || cadence.value !in 15.0..200.0 ||
        now-speed.at !in 0..3000 || now-cadence.at !in 0..3000 || abs(speed.at-cadence.at)>2000) return null
    val matches=gearing.cassette.sortedDescending().mapIndexedNotNull { index,teeth ->
        val expected=cadence.value/60 * gearing.chainring/teeth * gearing.wheelCircumferenceMm/1000
        (index+1).takeIf { abs(speed.value-expected)/expected*100 <= gearing.tolerancePercent }
    }
    return matches.singleOrNull()?.let { Metric(it.toDouble(),minOf(speed.at,cadence.at),"Estimated gear") }
}

fun withEstimatedGear(metrics: Map<String,Metric>, gearing: Gearing?, now: Long): Map<String,Metric> {
    val clean=metrics-"estimatedGear"
    val gear=estimatedGear(gearing,clean,now)
    return if(gear==null) clean else clean+("estimatedGear" to gear)
}
