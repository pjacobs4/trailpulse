package dev.trailpulse.wear

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.ambient.AmbientLifecycleObserver
import android.net.Uri
import android.provider.Settings
import com.google.android.gms.wearable.*
import dev.trailpulse.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.encodeToString
import java.util.UUID

class MainActivity: ComponentActivity() {
    private var ambient by mutableStateOf(false)
    private var ambientTick by mutableIntStateOf(0)
    private var resumed=false
    private var previewLease: Job?=null
    private val ambientObserver by lazy { AmbientLifecycleObserver(this,object: AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) { ambient=true; updateInteractive() }
        override fun onExitAmbient() { ambient=false; updateInteractive() }
        override fun onUpdateAmbient() { ambientTick++ }
    }) }
    private fun heartPermission()=if(Build.VERSION.SDK_INT>=36) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS
    private suspend fun refreshState() {
        val items=Wearable.getDataClient(this).dataItems.await()
        try {
            items.forEach { item -> if(item.uri.path=="/ride/state") item.data?.let { WatchStateCache.accept(this,wire.decodeFromString(it.decodeToString())) } }
            items.forEach { item -> if(item.uri.path=="/settings/watch-layout") item.data?.decodeToString()?.let { WatchStateCache.layout(this,it) } }
            items.forEach { item -> if(item.uri.path=="/settings/units") WatchStateCache.units(this,item.data?.decodeToString()=="true") }
        } finally { items.release() }
    }
    private var heartGranted by mutableStateOf(false)
    private val permissionRequest=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        heartGranted=checkSelfPermission(heartPermission())==PackageManager.PERMISSION_GRANTED
        if(heartGranted) ensureMonitoring() else WatchLive.message.value="Allow heart-rate permission to see live HR"
    }
    private fun ensureMonitoring() {
        if(!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !WatchLive.interactive) return
        heartGranted=checkSelfPermission(heartPermission())==PackageManager.PERMISSION_GRANTED
        if(heartGranted) {
            runCatching { startForegroundService(Intent(this,HeartService::class.java).setAction("MONITOR")) }
                .onFailure { WatchLive.message.value=it.message?:"Could not start automatic heart rate" }
        } else {
            val prefs=getSharedPreferences("heart-session",0)
            if(!prefs.getBoolean("askedHeart",false)) {
                prefs.edit().putBoolean("askedHeart",true).apply()
                permissionRequest.launch(buildList {
                    add(heartPermission()); add(Manifest.permission.ACTIVITY_RECOGNITION)
                    if(Build.VERSION.SDK_INT>=33) add(Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray())
            } else WatchLive.message.value="Allow heart-rate permission to see live HR"
        }
    }
    private fun refreshAndMonitor() { lifecycleScope.launch {
        runCatching { withTimeout(5000) { refreshState() } }
        ensureMonitoring()
    } }
    private fun sendPreviewPresence() {
        // Check visibility when discovery completes so an old resume cannot renew after pause.
        Wearable.getNodeClient(this).connectedNodes.addOnSuccessListener { nodes ->
            nodes.forEach { Wearable.getMessageClient(this).sendMessage(it.id,"/watch/preview",WatchLive.interactive.toString().toByteArray()) }
        }
    }
    private fun updateInteractive() {
        val interactive=resumed && !ambient && getSystemService(PowerManager::class.java).isInteractive
        if(WatchLive.interactive==interactive) return
        WatchLive.interactive=interactive
        HeartService.instance?.visibilityChanged()
        previewLease?.cancel(); previewLease=null
        if(interactive) {
            previewLease=lifecycleScope.launch { while(isActive) { sendPreviewPresence(); delay(15000) } }
            refreshAndMonitor()
        } else sendPreviewPresence()
    }
    override fun onResume() { super.onResume(); resumed=true; updateInteractive() }
    override fun onPause() { resumed=false; updateInteractive(); super.onPause() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); refreshAndMonitor() }
    override fun onDestroy() {
        previewLease?.cancel()
        super.onDestroy()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        WatchStateCache.restore(this); lifecycle.addObserver(ambientObserver)
        setContent { MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xff8ff0b0),background=Color.Black)) {
            val ride by WatchLive.state.collectAsStateWithLifecycle(); val hr by WatchLive.heart.collectAsStateWithLifecycle()
            val active by WatchLive.active.collectAsStateWithLifecycle(); val message by WatchLive.message.collectAsStateWithLifecycle()
            val imperial by WatchLive.imperial.collectAsStateWithLifecycle(); val units=Units.of(imperial)
            val heartAt by WatchLive.heartAt.collectAsStateWithLifecycle()
            val layout by WatchLive.layout.collectAsStateWithLifecycle()
            val scope=rememberCoroutineScope()
            val scroll=rememberScrollState()
            val crownFocus=remember { FocusRequester() }
            LaunchedEffect(ambient) { if(!ambient) crownFocus.requestFocus() }
            var refreshTick by remember { mutableLongStateOf(0L) }; var sending by remember { mutableStateOf(false) }
            fun send(action: String) { scope.launch {
                sending=true
                runCatching {
                    if(action=="START") {
                        WatchLive.startingUntil=SystemClock.elapsedRealtime()+10000
                        HeartService.instance?.visibilityChanged()
                    }
                    val node=Wearable.getNodeClient(this@MainActivity).connectedNodes.await().firstOrNull()?:error("Phone disconnected. Recording on the phone continues.")
                    val command=WatchCommand(UUID.randomUUID().toString(),action,if(action.endsWith("_FINISHED")) ride.pendingFinishId else ride.rideId)
                    Wearable.getMessageClient(this@MainActivity).sendMessage(node.id,"/ride/command",wire.encodeToString(command).toByteArray()).await()
                    WatchLive.message.value=if(action=="START") "Waiting for phone to start…" else "Waiting for phone confirmation…"
                }.onFailure {
                    WatchLive.startingUntil=0; HeartService.instance?.visibilityChanged()
                    WatchLive.message.value=it.message?:"Command failed"
                }
                delay(2500); sending=false
            } }
            LaunchedEffect(Unit) {
                runCatching {
                    HeartOutbox(this@MainActivity).flush()
                }
            }
            LaunchedEffect(ambient) {
                if(!ambient) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while(isActive) { refreshTick++; delay(1000) }
                }
            }
            // Sensor and phone updates can arrive after the last periodic tick. Refresh
            // the display clock on every arrival so new values never look future-dated.
            val now=remember(ride,hr,heartAt,refreshTick) { System.currentTimeMillis() }
            val stale=!watchReadingFresh(ride.sentAt,now,10000)
            if(ambient) Surface(Modifier.fillMaxSize(),color=Color.Black) {
                Column(Modifier.fillMaxSize().offset(x=(ambientTick%5-2).dp).padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Text("TRAILPULSE",color=Color.LightGray,fontSize=11.sp)
                    Text(if(ride.recording) "Ride recording" else "HR paused · saving battery",color=Color.White,fontSize=17.sp)
                    Text("Raise wrist for live data",color=Color.Gray,fontSize=11.sp)
                }
            } else Surface(Modifier.fillMaxSize(),color=Color.Black) { Column(Modifier.fillMaxSize()
                .onRotaryScrollEvent { event -> scope.launch { scroll.scrollBy(event.verticalScrollPixels) }; true }
                .focusRequester(crownFocus).focusable().verticalScroll(scroll).padding(horizontal=24.dp,vertical=28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Text("TRAILPULSE",fontSize=11.sp,letterSpacing=2.sp,color=Color(0xff8ff0b0))
                val fields=layout.normalized().fields.mapNotNull { id -> WatchField.entries.firstOrNull { it.id==id } }
                @Composable fun value(field: WatchField,large: Boolean=false) {
                    Text(field.display(ride,units,now,hr,heartAt),fontSize=if(large) 27.sp else 20.sp,
                        fontWeight=FontWeight.SemiBold,color=if(field==WatchField.HEART) Color(0xffff909d) else Color.White)
                    Text(field.label.uppercase(),fontSize=9.sp,color=Color.Gray)
                }
                value(fields.first(),true)
                fields.drop(1).chunked(2).forEach { pair -> Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    pair.forEach { field -> Column(Modifier.weight(1f).padding(vertical=3.dp),horizontalAlignment=Alignment.CenterHorizontally) { value(field) } }
                } }
                if(active && now-heartAt>10000) Text("Waiting for fresh heart rate",fontSize=10.sp,color=Color(0xffffc463))
                if(stale && ride.recording) Text("Phone update delayed · totals frozen",color=Color(0xffffc463),fontSize=10.sp)
                if(ride.paused) Text("PAUSED",color=Color(0xffffc463))
                Text(message,fontSize=10.sp)
                if(!heartGranted) TextButton(onClick={ startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName"))) }) { Text("Permissions") }
                if(ride.pendingFinishId.isNotBlank()) {
                    Text("Ride finished",fontSize=17.sp)
                    Button(onClick={ send("SAVE_FINISHED") },enabled=!sending) { Text("Save ride") }
                    OutlinedButton(onClick={ send("DELETE_FINISHED") },enabled=!sending) { Text("Delete ride") }
                    Text("Delete keeps a recovery copy on your phone.",fontSize=10.sp)
                } else if(!ride.recording) Button(onClick={ send("START") },enabled=!sending) { Text("Start ride") }
                else {
                    OutlinedButton(onClick={ send("PAUSE") },enabled=!sending) { Text(if(ride.paused) "Resume" else "Pause") }
                    Button(onClick={ send("FINISH") },enabled=!sending) { Text("Finish") }
                }
                if(!ride.ready && !ride.recording) Text("First enable Ready for watch control in phone Settings.",fontSize=10.sp)
            } }
        } }
    }
}
