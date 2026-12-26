package dev.trailpulse.phone

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.CapabilityClient
import dev.trailpulse.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.guava.await
import kotlinx.serialization.encodeToString
import java.io.File
import java.text.DateFormat
import java.util.*
import java.util.zip.*
import kotlin.math.abs

private val accent=Color(0xff8ff0b0)
class MainActivity: ComponentActivity() {
    private var stravaCallback by mutableStateOf<String?>(null)
    private fun acceptStravaIntent(intent: Intent?) {
        intent?.data?.toString()?.takeIf(PersonalStrava::isCallback)?.let { stravaCallback=it }
    }
    override fun onCreate(state: Bundle?) { super.onCreate(state); acceptStravaIntent(intent); setContent { TrailApp() } }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); acceptStravaIntent(intent) }
    @Composable private fun TrailApp() {
        val scheme=darkColorScheme(primary=accent,background=Color(0xff0b1318),surface=Color(0xff14212a),secondary=Color(0xff76cef0))
        MaterialTheme(colorScheme=scheme) {
            val scope=rememberCoroutineScope(); val db=remember { RideDb.get(this) }; val strava=remember { StravaClient.get(this) }
            var tab by remember { mutableIntStateOf(0) }; var metric by remember { mutableStateOf(RouteMetric.SPEED) }
            val ride by RideLive.ride.collectAsStateWithLifecycle(); val recordedSample by RideLive.sample.collectAsStateWithLifecycle()
            val liveMetrics by LiveSensors.metrics.collectAsStateWithLifecycle(); val liveFix by LiveSensors.fix.collectAsStateWithLifecycle()
            var refreshTick by remember { mutableLongStateOf(0L) }
            LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while(isActive) { refreshTick++; delay(1000) } } }
            // Sensor arrivals can occur after the last timer tick. Re-read the clock for
            // each arrival so a new measurement is not rejected as future-dated.
            val now=remember(liveMetrics,liveFix,refreshTick) { System.currentTimeMillis() }
            val bikes=remember { BikeStore.get(this) }; val bikeRegistry by bikes.state.collectAsStateWithLifecycle()
            val bikeAddress by BikeStatus.connectedAddress.collectAsStateWithLifecycle()
            val gearing=if(ride!=null) ride?.gearing else bikeRegistry.find(bikeAddress)?.gearing
            val readings=withEstimatedGear(freshMetrics(liveMetrics,now),gearing,now)
            val currentFix=liveFix?.takeIf { now-it.at in 0..5000 }
            val sample=(recordedSample ?: Sample(now,0,0,0.0)).copy(metrics=readings,fix=currentFix,
                altitudeM=if(ride==null) currentFix?.altitude else recordedSample?.altitudeM)
            var openingWatch by remember { mutableStateOf(false) }
            val route by RideLive.route.collectAsStateWithLifecycle(); val paused by RideLive.paused.collectAsStateWithLifecycle()
            val pendingFinish by RideLive.pendingFinish.collectAsStateWithLifecycle()
            val ready by RideLive.ready.collectAsStateWithLifecycle(); val status by RideLive.message.collectAsStateWithLifecycle()
            val bikeConnected by BikeStatus.connected.collectAsStateWithLifecycle(); val bikeName by BikeStatus.connectedName.collectAsStateWithLifecycle()
            val bikeStatus by BikeStatus.status.collectAsStateWithLifecycle()
            val connectedBikeName=bikeRegistry.find(bikeAddress)?.name ?: bikeName
            var recordings by remember { mutableStateOf<List<Ride>>(emptyList()) }; var selected by remember { mutableStateOf<Ride?>(null) }
            var deletedRecordings by remember { mutableStateOf(false) }; var recordingSearch by remember { mutableStateOf("") }
            var replay by remember { mutableStateOf<List<Sample>>(emptyList()) }; var cursorTime by remember { mutableFloatStateOf(0f) }
            var busy by remember { mutableStateOf(false) }; var notice by remember { mutableStateOf("") }
            var stravaRevision by remember { mutableIntStateOf(0) }
            LaunchedEffect(stravaCallback) {
                val callback=stravaCallback
                try {
                    strava.importLocalSetup()?.let { notice=it; tab=4; stravaRevision++ }
                    if(callback!=null) {
                        tab=4; notice="Completing Strava sign-in…"
                        strava.authorize(callback)
                        notice="Strava connected. Choose a saved recording to upload as an E-Mountain Bike Ride."
                        stravaRevision++
                    }
                } catch(e: Exception) {
                    if(e is CancellationException) throw e
                    notice=e.message?:"Could not connect to Strava."
                } finally {
                    if(callback!=null) { stravaCallback=null; intent.data=null }
                }
            }

            var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
            fun openWatch() { scope.launch {
                openingWatch=true
                runCatching { withTimeout(15000) {
                    val nodes=Wearable.getNodeClient(this@MainActivity).connectedNodes.await()
                    check(nodes.isNotEmpty()) { "Connect your watch to the phone first." }
                    val capable=Wearable.getCapabilityClient(this@MainActivity).getCapability("trailpulse_live_hr_v04",CapabilityClient.FILTER_REACHABLE).await().nodes
                    val node=capable.sortedByDescending { it.isNearby }.firstOrNull()
                        ?: error("Install TrailPulse watch 0.4.0 first, then keep the watch connected.")
                    RemoteActivityHelper(this@MainActivity).startRemoteActivity(
                        Intent(Intent.ACTION_VIEW,Uri.parse("trailpulse://watch/live")).addCategory(Intent.CATEGORY_BROWSABLE),node.id).await()
                    notice="Watch app requested · allow heart-rate permission on the watch if prompted."
                } }.onFailure { notice=it.message?:"Could not open the watch app. Check its connection and try again." }
                openingWatch=false
            } }
            val prefs=remember { getSharedPreferences("settings",0) }
            var plotSignals by remember { mutableStateOf(prefs.getStringSet("plotSignals",setOf("speed","cadence","heart")).orEmpty().mapNotNull { key -> RouteMetric.entries.firstOrNull { it.key==key } }.toSet()) }
            fun chooseSignals(value: Set<RouteMetric>) { plotSignals=value; prefs.edit().putStringSet("plotSignals",value.map { it.key }.toSet()).apply() }
            LaunchedEffect(Unit) {
                RideLive.pendingFinish.value=withContext(Dispatchers.IO) { db.pendingFinish() }
                runCatching { WatchLayoutSettings.publish(this@MainActivity,WatchLayoutSettings.load(this@MainActivity)) }
            }
            var imperial by remember { mutableStateOf(prefs.getBoolean("imperial",false)) }
            val units=Units.of(imperial)
            var keepScreen by remember { mutableStateOf(prefs.getBoolean("keepScreen",true)) }
            val permissionLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
                val needed=listOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN)
                if(needed.all { checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }) pendingAction?.invoke()
                else notice="Precise location and Nearby devices permissions are needed to record and connect. Enable them in Android app settings."
                pendingAction=null
            }
            fun command(action: String,address: String?=null) {
                val required=buildList { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN); if(Build.VERSION.SDK_INT>=33) add(Manifest.permission.POST_NOTIFICATIONS) }
                val run={ runCatching { RecordingService.command(this@MainActivity,action,address) }.onFailure { notice=it.message?:"Could not start recorder" }; Unit }
                if(required.take(4).all { checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }) run()
                else { pendingAction=run; permissionLauncher.launch(required.toTypedArray()) }
            }
            LaunchedEffect(ride,keepScreen) {
                if(ride!=null && keepScreen) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            LaunchedEffect(tab,deletedRecordings,ride,pendingFinish) { if(tab==2) {
                recordings=withContext(Dispatchers.IO) { db.rides(deletedRecordings) }
                selected=selected?.let { current -> recordings.firstOrNull { it.id==current.id } }
            } }
            fun recordingChanged(updated: Ride?, message: String) {
                if(updated==null) { selected=null; replay=emptyList() }
                else if(selected?.id==updated.id) selected=updated
                notice=message
                scope.launch { recordings=withContext(Dispatchers.IO) { db.rides(deletedRecordings) } }
            }
            fun openRide(r: Ride) { scope.launch { selected=r; replay=withContext(Dispatchers.IO) { db.samples(r.id) }; cursorTime=replay.firstOrNull()?.elapsedMs?.toFloat()?:0f; tab=2 } }
            fun export(r: Ride,full: Boolean) { scope.launch {
                busy=true
                runCatching { withContext(Dispatchers.IO) {
                    val dir=File(cacheDir,"exports").apply { mkdirs() }; val ss=db.samples(r.id)
                    val file=File(dir,"${r.id}.${if(full) "zip" else "tcx"}")
                    if(full) ZipOutputStream(file.outputStream()).use { zip ->
                        fun entry(name: String,text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
                        entry("ride.json",wire.encodeToString(r)); entry("samples.jsonl",ss.joinToString("\n") { wire.encodeToString(it) })
                        entry("raw-events.jsonl",db.rawJson(r.id).joinToString("\n")); entry("heart.jsonl",db.heartJson(r.id).joinToString("\n"))
                    } else file.writeText(tcx(r,ss))
                    file
                } }.onSuccess { file ->
                    val uri=FileProvider.getUriForFile(this@MainActivity,"$packageName.files",file)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(if(full) "application/zip" else "application/vnd.garmin.tcx+xml").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Export ride"))
                }.onFailure { notice=it.message?:"Export failed" }; busy=false
            } }
            pendingFinish?.let { finished ->
                fun decide(deleted: Boolean) { scope.launch {
                    busy=true
                    try { withContext(Dispatchers.IO) { RecordingDecisions.resolve(this@MainActivity,finished.id,deleted) } }
                    catch(e: Exception) { notice=e.message?:"Could not save the choice. Your data is retained." }
                    finally { busy=false }
                } }
                AlertDialog(onDismissRequest={},title={ Text("Ride finished") },
                    text={ Text("${finished.title}\n\nRecording has stopped. Save this ride, or delete it from your list. Deleted rides remain recoverable in Recently deleted.") },
                    confirmButton={ TextButton(onClick={ decide(false) },enabled=!busy) { Text("Save ride") } },
                    dismissButton={ TextButton(onClick={ decide(true) },enabled=!busy) { Text("Delete ride") } })
            }
            Surface(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(18.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("TRAILPULSE",fontWeight=FontWeight.Black,letterSpacing=3.sp,fontSize=23.sp); Text(if(bikeConnected) connectedBikeName else "SC-E7000 RIDE RECORDER",color=accent,fontSize=10.sp,letterSpacing=2.sp) }
                    if(ride!=null) Text(if(paused) "● PAUSED" else "● REC",color=if(paused) Color(0xffffc463) else accent,fontWeight=FontWeight.Bold)
                }
                Surface(color=if(bikeConnected) Color(0xff173c2b) else Color(0xff26313a)) {
                    Text(if(bikeConnected) "● Bike connected · $connectedBikeName" else "○ Bike disconnected"+ (bikeRegistry.lastConnected()?.let { " · Last: ${it.name}" }?:""),Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=8.dp),color=if(bikeConnected) accent else Color(0xffb7c4ce),fontSize=12.sp)
                }
                NavigationBar(containerColor=Color(0xff14212a)) {
                    listOf("Ride","Route","Recordings","Bikes","Settings").forEachIndexed { i,label -> NavigationBarItem(selected=tab==i,onClick={ tab=i },icon={ Text(listOf("◉","⌁","▤","◇","⚙")[i],fontSize=22.sp) },label={ Text(label,fontSize=11.sp) }) }
                }
                if(notice.isNotBlank()) Surface(color=Color(0xff263c48)) { Row(Modifier.padding(12.dp)) { Text(notice,Modifier.weight(1f),fontSize=12.sp); TextButton(onClick={ notice="" }) { Text("OK") } } }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when(tab) {
                    0 -> Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Text(status,color=accent,fontSize=12.sp)
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                            Text("♥ ${metricText("heart",readings["heart"]?.value)} bpm",color=Color(0xffff909d),fontSize=18.sp)
                            OutlinedButton(onClick={ openWatch() },enabled=!openingWatch) { Text(if(openingWatch) "Opening…" else "Open watch app") }
                        }
                        Text(if(readings["speed"]!=null) "GPS SPEED" else "BIKE SPEED",fontSize=12.sp,letterSpacing=2.sp)
                        Row(verticalAlignment=Alignment.Bottom) { Text((readings["speed"]?:readings["bikeSpeed"])?.value?.let { "%.1f".format(units.speed(it)) }?:"—",fontSize=78.sp,fontWeight=FontWeight.Light); Text(" ${units.speedLabel}",Modifier.padding(bottom=15.dp),color=Color(0xff99abb8)) }
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) { Stat("MOVING",duration(sample?.movingMs?:0),Modifier.weight(1f)); Stat("DISTANCE","%.2f ${units.distanceLabel}".format(units.distance(sample?.distanceM?:0.0)),Modifier.weight(1f)) }
                        ElevationStats(sample,units)
                        val cells=listOf("mode" to "ASSIST MODE", "battery" to "BIKE BATTERY %", "cadence" to "CADENCE rpm", "assistLevelRaw" to "RAW ASSIST LEVEL", "estimatedGear" to "ESTIMATED GEAR")
                        cells.chunked(2).forEach { pair -> Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) { pair.forEach { (key,title) -> Stat(title,metricText(key,sample?.metrics?.get(key)?.value),Modifier.weight(1f)) } } }
                        Text("Raw assist is an uncalibrated value, not a percentage.",fontSize=11.sp,color=Color(0xff99abb8))
                        sample.metrics.filterKeys { key -> key !in cells.map { it.first } && key !in setOf("speed","heart","torque","power","accumulatedTorque","pedalBalance") }.forEach { (key,value) ->
                            val label=mapOf("bikeSpeed" to "Bike speed (${units.speedLabel})","gear" to "Gear", "sensorBattery" to "Sensor battery (%)")[key]?:key
                            Text("$label: ${metricText(key,if(key=="bikeSpeed") units.speed(value.value) else value.value)}",fontSize=12.sp)
                        }
                        if(ride==null) Button(onClick={ command("START") },enabled=pendingFinish==null,modifier=Modifier.fillMaxWidth().height(54.dp)) { Text("Start ride") }
                        else Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick={ command("PAUSE") },modifier=Modifier.weight(1f)) { Text(if(paused) "Resume" else "Pause") }
                            Button(onClick={ command("FINISH") },modifier=Modifier.weight(1f)) { Text("Finish") }
                        }
                        Text("Bike connection",fontWeight=FontWeight.Bold)
                        Text(bikeStatus,fontSize=12.sp)
                        Text("SC-E7000 community decoder: battery, assist, cadence and bike speed. Hardware verification pending. ‘—’ means unavailable or stale. Raw accessible BLE values are preserved while recording.",fontSize=12.sp,color=Color(0xff99abb8))
                        if(!bikeConnected) bikeRegistry.lastConnected()?.let { last -> OutlinedButton(onClick={ command("CONNECT",last.address) }) { Text("Connect ${last.name}") } }
                        OutlinedButton(onClick={ tab=3 }) { Text("Manage bikes") }
                    }
                    1 -> LazyColumn(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        item { MetricPicker(metric,route,units) { metric=it } }
                        if(route.isEmpty()) item { Text("Start recording to see your route. You can also open the demo in Recordings.") }
                        item { RouteMap(route,metric,null,Modifier.fillMaxWidth().height(340.dp)) }
                        item { Text("Pinch or use + / − to zoom. Drag outside the map to scroll.",fontSize=11.sp) }
                        item { CombinedTelemetryPlot(route,route.lastOrNull(),units,plotSignals,::chooseSignals) }
                        item { Text("Online basemap · GPS recording continues without internet",fontSize=11.sp) }
                    }
                    2 -> if(selected==null) LazyColumn(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        item { Text("Your recordings",style=MaterialTheme.typography.headlineSmall) }
                        item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected=!deletedRecordings,enabled=!busy,onClick={ deletedRecordings=false },label={ Text("Saved") })
                            FilterChip(selected=deletedRecordings,enabled=!busy,onClick={ deletedRecordings=true },label={ Text("Recently deleted") })
                        } }
                        item { OutlinedTextField(value=recordingSearch,onValueChange={ recordingSearch=it },singleLine=true,
                            label={ Text("Search recordings") },modifier=Modifier.fillMaxWidth()) }
                        if(deletedRecordings) item { Text("Original recordings and all telemetry are retained. Restore at any time; nothing is automatically deleted.",fontSize=12.sp) }
                        else item { OutlinedButton(enabled=!busy,onClick={ scope.launch {
                            val now=System.currentTimeMillis()-900000; val r=Ride(UUID.randomUUID().toString(),"DEMO · Marin trail loop",now,now+900000,true)
                            withContext(Dispatchers.IO) { db.put(r); demoSamples(now).forEach { db.sample(r.id,it) } }; openRide(r)
                        } }) { Text("Load demo ride") } }
                        val matches=recordings.filter { recordingSearch.isBlank() || it.title.contains(recordingSearch.trim(),true) || it.bikeName.orEmpty().contains(recordingSearch.trim(),true) }
                        if(matches.isEmpty()) item { Text(if(recordingSearch.isNotBlank()) "No matching recordings." else if(deletedRecordings) "No removed recordings." else "No saved recordings yet.") }
                        items(matches,key={ it.id }) { r -> Card(onClick={ if(!busy) openRide(r) },modifier=Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) {
                            Text(r.title,fontWeight=FontWeight.Bold); Text(DateFormat.getDateTimeInstance().format(Date(r.startedAt)),fontSize=12.sp)
                            r.bikeName?.let { Text(it,fontSize=12.sp) }
                            if(r.id==ride?.id) Text("Recording in progress",color=accent,fontSize=12.sp)
                            else if(r.interrupted || r.endedAt==null) Text("Interrupted / recoverable recording",color=Color(0xffffc463),fontSize=12.sp)
                            RecordingActions(r,db,deletedRecordings,r.endedAt!=null && r.id!=ride?.id,busy,{ busy=it },::recordingChanged,{ notice=it })
                        } } }
                    } else {
                        val r=selected!!; val cursor=replay.minByOrNull { abs(it.elapsedMs-cursorTime) }
                        LazyColumn(Modifier.padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            item { TextButton(onClick={ selected=null; scope.launch { recordings=withContext(Dispatchers.IO) { db.rides(deletedRecordings) } } }) { Text("‹ All recordings") }; Text(r.title,style=MaterialTheme.typography.headlineSmall); if(r.demo) Text("SIMULATED DATA",color=Color(0xffffc463))
                                if(deletedRecordings) Text("Recently deleted · original data retained",color=Color(0xffffc463))
                                RecordingActions(r,db,deletedRecordings,r.endedAt!=null && r.id!=ride?.id,busy,{ busy=it },::recordingChanged,{ notice=it })
                                if(r.endedAt==null) Text("Save or finalize this recording before renaming or removing it.",fontSize=12.sp)
                            }
                            item { MetricPicker(metric,replay,units) { metric=it }; RouteMap(replay,metric,cursor,Modifier.fillMaxWidth().height(300.dp)) }
                            item {
                                Text("${duration(cursor?.elapsedMs?:0)} elapsed   ·   %.2f ${units.distanceLabel}".format(units.distance(cursor?.distanceM?:0.0)))
                                val min=replay.firstOrNull()?.elapsedMs?.toFloat()?:0f; val max=(replay.lastOrNull()?.elapsedMs?.toFloat()?:1f).coerceAtLeast(min+1)
                                Slider(value=cursorTime.coerceIn(min,max),onValueChange={ cursorTime=it },valueRange=min..max)
                                Text("Drag to move the map marker and all plot cursors",fontSize=11.sp)
                                ElevationStats(cursor,units)
                            }
                            item { CombinedTelemetryPlot(replay,cursor,units,plotSignals,::chooseSignals) }
                            item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick={ export(r,false) },enabled=!busy) { Text("Export TCX") }; OutlinedButton(onClick={ export(r,true) },enabled=!busy) { Text("All data ZIP") } } }
                            if(r.endedAt==null && ride?.id!=r.id) item { OutlinedButton(enabled=!busy,onClick={ scope.launch {
                                val finished=r.copy(endedAt=replay.lastOrNull()?.at?:r.startedAt,interrupted=true)
                                withContext(Dispatchers.IO) { db.put(finished) }; selected=finished; notice="Recovered samples saved. Any interruption remains a gap."
                            } }) { Text("Finalize interrupted ride") } }
                            item { Button(onClick={ scope.launch {
                                busy=true; notice="Uploading as an E-Mountain Bike Ride…"
                                runCatching {
                                    val ss=withContext(Dispatchers.IO) { db.samples(r.id) }
                                    val answer=strava.upload(r,tcx(r,ss))
                                    notice=answer.message
                                    var finished=answer.done
                                    repeat(20) { if(!finished) { delay(2000); val upload=strava.poll(r.id); notice=upload.message; finished=upload.done } }
                                    if(!finished) notice="Strava is still processing. Tap upload again to check the same upload."
                                }.onFailure { notice=it.message?:"Upload failed; recording remains saved" }; busy=false
                            } },enabled=!busy && !r.demo && r.endedAt!=null,modifier=Modifier.fillMaxWidth()) { Text("Upload to Strava") }
                                Text("Uploads as an E-Mountain Bike Ride.",fontSize=12.sp)
                                if(r.demo) Text("Demo uploads are disabled.",fontSize=11.sp)
                                TextButton(onClick={ openRide(r) }) { Text("Refresh synced heart rate") }
                            }
                        }
                    }
                    3 -> BikesPage(bikes) { action,address -> command(action,address) }
                    4 -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text("Units",style=MaterialTheme.typography.titleLarge)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf(false to "km/h · km · m",true to "mph · miles · ft").forEach { (value,label) ->
                                FilterChip(selected=imperial==value,onClick={
                                    imperial=value; prefs.edit().putBoolean("imperial",value).apply()
                                    if(RecordingService.instance!=null) command("SETTINGS")
                                    com.google.android.gms.wearable.Wearable.getDataClient(this@MainActivity).putDataItem(
                                        com.google.android.gms.wearable.PutDataRequest.create("/settings/units").setData(value.toString().toByteArray()).setUrgent())
                                },label={ Text(label) })
                            }
                        }
                        Text("Applies to phone, watch, maps and replay. Recordings keep their original metric values.",fontSize=12.sp)
                        WatchSetup(this@MainActivity,::openWatch)
                        WatchLayoutEditor(this@MainActivity)
                        Text("Ride reliability",style=MaterialTheme.typography.titleLarge)
                        Toggle("Ready for watch control",ready) { command(if(it) "ARM" else "DISARM") }
                        Text("Enable before riding to start and save from the watch while the phone is locked. The persistent notification keeps the recorder ready.",fontSize=12.sp)
                        Toggle("Keep phone screen on during a ride",keepScreen) { keepScreen=it; prefs.edit().putBoolean("keepScreen",it).apply() }
                        Text("GPS and BLE recording continue with the screen off. Data is saved every second. Force-stop, power loss and reboots can interrupt recording; saved samples remain available.",fontSize=12.sp)
                        OutlinedButton(onClick={ runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName"))) }.onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName"))) } }) { Text("Open phone battery settings") }
                        Text("In app settings, open App battery usage and allow background usage / Unrestricted, if offered.",fontSize=12.sp)
                        BatterySettings(prefs)
                        OutlinedButton(onClick={
                            if(RecordingService.instance!=null) RecordingService.instance!!.alerts.announce("Test. Bike battery 60 percent")
                            else notice="Enable Ready for watch control first, then test audio."
                        }) { Text("Test battery announcement") }
                        StravaSettings(strava,stravaRevision,
                            openUrl={ url -> startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) },
                            notice={ notice=it },changed={ stravaRevision++ })
                    }
                }
            } }
        }
    }
}

