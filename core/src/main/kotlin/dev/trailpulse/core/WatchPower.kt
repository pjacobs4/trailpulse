package dev.trailpulse.core

/** A paused ride is still an active session. Losing phone contact must not stop its HR. */
fun watchNeedsHeart(state: RideState, interactive: Boolean, startingUntil: Long, elapsedNow: Long): Boolean =
    (state.recording && state.rideId.isNotBlank()) || interactive || elapsedNow < startingUntil

/** Only awake watch screens subscribe to idle telemetry. Leases expire after crashes/disconnects. */
class WatchStatePublisher {
    private val previews = mutableMapOf<String, Long>()
    private var published: RideState? = null

    fun preview(node: String, visible: Boolean, elapsedNow: Long) {
        if (visible) previews[node] = elapsedNow + 30_000 else previews.remove(node)
    }

    fun shouldPublish(state: RideState, elapsedNow: Long): Boolean {
        previews.entries.removeAll { it.value <= elapsedNow }
        return state.recording || previews.isNotEmpty() || published != controls(state)
    }

    fun didPublish(state: RideState) { published = controls(state) }

    // New telemetry timestamps and values are not control changes. Finishing, saving,
    // readiness and units must still reach a sleeping watch without a subscription.
    private fun controls(state: RideState) = state.copy(sentAt = 0, speedMps = null,
        metrics = emptyMap(), altitudeM = null)
}
