package dev.trailpulse.core

import java.time.Instant
import kotlin.math.*

fun tcx(ride: Ride, samples: List<Sample>): String = buildString {
    val valid = samples.filter { it.fix != null }.distinctBy { it.fix!!.at }
    require(valid.size >= 2) { "At least two GPS fixes are required for export." }
    fun stamp(t: Long) = Instant.ofEpochMilli(t).toString()
    append("""<?xml version="1.0" encoding="UTF-8"?><TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2"><Activities><Activity Sport="Biking"><Id>${stamp(ride.startedAt)}</Id><Lap StartTime="${stamp(ride.startedAt)}"><TotalTimeSeconds>${samples.last().elapsedMs/1000.0}</TotalTimeSeconds><DistanceMeters>${samples.last().distanceM}</DistanceMeters><Calories>0</Calories><Intensity>Active</Intensity><TriggerMethod>Manual</TriggerMethod><Track>""")
    var previous: Sample? = null
    for (s in valid) {
        val f = s.fix!!
        if (previous != null && (s.segment != previous!!.segment || s.at-previous!!.at>15000)) append("</Track><Track>")
        append("<Trackpoint><Time>${stamp(f.at)}</Time><Position><LatitudeDegrees>${f.lat}</LatitudeDegrees><LongitudeDegrees>${f.lon}</LongitudeDegrees></Position>")
        f.altitude?.let { append("<AltitudeMeters>$it</AltitudeMeters>") }
        append("<DistanceMeters>${s.distanceM}</DistanceMeters>")
        s.metrics["heart"]?.value?.let { append("<HeartRateBpm><Value>${it.roundToInt()}</Value></HeartRateBpm>") }
        s.metrics["cadence"]?.value?.let { append("<Cadence>${it.roundToInt().coerceIn(0,254)}</Cadence>") }
        append("<Extensions><ns3:TPX>")
        s.metrics["speed"]?.value?.let { append("<ns3:Speed>$it</ns3:Speed>") }
        append("</ns3:TPX></Extensions></Trackpoint>"); previous = s
    }
    append("</Track></Lap></Activity></Activities></TrainingCenterDatabase>")
}

fun demoSamples(start: Long): List<Sample> = (0..900).map { i ->
    val a = i / 900.0 * 2 * PI; val at = start+i*1000
    val lat = 37.88 + 0.009*sin(a); val lon = -122.58 + 0.012*cos(a) + 0.002*sin(a*5)
    val speed = 4.5+2*sin(a*3); val cadence=72+18*sin(a*4)
    Sample(at, i*1000L, i*1000L, i*4.5, Fix(lat,lon,240+85*sin(a*2),4f,at),
        mapOf("speed" to speed, "mode" to (1+i/300).coerceAtMost(3).toDouble(),
            "assistLevelRaw" to (35+20*sin(a*4)).roundToInt().toDouble(), "cadence" to cadence, "heart" to 130+25*sin(a),
            "battery" to 96-i/90.0).mapValues { Metric(it.value, at, "DEMO") })
}
