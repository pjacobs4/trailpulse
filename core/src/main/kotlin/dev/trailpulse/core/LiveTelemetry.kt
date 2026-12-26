package dev.trailpulse.core

import kotlinx.serialization.Serializable

fun freshMetrics(channels: Map<String,Metric>,now: Long): Map<String,Metric> = channels.filter { (key,m) ->
    m.value.isFinite() && now-m.at in 0..(if(key=="battery") 60000L else 8000L)
}

/** Preview messages have no ride ID. Only points within the current ride may be saved. */
fun heartForRide(h: HeartSample,ride: Ride?,now: Long): HeartSample? {
    if(ride==null || ride.endedAt!=null || h.bpm !in 25.0..240.0 || h.at !in ride.startedAt..now) return null
    if(h.rideId.isNotBlank() && h.rideId!=ride.id) return null
    return h.copy(rideId=ride.id)
}

@Serializable data class HeartWindow(val rideId: String,val from: Long,val until: Long? = null)

/** Route late sensor batches by measurement time, never by the ride current at delivery time. */
class HeartWindows(initial: List<HeartWindow> = emptyList()) {
    var windows: List<HeartWindow> = initial; private set
    private var lastStateAt=0L
    fun observe(state: RideState) {
        if(state.sentAt<lastStateAt) return
        lastStateAt=state.sentAt
        val id=state.rideId.takeIf { state.recording && it.isNotBlank() }
        val active=windows.lastOrNull { it.until==null }
        if(active?.rideId==id) return
        val boundary=if(id!=null && state.startedAt>0) state.startedAt else state.finishedAt.takeIf { it>0 } ?: state.sentAt
        windows=windows.map { if(it.until==null) it.copy(until=boundary.coerceAtLeast(it.from)) else it }
        if(id!=null) windows=windows+HeartWindow(id,boundary)
        windows=windows.takeLast(8)
    }
    fun rideAt(at: Long): String = windows.lastOrNull { at>=it.from && (it.until==null || at<it.until) }?.rideId.orEmpty()
}
