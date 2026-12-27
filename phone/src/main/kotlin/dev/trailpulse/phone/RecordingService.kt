package dev.trailpulse.phone

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.location.*
import android.net.Uri
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.*
import dev.trailpulse.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.encodeToString
import java.util.UUID
import java.util.concurrent.Executors

object RideLive {
    val ride=MutableStateFlow<Ride?>(null)
    val sample=MutableStateFlow<Sample?>(null)
    val route=MutableStateFlow<List<Sample>>(emptyList())
    val pendingFinish=MutableStateFlow<Ride?>(null)
    val finishedAt=MutableStateFlow(0L)
    val paused=MutableStateFlow(false)
    val message=MutableStateFlow("Ready · start a ride or load the demo")
    val ready=MutableStateFlow(false)
}

class RecordingService: Service(), LocationListener {
    companion object {
        var instance: RecordingService?=null; private set
        fun command(c: Context, action: String, address: String?=null) {
            c.startForegroundService(Intent(c,RecordingService::class.java).setAction(action).putExtra("address",address))
        }
    }
    private val handler=Handler(Looper.getMainLooper())
    private val disk=Executors.newSingleThreadExecutor()
    private lateinit var db: RideDb
    private lateinit var locations: LocationManager
    private lateinit var ble: BikeBle
    private lateinit var bikes: BikeStore
    private var recorder: Recorder?=null
    private var beganMono=0L
    private var elapsedOffset=0L
    private var keepReady=false
    private var saving=false
    private lateinit var wake: PowerManager.WakeLock
    lateinit var alerts: BatteryAlerts; private set
    private val commands=mutableSetOf<String>()
    private val watchPublisher=WatchStatePublisher()
    private val watchScope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private fun diskWork(block: () -> Unit) { disk.execute {
        runCatching(block).onFailure { error -> handler.post {
            recorder?.pause(true); RideLive.paused.value=true; saving=false
            RideLive.message.value="Storage error · recording paused: ${error.message}"
        } }
    } }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate(); instance=this; db=RideDb.get(this)
        RideLive.pendingFinish.value=db.pendingFinish()
        RideLive.finishedAt.value=RideLive.pendingFinish.value?.endedAt?:0
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("ride","Ride recording",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,1,Intent(this,RecordingService::class.java).setAction("FINISH"),PendingIntent.FLAG_IMMUTABLE)
        val notification=NotificationCompat.Builder(this,"ride").setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("TrailPulse").setContentText("Ride recorder and bike connection active")
            .setContentIntent(open).setOngoing(true).addAction(0,"Finish ride",stop).build()
        startForeground(1,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        locations=getSystemService(LocationManager::class.java)
        wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TrailPulse:recording").apply { setReferenceCounted(false) }
        bikes=BikeStore.get(this); alerts=BatteryAlerts(this)
        ble=BikeBle(this,{ e -> RideLive.ride.value?.id?.let { id -> diskWork { db.raw(id,e) } } },
            { k,v,at,src -> LiveSensors.put(k,v,at,src); recorder?.metric(k,v,at,src) },::bikeConnected,
            { LiveSensors.clearBike(); recorder?.clearBikeMetrics() })
        handler.post(tick)
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        when(intent?.action) {
            "START" -> startRide(openWatch=true)
            "PAUSE" -> { recorder?.pause(!RideLive.paused.value); RideLive.paused.value=recorder?.paused?:false; sendState() }
            "SAVE", "FINISH" -> finish()
            "SCAN" -> ble.scan()
            "CONNECT" -> intent.getStringExtra("address")?.let(::connectBike)
            "DISCONNECT" -> { ble.close(); if(recorder==null) { locations.removeUpdates(this); LiveSensors.clearGps() } }
            "ARM" -> { keepReady=true; RideLive.ready.value=true; RideLive.message.value="Ready for watch control · notification must stay active"; autoConnect(); sendState() }
            "DISARM" -> { keepReady=false; RideLive.ready.value=false; if(recorder==null) { sendState(true); stopSelf() } }
            "SETTINGS" -> sendState()
            null -> recover()
        }
        return START_STICKY
    }
    private fun startRide(openWatch: Boolean=false) {
        if(recorder!=null || saving) return
        if(RideLive.pendingFinish.value!=null) { RideLive.message.value="Choose Save or Delete for the finished ride first"; sendState(); return }
        val bike=bikes.state.value.find(BikeStatus.targetAddress.value) ?: bikes.state.value.lastConnected()
        val now=System.currentTimeMillis(); val ride=Ride(UUID.randomUUID().toString(),defaultRideTitle(bike?.name,now),now,
            bikeAddress=bike?.address,bikeName=bike?.name,gearing=bike?.gearing)
        RideLive.finishedAt.value=0; RideLive.ride.value=ride; RideLive.route.value=emptyList(); RideLive.sample.value=null; RideLive.paused.value=false
        recorder=Recorder(now); beganMono=SystemClock.elapsedRealtime(); elapsedOffset=0; saving=false
        freshMetrics(LiveSensors.metrics.value,now).forEach { (key,m) -> recorder?.metric(key,m.value,m.at,m.source) }
        wake.acquire(12*60*60*1000L); alerts.beginRide(bike); autoConnect()
        diskWork { db.rides().filter { it.endedAt==null }.forEach { db.put(it.copy(endedAt=db.samples(it.id).lastOrNull()?.at?:it.startedAt,interrupted=true)) }; db.put(ride); db.raw(ride.id,RawEvent(now,"BLE","inventory",BikeStatus.inventory.value)) }
        RideLive.message.value="Recording · waiting for GPS"
        startLocations()
        sendState()
        // A phone-initiated ride replaces the old always-running watch preview service.
        // Request the watch UI once so while-in-use HR permission can start the ride service.
        if(openWatch) watchScope.launch {
            runCatching { withTimeout(15000) {
                val nodes=Wearable.getCapabilityClient(this@RecordingService)
                    .getCapability("trailpulse_live_hr_v04",CapabilityClient.FILTER_REACHABLE).await().nodes
                val node=nodes.sortedByDescending { it.isNearby }.firstOrNull() ?: return@withTimeout
                RemoteActivityHelper(this@RecordingService).startRemoteActivity(
                    Intent(Intent.ACTION_VIEW,Uri.parse("trailpulse://watch/live")).addCategory(Intent.CATEGORY_BROWSABLE),node.id).await()
            } }.onFailure { android.util.Log.w("TrailPulseWatch","Open the watch app to start ride heart rate",it) }
        }
    }
    private fun startLocations() { runCatching {
        if(!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) RideLive.message.value="Turn on precise GPS · bike telemetry remains live"
        @Suppress("MissingPermission") locations.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000L,0f,this,Looper.getMainLooper())
    }.onFailure { RideLive.message.value="GPS unavailable: ${it.message}" } }
    private fun connectBike(address: String) {
        val bike=bikes.state.value.find(address) ?: return
        val ride=RideLive.ride.value
        if(ride?.bikeAddress!=null && ride.bikeAddress!=bike.address) {
            BikeStatus.status.value="Save the current ride before switching bikes"; return
        }
        LiveSensors.clearBike(); recorder?.clearBikeMetrics()
        runCatching { ble.connect(bike.address) }.onFailure { BikeStatus.status.value="Could not connect: ${it.message}" }
    }
    private fun autoConnect() {
        if(BikeStatus.targetAddress.value!=null) return
        val registry=bikes.state.value
        val bike=RideLive.ride.value?.bikeAddress?.let(registry::find) ?: registry.lastConnected()
        if(bike?.autoConnect==true) connectBike(bike.address)
    }
    private fun bikeConnected(address: String,name: String) {
        val known=bikes.state.value.find(address)
        bikes.connected(address,name.takeIf { it.isNotBlank() } ?: known?.advertisedName ?: "Shimano bike")
        val bike=bikes.state.value.find(address) ?: return
        startLocations()
        if(recorder==null) RideLive.message.value="Live bike data · Start ride to save a recording"
        val ride=RideLive.ride.value
        if(ride!=null && !saving && ride.bikeAddress==null) {
            val updated=ride.copy(title=defaultRideTitle(bike.name,ride.startedAt),bikeAddress=bike.address,bikeName=bike.name,gearing=bike.gearing)
            RideLive.ride.value=updated; alerts.beginRide(bike); diskWork { db.put(updated) }
        }
    }
    fun forgetBike(address: String): Boolean {
        val ride=RideLive.ride.value
        if(ride!=null && (ride.bikeAddress==address || BikeStatus.targetAddress.value==address)) return false
        if(BikeStatus.targetAddress.value==address) ble.close()
        bikes.remove(address); return true
    }
    private val tick=object: Runnable {
        override fun run() {
            val r=recorder; val ride=RideLive.ride.value
            if(r!=null && ride!=null && !saving) {
                val elapsed=elapsedOffset+SystemClock.elapsedRealtime()-beganMono
                if(!wake.isHeld) wake.acquire(12*60*60*1000L)
                val original=r.sample(ride.startedAt+elapsed,elapsed)
                val s=original.copy(metrics=withEstimatedGear(original.metrics,ride.gearing,original.at))
                RideLive.sample.value=s
                if(!r.paused) {
                    diskWork { db.sample(ride.id,s) }
                    RideLive.route.value=(RideLive.route.value+s).takeLast(14400)
                }
                if(r.paused) RideLive.message.value="Paused · readings are live"
                else if(s.fix!=null) RideLive.message.value="Recording · GPS ±${s.fix!!.accuracy.toInt()} m"
                alerts.update(s)
            }
            sendState(); handler.postDelayed(this,1000)
        }
    }
    override fun onLocationChanged(l: Location) {
        val ride=RideLive.ride.value
        val at=if(ride!=null) ride.startedAt+elapsedOffset+(l.elapsedRealtimeNanos/1000000-beganMono)
            else System.currentTimeMillis()-(SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos)/1000000
        val msl=Build.VERSION.SDK_INT>=34 && l.hasMslAltitude()
        val altitude=if(msl) l.mslAltitudeMeters else if(l.hasAltitude()) l.altitude else null
        val vertical=if(msl && l.hasMslAltitudeAccuracy()) l.mslAltitudeAccuracyMeters else if(l.hasVerticalAccuracy()) l.verticalAccuracyMeters else null
        val f=Fix(l.latitude,l.longitude,altitude,l.accuracy,at,vertical,if(msl) "Mean sea level" else "GNSS ellipsoid")
        if(l.accuracy<=25) {
            LiveSensors.fix.value=f
            if(l.hasSpeed() && l.speed in 0f..35f) LiveSensors.put("speed",l.speed.toDouble(),at,"GPS")
        }
        if(ride!=null && !saving) {
            diskWork { db.raw(ride.id,RawEvent(at,"GPS","fix",wire.encodeToString(f))) }
            recorder?.location(f,if(l.hasSpeed()) l.speed.toDouble() else null)
        }
    }
    fun heart(h: HeartSample) { handler.post {
        LiveSensors.heart(h)
        if(!saving) heartForRide(h,RideLive.ride.value,System.currentTimeMillis())?.let { point ->
            recorder?.metric("heart",point.bpm,point.at,"Pixel Watch")
            diskWork { db.heart(point) }
        }
    } }
    private fun sendState(stopped: Boolean=false) {
        val s=RideLive.sample.value; val now=System.currentTimeMillis()
        val ride=RideLive.ride.value
        val gearing=if(ride!=null) ride.gearing else bikes.state.value.find(BikeStatus.connectedAddress.value)?.gearing
        val metrics=withEstimatedGear(freshMetrics(LiveSensors.metrics.value,now),gearing,now)
        val pending=RideLive.pendingFinish.value
        val state=RideState(RideLive.ride.value?.id?:"",!stopped && recorder!=null,RideLive.paused.value,
            s?.movingMs?:0,s?.distanceM?:0.0,metrics["speed"]?.value?:metrics["bikeSpeed"]?.value,System.currentTimeMillis(),keepReady,
            getSharedPreferences("settings",0).getBoolean("imperial",false),ride?.startedAt?:0,
            metrics=metrics,altitudeM=if(ride!=null) s?.altitudeM else LiveSensors.fix.value?.takeIf { now-it.at in 0..5000 }?.altitude,
            ascentM=s?.ascentM,descentM=s?.descentM,pendingFinishId=pending?.id.orEmpty(),finishedAt=pending?.endedAt?:RideLive.finishedAt.value)
        if(!watchPublisher.shouldPublish(state,SystemClock.elapsedRealtime())) return
        val req=PutDataRequest.create("/ride/state").setData(wire.encodeToString(state).toByteArray()).setUrgent()
        Wearable.getDataClient(this).putDataItem(req).addOnSuccessListener { watchPublisher.didPublish(state) }
    }
    fun watchPreview(node: String,visible: Boolean) { handler.post {
        watchPublisher.preview(node,visible,SystemClock.elapsedRealtime())
        if(visible) sendState()
    } }
    private fun finish() {
        if(saving) return
        val ride=RideLive.ride.value ?: return
        val endedAt=System.currentTimeMillis()
        saving=true; recorder?.pause(true)
        RideLive.paused.value=true; RideLive.message.value="Finishing recording…"
        diskWork {
            val finished=ride.copy(endedAt=endedAt)
            db.finish(finished)
            handler.post {
                recorder=null; RideLive.ride.value=null; RideLive.paused.value=false
                RideLive.pendingFinish.value=finished; RideLive.finishedAt.value=endedAt; saving=false
                if(wake.isHeld) wake.release()
                RideLive.message.value="Ride finished · choose Save or Delete"
                sendState()
            }
        }
    }
    fun decisionChanged() {
        sendState()
        if(RideLive.pendingFinish.value==null && recorder==null && !keepReady && BikeStatus.targetAddress.value==null) stopSelf()
    }
    fun remote(command: WatchCommand) { handler.post {
        if(!commands.add(command.id)) return@post
        when(command.action) {
            "START" -> if(keepReady && recorder==null) startRide()
            "STOP", "FINISH" -> if(command.rideId==RideLive.ride.value?.id) finish()
            "SAVE_FINISHED", "DELETE_FINISHED" -> diskWork {
                RecordingDecisions.resolve(this,command.rideId,command.action=="DELETE_FINISHED")
            }
            "PAUSE" -> if(command.rideId==RideLive.ride.value?.id) { recorder?.pause(!RideLive.paused.value); RideLive.paused.value=recorder?.paused?:false; sendState() }
        }
    } }
    private fun recover() { diskWork {
        val ride=db.rides().firstOrNull { it.endedAt==null }?:run { handler.post { if(RideLive.pendingFinish.value!=null) sendState() else stopSelf() }; return@diskWork }
        val samples=db.samples(ride.id); val last=samples.lastOrNull()
        handler.post {
            if(recorder!=null || saving) return@post
            val gap=last?.let { (System.currentTimeMillis()-it.at).coerceAtLeast(0) }?:0
            elapsedOffset=(last?.elapsedMs?:0)+gap; beganMono=SystemClock.elapsedRealtime()
            recorder=Recorder(ride.startedAt).apply { if(last!=null) restore(last,elapsedOffset) }
            RideLive.ride.value=ride.copy(interrupted=true); RideLive.route.value=samples.takeLast(14400)
            RideLive.message.value="Recording recovered · interruption preserved as a route gap"
            wake.acquire(12*60*60*1000L); alerts.beginRide(bikes.state.value.find(ride.bikeAddress)); autoConnect()
            runCatching { @Suppress("MissingPermission") locations.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000L,0f,this,Looper.getMainLooper()) }
        }
    } }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null); watchScope.cancel(); locations.removeUpdates(this); ble.close()
        LiveSensors.clearGps(); RideLive.sample.value=null
        val ride=RideLive.ride.value
        if(ride!=null && !saving) { diskWork { db.put(ride.copy(interrupted=true)) } }
        if(wake.isHeld) wake.release(); alerts.close()
        RideLive.ride.value=null; RideLive.ready.value=false; instance=null; disk.shutdown(); super.onDestroy()
    }
}

