package dev.trailpulse.phone

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.trailpulse.core.*
import org.junit.Assert.*
import org.junit.Test
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class MapGestureTest {
    @Test fun pinchZoomsOutWithoutScrollingAndOutsideGestureStillScrolls() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val intent=Intent(instrumentation.targetContext,MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val list=AtomicReference<LazyListState>()
            val events=java.util.concurrent.CopyOnWriteArrayList<String>()
            scenario.onActivity { activity ->
                activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val callback=activity.window.callback
                activity.window.callback=object: android.view.Window.Callback by callback {
                    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                        events.add("${event.actionMasked}/${event.pointerCount}")
                        return callback.dispatchTouchEvent(event)
                    }
                }
                activity.setContent {
                MaterialTheme {
                    val state=rememberLazyListState(); list.set(state)
                    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(),state=state) {
                        item { Spacer(Modifier.height(50.dp)) }
                        item { RouteMap(listOf(Sample(1000,0,0,0.0,Fix(37.0,-122.0,0.0,3f,1000))),RouteMetric.SPEED,null,
                            Modifier.fillMaxWidth().height(280.dp)) }
                        item { Text("Scroll here outside the map",Modifier.fillMaxWidth().height(850.dp)) }
                    }
                }
            } }
            instrumentation.waitForIdleSync()
            val map=AtomicReference<MapLibreMap>(); val mapView=AtomicReference<MapView>()
            val latch=CountDownLatch(1)
            fun find(v: View): MapView? {
                if(v is MapView) return v
                if(v is ViewGroup) for(i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
                return null
            }
            repeat(50) {
                if(mapView.get()==null) {
                    scenario.onActivity { activity -> mapView.set(find(activity.window.decorView)) }
                    if(mapView.get()==null) Thread.sleep(100)
                }
            }
            assertNotNull("Map view must finish composing",mapView.get())
            scenario.onActivity { mapView.get().setOnTouchListener { _,e ->
                events.add("map:${e.actionMasked}/${e.pointerCount}/${e.x.toInt()},${e.y.toInt()}"); false
            }; mapView.get().getMapAsync { m -> map.set(m); latch.countDown() } }
            assertTrue(latch.await(10,TimeUnit.SECONDS))
            repeat(50) {
                var settled=false
                scenario.onActivity { settled=map.get().cameraPosition.zoom>1 && mapView.get().width>0 }
                if(!settled) Thread.sleep(100)
            }
            var zoom=0.0; val position=IntArray(2); var width=0; var height=0; var offset=0
            scenario.onActivity {
                zoom=map.get().cameraPosition.zoom; mapView.get().getLocationOnScreen(position)
                width=mapView.get().width; height=mapView.get().height; offset=list.get().firstVisibleItemScrollOffset
            }
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                java.io.File(instrumentation.targetContext.cacheDir,"map-test-before.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle()
            }
            val cx=position[0]+width*.45f; val cy=position[1]+height*.5f
            val start=SystemClock.uptimeMillis()
            fun event(action: Int,separation: Float,count: Int=2) {
                val props=Array(count) { i -> MotionEvent.PointerProperties().apply { id=i; toolType=MotionEvent.TOOL_TYPE_FINGER } }
                val coords=Array(count) { i -> MotionEvent.PointerCoords().apply {
                    x=cx+(if(i==0) -separation else separation); y=cy+(if(i==0) -separation/3 else separation/3); pressure=1f; size=1f
                } }
                val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,count,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                assertTrue("Gesture injection failed",instrumentation.uiAutomation.injectInputEvent(e,true)); e.recycle()
            }
            val spread=width*.24f
            event(MotionEvent.ACTION_DOWN,spread,1)
            event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),spread)
            // MapLibre requires a minimum pinch speed (0.6 dp/ms), so inject above it.
            for(step in 1..8) { event(MotionEvent.ACTION_MOVE,spread*(1-step*.0875f)); Thread.sleep(8) }
            event(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),spread*.3f)
            event(MotionEvent.ACTION_UP,spread*.3f,1)
            Thread.sleep(500)
            scenario.onActivity {
                assertTrue("Pinch must reduce map zoom ($zoom -> ${map.get().cameraPosition.zoom}; parent ${list.get().firstVisibleItemIndex}:${list.get().firstVisibleItemScrollOffset}; map ${width}x${height} at ${position.toList()}; events ${events.toList()})",map.get().cameraPosition.zoom<zoom-.25)
                assertEquals("Pinch must not scroll the parent",offset,list.get().firstVisibleItemScrollOffset)
                assertEquals(0,list.get().firstVisibleItemIndex)
            }
            val down=SystemClock.uptimeMillis(); val x=width*.4f; val y=position[1]+height+140f
            fun outside(action: Int,yy: Float) {
                val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,yy,0).apply { source=InputDevice.SOURCE_TOUCHSCREEN }
                assertTrue("Scroll injection failed",instrumentation.uiAutomation.injectInputEvent(e,true));e.recycle()
            }
            outside(MotionEvent.ACTION_DOWN,y)
            for(step in 1..12) { outside(MotionEvent.ACTION_MOVE,y-step*20); Thread.sleep(20) }
            outside(MotionEvent.ACTION_UP,y-240)
            Thread.sleep(300)
            scenario.onActivity { assertTrue("Scrolling outside map must remain usable; events ${events.toList()}",list.get().firstVisibleItemIndex>0 || list.get().firstVisibleItemScrollOffset>offset) }
        }
    }
}
