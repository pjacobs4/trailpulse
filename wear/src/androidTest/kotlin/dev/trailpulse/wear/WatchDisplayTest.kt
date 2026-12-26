package dev.trailpulse.wear

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.trailpulse.core.*
import org.junit.Assert.*
import org.junit.Test

/** Exercises real Compose rendering on a watch; synthetic preview readings are never persisted. */
class WatchDisplayTest {
    @Test fun freshPhoneUpdatesRemainVisibleBetweenClockTicks() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val automation=instrument.uiAutomation
        val original=WatchLive.state.value; val layout=WatchLive.layout.value; val imperial=WatchLive.imperial.value
        try {
            ActivityScenario.launch<MainActivity>(Intent(instrument.targetContext,MainActivity::class.java)).use { scenario ->
                scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                Thread.sleep(6000) // Let the normal Data Layer refresh finish before the isolated preview.
                fun texts(): List<String> {
                    automation.clearCache()
                    val result=mutableListOf<String>()
                    fun visit(node: AccessibilityNodeInfo?) {
                        if(node==null) return
                        node.text?.toString()?.let { result+=it }
                        for(i in 0 until node.childCount) visit(node.getChild(i))
                    }
                    visit(automation.rootInActiveWindow); return result
                }
                for(index in 0 until 5) {
                    val at=System.currentTimeMillis()+300 // Within permitted phone/watch clock skew.
                    instrument.runOnMainSync {
                        WatchLive.layout.value=WatchLayout(listOf("speed","cadence","battery"))
                        WatchLive.imperial.value=false
                        WatchLive.state.value=RideState(sentAt=at,speedMps=5.0,
                            metrics=mapOf("cadence" to Metric(80.0,at,"Test"),"battery" to Metric(60.0,at,"Test")))
                    }
                    Thread.sleep(120)
                    val visible=texts()
                    assertTrue("Fresh speed must remain visible: $visible","18.0 km/h" in visible)
                    assertTrue("Fresh cadence must remain visible: $visible","80 rpm" in visible)
                    assertTrue("Fresh battery must remain visible: $visible","60%" in visible)
                    Thread.sleep(130)
                }
                instrument.runOnMainSync {
                    WatchLive.state.value=WatchLive.state.value.copy(sentAt=System.currentTimeMillis()-11000)
                }
                Thread.sleep(200)
                assertFalse("Expired speed must not be presented as live","18.0 km/h" in texts())
            }
        } finally {
            instrument.runOnMainSync {
                WatchLive.state.value=original; WatchLive.layout.value=layout; WatchLive.imperial.value=imperial
            }
        }
    }
}
