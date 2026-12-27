package dev.trailpulse.core

import kotlin.test.*

class WatchPowerTest {
    @Test fun `idle previews stop when hidden but active and paused rides survive sleep and phone loss`() {
        val idle = RideState()
        assertTrue(watchNeedsHeart(idle, true, 0, 100))
        assertFalse(watchNeedsHeart(idle, false, 0, 100))
        val ride = RideState(rideId = "ride", recording = true, sentAt = 1)
        assertTrue(watchNeedsHeart(ride, false, 0, 999_999))
        assertTrue(watchNeedsHeart(ride.copy(paused = true), false, 0, 999_999))
        assertFalse(watchNeedsHeart(ride.copy(recording = false, pendingFinishId = "ride"), false, 0, 999_999))
    }

    @Test fun `a watch start gets a bounded grace period for phone confirmation`() {
        assertTrue(watchNeedsHeart(RideState(), false, 10_000, 9_999))
        assertFalse(watchNeedsHeart(RideState(), false, 10_000, 10_000))
        assertTrue(watchNeedsHeart(RideState(rideId = "ride", recording = true), false, 10_000, 20_000))
    }

    @Test fun `idle telemetry is silent while controls and recording updates remain immediate`() {
        val publisher = WatchStatePublisher()
        val idle = RideState(ready = true, sentAt = 1)
        assertTrue(publisher.shouldPublish(idle, 1))
        publisher.didPublish(idle)
        for (t in 2L..3_600L) assertFalse(publisher.shouldPublish(idle.copy(sentAt = t,
            speedMps = 5.0, altitudeM = t.toDouble(), metrics = mapOf("heart" to Metric(100.0, t, "watch"))), t))
        assertTrue(publisher.shouldPublish(idle.copy(imperial = true), 4000))
        assertTrue(publisher.shouldPublish(idle.copy(ready = false), 4000))
        val recording = idle.copy(rideId = "ride", recording = true)
        publisher.didPublish(recording)
        assertTrue(publisher.shouldPublish(recording.copy(paused = true), 5000))
        val finished = idle.copy(pendingFinishId = "ride", finishedAt = 6000)
        assertTrue(publisher.shouldPublish(finished, 6000))
        publisher.didPublish(finished)
        assertFalse(publisher.shouldPublish(finished.copy(sentAt = 6001), 6001))
        assertTrue(publisher.shouldPublish(finished.copy(pendingFinishId = ""), 7000))
    }

    @Test fun `visible watch gets live preview until leave or lost subscription expires`() {
        val publisher = WatchStatePublisher()
        val idle = RideState()
        publisher.didPublish(idle)
        publisher.preview("watch", true, 100)
        assertTrue(publisher.shouldPublish(idle, 30_099))
        assertFalse(publisher.shouldPublish(idle, 30_100))
        publisher.preview("watch", true, 40_000)
        publisher.preview("watch", true, 55_000)
        assertTrue(publisher.shouldPublish(idle, 80_000))
        publisher.preview("watch", false, 80_001)
        assertFalse(publisher.shouldPublish(idle, 80_001))
        publisher.preview("old", true, 100_000)
        publisher.preview("new", true, 110_000)
        publisher.preview("old", false, 110_001)
        assertTrue(publisher.shouldPublish(idle, 110_001))
        assertFalse(publisher.shouldPublish(idle, 140_000))
    }

    @Test fun `failed publish remains eligible for retry`() {
        val publisher = WatchStatePublisher()
        assertTrue(publisher.shouldPublish(RideState(), 1))
        assertTrue(publisher.shouldPublish(RideState(), 2))
        publisher.didPublish(RideState())
        assertFalse(publisher.shouldPublish(RideState(), 3))
    }
}
