package dev.trailpulse.wear

import android.content.Intent
import android.os.Build
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.trailpulse.core.RideState
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Real service + Health Services transitions. Never create synthetic rides on a physical watch. */
class WatchPowerTest {
    @Test fun previewStopsInBackgroundAndRecordingSurvivesUntilFinish() {
        assumeTrue("Use an isolated Wear OS emulator", Build.HARDWARE == "ranchu")
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val exercise = HealthServices.getClient(context).exerciseClient
        fun onMain(block: () -> Unit) = instrument.runOnMainSync(block)
        fun waitFor(label: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (System.nanoTime() < deadline) {
                var done = false
                onMain { done = condition() }
                if (done) return
                Thread.sleep(100)
            }
            fail("$label: ${WatchLive.message.value}")
        }
        fun phone(state: RideState) = onMain { WatchStateCache.accept(context, state.copy(sentAt = System.currentTimeMillis())) }
        phone(RideState())
        try {
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                waitFor("Preview starts automatically") { WatchLive.active.value }
                scenario.moveToState(Lifecycle.State.CREATED)
                waitFor("Idle service stops when app is hidden") { HeartService.instance == null && !WatchLive.active.value }
                assertNotEquals(ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS,
                    exercise.getCurrentExerciseInfoAsync().get(10, TimeUnit.SECONDS).exerciseTrackedStatus)

                scenario.moveToState(Lifecycle.State.RESUMED)
                waitFor("Preview resumes automatically") { WatchLive.active.value }
                // Start followed immediately by screen loss must survive the confirmation gap.
                onMain { WatchLive.startingUntil = android.os.SystemClock.elapsedRealtime() + 10_000 }
                scenario.moveToState(Lifecycle.State.CREATED)
                Thread.sleep(500)
                onMain { assertNotNull(HeartService.instance) }
                val ride = RideState(rideId = "power-test", recording = true, startedAt = System.currentTimeMillis())
                phone(ride)
                waitFor("Recording starts after background confirmation") { WatchLive.message.value == "Heart rate recording" }
                phone(ride.copy(paused = true))
                Thread.sleep(1500)
                onMain { assertTrue(WatchLive.active.value); assertNotNull(HeartService.instance) }
                assertEquals(ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS,
                    exercise.getCurrentExerciseInfoAsync().get(10, TimeUnit.SECONDS).exerciseTrackedStatus)

                phone(RideState(pendingFinishId = ride.rideId, finishedAt = System.currentTimeMillis()))
                waitFor("Finish while hidden removes sensor service") { HeartService.instance == null && !WatchLive.active.value }
                assertNotEquals(ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS,
                    exercise.getCurrentExerciseInfoAsync().get(10, TimeUnit.SECONDS).exerciseTrackedStatus)
            }
        } finally {
            phone(RideState())
            onMain { WatchLive.interactive = false; WatchLive.startingUntil = 0; HeartService.instance?.end() }
            waitFor("Test cleanup") { HeartService.instance == null }
        }
    }
}