class WatchReceiver: WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        if(e.path=="/watch/preview") e.data.decodeToString().toBooleanStrictOrNull()?.let {
            RecordingService.instance?.watchPreview(e.sourceNodeId,it)
        }
        if(e.path=="/heart/live") runCatching { wire.decodeFromString<HeartSample>(e.data.decodeToString()) }.getOrNull()?.let {
            LiveSensors.heart(it); RecordingService.instance?.heart(it)
        }
        if(e.path=="/battery/ack") RecordingService.instance?.alerts?.acknowledge(e.data.decodeToString())
        if(e.path=="/ride/command") {
            val cmd=runCatching { wire.decodeFromString<WatchCommand>(e.data.decodeToString()) }.getOrNull()?:return
            val service=RecordingService.instance
            if(service!=null) service.remote(cmd)
            else if(cmd.action in setOf("SAVE_FINISHED","DELETE_FINISHED")) {
                runCatching { RecordingDecisions.resolve(this,cmd.rideId,cmd.action=="DELETE_FINISHED") }
                    .onFailure { Wearable.getMessageClient(this).sendMessage(e.sourceNodeId,"/ride/error","Could not save the choice. Open the phone app; your ride is retained.".toByteArray()) }
            } else Wearable.getMessageClient(this).sendMessage(e.sourceNodeId,"/ride/error","Open TrailPulse on your phone and enable Ready for watch control".toByteArray())
        }
    }
    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { e ->
            if(e.type==DataEvent.TYPE_CHANGED && e.dataItem.uri.path?.startsWith("/heart/")==true) {
                val bytes=e.dataItem.data?:return@forEach
                val samples=runCatching { wire.decodeFromString<List<HeartSample>>(bytes.decodeToString()) }.getOrNull()?:return@forEach
                val db=RideDb.get(this)
                runCatching {
                    val sql=db.writableDatabase; sql.beginTransaction()
                    try { samples.filter { it.rideId.isNotBlank() && it.bpm in 25.0..240.0 }.forEach { db.heart(it); LiveSensors.heart(it); RecordingService.instance?.heart(it) }; sql.setTransactionSuccessful() }
                    finally { sql.endTransaction() }
                }.onSuccess { Wearable.getDataClient(this).deleteDataItems(e.dataItem.uri) }
            }
        }
    }
}
