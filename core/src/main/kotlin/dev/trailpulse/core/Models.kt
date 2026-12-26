package dev.trailpulse.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.*

val wire = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable data class Metric(val value: Double, val at: Long, val source: String)
@Serializable data class Fix(val lat: Double, val lon: Double, val altitude: Double?, val accuracy: Float, val at: Long,
    val verticalAccuracy: Float? = null, val altitudeReference: String = "GNSS ellipsoid")
@Serializable data class Sample(
    val at: Long, val elapsedMs: Long, val movingMs: Long, val distanceM: Double,
    val fix: Fix? = null, val metrics: Map<String, Metric> = emptyMap(), val segment: Int = 0,
    val altitudeM: Double? = null, val ascentM: Double? = null, val descentM: Double? = null
)
@Serializable data class Ride(val id: String, val title: String, val startedAt: Long,
    val endedAt: Long? = null, val demo: Boolean = false, val interrupted: Boolean = false,
    val bikeAddress: String? = null, val bikeName: String? = null, val gearing: Gearing? = null)
@Serializable data class HeartSample(val rideId: String, val id: String, val at: Long, val bpm: Double)
@Serializable data class RideState(val rideId: String = "", val recording: Boolean = false,
    val paused: Boolean = false, val movingMs: Long = 0, val distanceM: Double = 0.0,
    val speedMps: Double? = null, val sentAt: Long = 0, val ready: Boolean = false,
    val imperial: Boolean = false, val startedAt: Long = 0,
    val metrics: Map<String,Metric> = emptyMap(), val altitudeM: Double? = null,
    val ascentM: Double? = null, val descentM: Double? = null,
    val pendingFinishId: String = "", val finishedAt: Long = 0)
@Serializable data class WatchCommand(val id: String, val action: String, val rideId: String = "")
@Serializable data class BatteryAnnouncement(val id: String, val text: String)

/** Once per downward crossing per ride. First reading establishes a baseline, never backfills alerts. */
class BatteryThresholds(val thresholds: Set<Int>) {
    private var previous: Int? = null
    private val fired=mutableSetOf<Int>()
    fun update(percent: Int): Int? {
        if(percent !in 0..100) return null
        val before=previous; previous=percent
        if(before==null) return null
        val crossed=thresholds.filter { it in 1..100 && before>it && percent<=it && it !in fired }
        fired.addAll(crossed)
        return crossed.minOrNull() // one announcement if several thresholds were crossed during a gap
    }
}
@Serializable data class RawEvent(val at: Long, val source: String, val kind: String, val payload: String)

enum class RouteMetric(val key: String, val label: String, val unit: String, val max: Double) {
    SPEED("speed", "Speed", "km/h", 40.0), MODE("mode", "Mode", "", 4.0),
    ASSIST_RAW("assistLevelRaw", "Raw assist", "raw", 254.0), CADENCE("cadence", "Cadence", "rpm", 120.0),
    HEART("heart", "Heart rate", "bpm", 190.0),
    BATTERY("battery", "Battery", "%", 100.0), GEAR("estimatedGear", "Estimated gear", "gear", 12.0);
    fun value(s: Sample): Double? = s.metrics[key]?.value?.let { if (this == SPEED) it * 3.6 else it }
}

fun metricText(key: String, value: Double?): String = when {
    value == null -> "—"
    key == "mode" -> listOf("Off", "Eco", "Trail", "Boost", "Walk").getOrNull(value.toInt()) ?: "Unknown"
    else -> "%.0f".format(java.util.Locale.US, value)
}
fun duration(ms: Long): String = "%d:%02d:%02d".format(ms / 3600000, ms / 60000 % 60, ms / 1000 % 60)
fun meters(a: Fix, b: Fix): Double {
    val r = Math.PI / 180
    val h = sin((b.lat-a.lat)*r/2).pow(2) + cos(a.lat*r)*cos(b.lat*r)*sin((b.lon-a.lon)*r/2).pow(2)
    return 6371000 * 2 * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

/** Device-independent recorder. Call from one serialized context; unknown values stay absent. */
class Recorder(val startedAt: Long) {
    private val channels = mutableMapOf<String, Metric>()
    private var lastFix: Fix? = null
    private var lastTick = 0L
    private var previousMoving = false
    var distanceM = 0.0; private set
    var movingMs = 0L; private set
    var segment = 0; private set
    var paused = false; private set
    private val elevation=ElevationTracker()
    fun restore(s: Sample, elapsed: Long) { distanceM=s.distanceM; movingMs=s.movingMs; segment=s.segment+1; lastTick=elapsed; lastFix=null; previousMoving=false; elevation.restore(s.ascentM,s.descentM) }
    fun pause(value: Boolean) { if (value != paused) { segment++; lastFix = null; previousMoving = false; elevation.breakSegment() }; paused = value }
    fun metric(key: String, value: Double, at: Long, source: String) {
        if (value.isFinite() && at >= (channels[key]?.at ?: 0)) channels[key] = Metric(value, at, source)
    }
    fun clearBikeMetrics() { channels.entries.removeAll { it.value.source.startsWith("BLE") || it.value.source.startsWith("SC-E7000") } }
    fun location(fix: Fix, speed: Double?) {
        if (paused || fix.accuracy > 25 || !fix.lat.isFinite() || abs(fix.lat)>90 || !fix.lon.isFinite() || abs(fix.lon)>180) return
        val previous = lastFix
        if (previous != null) {
            val dt = (fix.at - previous.at) / 1000.0
            if (dt <= 0) return
            val d = meters(previous, fix)
            if (dt > 15) { segment++; elevation.breakSegment() }
            else if (d / dt > 35) return // reject jumps; no impossible distance added
            else if ((speed ?: d/dt) >= 0.7) distanceM += d
            if (speed == null && dt <= 15) metric("speed", d / dt, fix.at, "GPS derived")
        }
        if (speed != null && speed in 0.0..35.0) metric("speed", speed, fix.at, "GPS")
        lastFix = fix
        elevation.update(fix)
    }
    fun sample(now: Long, elapsedMs: Long): Sample {
        val fresh = freshMetrics(channels,now)
        val moving = !paused && (fresh["speed"]?.value ?: 0.0) >= 0.7
        val dt = (elapsedMs - lastTick).coerceIn(0, 2500)
        if (moving && previousMoving) movingMs += dt
        lastTick = elapsedMs; previousMoving = moving
        val freshFix=lastFix?.takeIf { !paused && now-it.at in 0..5000 }
        return Sample(now, elapsedMs, movingMs, distanceM,
            freshFix, if (paused) emptyMap() else fresh, segment,
            elevation.altitudeM.takeIf { freshFix!=null && now-elevation.lastAt in 0..5000 },elevation.ascentM,elevation.descentM)
    }
}

/** Sample-and-hold only from the past, with a finite expiry. Used for delayed watch batches. */
fun mergeHeart(samples: List<Sample>, hearts: List<HeartSample>): List<Sample> {
    val sorted = hearts.sortedBy { it.at }; var i = 0; var last: HeartSample? = null
    return samples.map { s ->
        while (i < sorted.size && sorted[i].at <= s.at) { last = sorted[i]; i++ }
        val h = last
        if (h != null && s.at-h.at <= 8000) s.copy(metrics = s.metrics + ("heart" to Metric(h.bpm, h.at, "Pixel Watch"))) else s
    }
}
