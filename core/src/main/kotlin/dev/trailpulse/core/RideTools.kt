package dev.trailpulse.core

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Persist the local start date in the name, so saving after midnight keeps the ride's date. */
fun defaultRideTitle(bikeName: String?, startedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val name=bikeName?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it ride" } ?: "Bike ride"
    val date=Instant.ofEpochMilli(startedAt).atZone(zone).format(DateTimeFormatter.ISO_LOCAL_DATE)
    return "$name · $date"
}

enum class Units(val speedLabel: String,val distanceLabel: String,val heightLabel: String) {
    METRIC("km/h","km","m"), IMPERIAL("mph","mi","ft");
    fun speed(mps: Double)=mps*(if(this==IMPERIAL) 2.2369362920544 else 3.6)
    fun distance(meters: Double)=meters/(if(this==IMPERIAL) 1609.344 else 1000.0)
    fun height(meters: Double)=meters*(if(this==IMPERIAL) 3.2808398950131 else 1.0)
    fun routeValue(metric: RouteMetric,s: Sample): Double? = if(metric==RouteMetric.SPEED) s.metrics["speed"]?.value?.let(::speed) else metric.value(s)
    fun routeUnit(metric: RouteMetric)=if(metric==RouteMetric.SPEED) speedLabel else metric.unit
    fun routeMax(metric: RouteMetric)=if(metric==RouteMetric.SPEED) speed(metric.max/3.6) else metric.max
    companion object { fun of(imperial: Boolean)=if(imperial) IMPERIAL else METRIC }
}

/** GPS estimate: median filter + 3 m vertical deadband; never bridge pauses or poor fixes. */
class ElevationTracker {
    private val window=ArrayDeque<Double>()
    private var anchor: Double?=null
    var altitudeM: Double?=null; private set
    var ascentM: Double?=null; private set
    var descentM: Double?=null; private set
    var lastAt=0L; private set
    private var reference: String?=null
    fun breakSegment() { window.clear(); anchor=null; altitudeM=null; lastAt=0 }
    fun restore(ascent: Double?,descent: Double?) { ascentM=ascent; descentM=descent; breakSegment() }
    fun update(fix: Fix) {
        val raw=fix.altitude
        if(raw==null || !raw.isFinite() || raw !in -500.0..9000.0 || (fix.verticalAccuracy?:0f)>15f) { breakSegment(); return }
        if(lastAt>0 && (fix.at<=lastAt)) return
        if(lastAt>0 && fix.at-lastAt>15000 || reference!=fix.altitudeReference) breakSegment()
        reference=fix.altitudeReference
        window.addLast(raw); if(window.size>5) window.removeFirst()
        val filtered=window.sorted()[window.size/2]
        val old=altitudeM; val dt=(fix.at-lastAt)/1000.0
        if(old!=null && dt>0 && abs(filtered-old)/dt>10.0) { breakSegment(); window.add(raw); anchor=raw; altitudeM=raw; lastAt=fix.at; return }
        altitudeM=filtered; lastAt=fix.at
        if(ascentM==null) { ascentM=0.0; descentM=0.0 }
        val prior=anchor
        if(prior==null) anchor=filtered
        else if(abs(filtered-prior)>=3.0) {
            val delta=filtered-prior
            if(delta>0) ascentM=(ascentM?:0.0)+delta else descentM=(descentM?:0.0)-delta
            anchor=filtered
        }
    }
}

/** Serial durable writes. Admission and close share a lock so late sensor callbacks cannot crash. */
class ClosingWorkQueue {
    private val executor=Executors.newSingleThreadExecutor()
    private var closed=false
    @Synchronized fun submit(work: ()->Unit): Boolean {
        if(closed) return false
        executor.execute(work); return true
    }
    @Synchronized fun close() { if(!closed) { closed=true; executor.shutdown() } }
    fun awaitClosed(timeoutMs: Long)=executor.awaitTermination(timeoutMs,TimeUnit.MILLISECONDS)
}
