package dev.trailpulse.phone

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.trailpulse.core.*
import org.junit.Assert.*
import org.junit.Test

class PlotGestureTest {
    @Test fun pinchAndButtonsZoomAndResetBothAxesWithoutChangingSignals() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val visibleSignals=java.util.concurrent.atomic.AtomicReference<Set<RouteMetric>>()
        ActivityScenario.launch<MainActivity>(Intent(instrumentation.targetContext,MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity.setContent { MaterialTheme {
                    var selected by remember { mutableStateOf(setOf(RouteMetric.SPEED,RouteMetric.CADENCE)) }
                    SideEffect { visibleSignals.set(selected) }
                    val samples=remember { (0..120).map { i -> Sample(100000L+i*1000,i*1000L,0,i*5.0,
                        metrics=mapOf("speed" to Metric((i%20).toDouble(),100000L+i*1000,"Test"),
                            "cadence" to Metric(70.0+(i%20),100000L+i*1000,"Test"))) } }
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                        CombinedTelemetryPlot(samples,samples.last(),Units.METRIC,selected,{ selected=it })
                    }
                } }
            }
            fun find(predicate: (AccessibilityNodeInfo)->Boolean): AccessibilityNodeInfo? {
                fun visit(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if(n==null) return null
                    if(predicate(n)) return n
                    for(i in 0 until n.childCount) visit(n.getChild(i))?.let { return it }
                    return null
                }
                automation.clearCache()
                return visit(automation.rootInActiveWindow)
            }
            fun node(label: String): AccessibilityNodeInfo {
                repeat(50) {
                    find { it.contentDescription?.toString()==label || it.text?.toString()==label }?.let { return it }
                    Thread.sleep(100)
                }
                error("Missing UI: $label")
            }
            fun click(label: String) {
                var n=node(label)
                while(!n.isClickable && n.parent!=null) n=n.parent
                assertTrue(n.performAction(AccessibilityNodeInfo.ACTION_CLICK)); Thread.sleep(250)
            }
            val full=node("Telemetry plot").stateDescription.toString()
            click("Zoom plot in")
            assertNotEquals("Zoom button must change axes",full,node("Telemetry plot").stateDescription.toString())
            click("Reset axes")
            assertEquals(full,node("Telemetry plot").stateDescription.toString())
            val bounds=Rect(); node("Telemetry plot").getBoundsInScreen(bounds)
            val start=SystemClock.uptimeMillis(); val cx=bounds.centerX().toFloat(); val cy=bounds.centerY().toFloat()
            fun event(action: Int,spread: Float,count: Int=2) {
                val props=Array(count) { i -> MotionEvent.PointerProperties().apply { id=i; toolType=MotionEvent.TOOL_TYPE_FINGER } }
                val coords=Array(count) { i -> MotionEvent.PointerCoords().apply { x=cx+(if(i==0) -spread else spread); y=cy; pressure=1f; size=1f } }
                val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,count,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                assertTrue(automation.injectInputEvent(e,true)); e.recycle()
            }
            val spread=bounds.width()*.12f
            event(MotionEvent.ACTION_DOWN,spread,1)
            event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),spread)
            for(i in 1..10) { event(MotionEvent.ACTION_MOVE,spread*(1+i*.1f)); Thread.sleep(16) }
            event(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),spread*2)
            event(MotionEvent.ACTION_UP,spread*2,1)
            Thread.sleep(250)
            val zoomed=node("Telemetry plot").stateDescription.toString()
            assertNotEquals("Pinch must change both axes",full,zoomed)
            assertNotEquals(full.substringBefore(';'),zoomed.substringBefore(';'))
            assertNotEquals(full.substringAfter(';'),zoomed.substringAfter(';'))
            click("Reset axes")
            assertEquals(full,node("Telemetry plot").stateDescription.toString())
            assertEquals(setOf(RouteMetric.SPEED,RouteMetric.CADENCE),visibleSignals.get())
        }
    }
}