@Composable private fun Stat(label: String,value: String,modifier: Modifier=Modifier) {
    Surface(modifier,shape=RoundedCornerShape(16.dp),color=Color(0xff172630)) { Column(Modifier.padding(16.dp)) { Text(label,fontSize=10.sp,color=Color(0xffa4b5c1),letterSpacing=1.sp); Text(value,fontSize=25.sp,fontWeight=FontWeight.SemiBold) } }
}
@Composable private fun Toggle(label: String,checked: Boolean,change: (Boolean)->Unit) { Row(verticalAlignment=Alignment.CenterVertically) { Text(label,Modifier.weight(1f)); Switch(checked,change) } }
@Composable private fun BatterySettings(prefs: android.content.SharedPreferences) {
    var enabled by remember { mutableStateOf(prefs.getBoolean("batteryAlerts",true)) }
    var points by remember { mutableStateOf(prefs.getString("batteryPoints","80,60,40,20,10")?:"") }
    var output by remember { mutableStateOf(prefs.getString("batteryOutput","watch")?:"watch") }
    var error by remember { mutableStateOf("") }
    Text("Default battery announcements",style=MaterialTheme.typography.titleLarge)
    Text("Copied when you add a bike. Change a saved bike’s announcements in Bikes → Settings.",fontSize=12.sp)
    Toggle("Announce battery thresholds",enabled) { enabled=it; prefs.edit().putBoolean("batteryAlerts",it).apply() }
    OutlinedTextField(points,{ points=it },label={ Text("Percent thresholds, separated by commas") },supportingText={ Text(error.ifBlank { "Example: 80,60,40,20,10. Applies to the next ride." }) },isError=error.isNotBlank(),modifier=Modifier.fillMaxWidth())
    OutlinedButton(onClick={
        val values=points.split(',').map { it.trim().toIntOrNull() }
        if(values.isEmpty() || values.any { it==null || it !in 1..100 }) error="Use whole percentages from 1 to 100."
        else { points=values.filterNotNull().distinct().sortedDescending().joinToString(","); prefs.edit().putString("batteryPoints",points).apply(); error="" }
    }) { Text("Save thresholds") }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        FilterChip(output=="watch",{ output="watch"; prefs.edit().putString("batteryOutput",output).apply() },label={ Text("Watch → phone fallback") })
        FilterChip(output=="phone",{ output="phone"; prefs.edit().putString("batteryOutput",output).apply() },label={ Text("Phone") })
    }
    Text("Uses a verified bike-battery signal only. It does not substitute phone, watch, or sensor battery. SC-E7000 decoding uses a community-documented profile; verify the percentage against your display.",fontSize=12.sp)
}

@Composable private fun ElevationStats(sample: Sample?,units: Units) {
    fun height(v: Double?)=v?.let { "%.0f %s".format(units.height(it),units.heightLabel) }?:"—"
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Stat("ALTITUDE · GPS ESTIMATE",height(sample?.altitudeM ?: sample?.fix?.altitude),Modifier.fillMaxWidth())
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Stat("TOTAL ASCENT",height(sample?.ascentM),Modifier.weight(1f))
            Stat("TOTAL DESCENT",height(sample?.descentM),Modifier.weight(1f))
        }
    }
}
