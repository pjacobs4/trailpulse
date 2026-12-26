package dev.trailpulse.wear

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.data.*
import androidx.wear.ongoing.OngoingActivity
import com.google.android.gms.wearable.*
import dev.trailpulse.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

object WatchLive {
    val state=MutableStateFlow(RideState())
    val heart=MutableStateFlow<Double?>(null)
    val active=MutableStateFlow(false)
    val message=MutableStateFlow("Starting live heart rate…")
    val heartAt=MutableStateFlow(0L)
    val imperial=MutableStateFlow(false)
    val layout=MutableStateFlow(WatchLayout())
}

/** Local durable outbox + unique DataItems. Live messages supplement, never replace, stored samples. */
class HeartOutbox(val context: Context) {
    private val folder=File(context.filesDir,"heart-outbox").apply { mkdirs() }
    @Synchronized fun append(h: HeartSample) {
        val file=File(folder,"${h.id}.json")
        java.io.FileOutputStream(file).use { it.write(wire.encodeToString(listOf(h)).toByteArray()); it.fd.sync() }
    }
    suspend fun flush()=withContext(Dispatchers.IO) {
        val records=folder.listFiles()?.mapNotNull { file ->
            runCatching { wire.decodeFromString<List<HeartSample>>(file.readText()).first() }.getOrNull()?.let { file to it }
        }.orEmpty()
        records.groupBy { it.second.rideId }.values.forEach { ride -> ride.sortedBy { it.second.at }.chunked(30).forEach { batch ->
            val first=batch.first().second
            runCatching {
                Wearable.getDataClient(context).putDataItem(PutDataRequest.create("/heart/${first.rideId}/${first.id}")
                    .setData(wire.encodeToString(batch.map { it.second }).toByteArray()).setUrgent()).await()
            }.onSuccess { batch.forEach { it.first.delete() } } // Data Layer persists until phone commit/ack
        } }
    }
}

class HeartService: Service() {
    companion object { var instance: HeartService?=null; private set }
    private sealed interface Command {
        data class State(val value: RideState): Command
        data object SensorEnded: Command
        data object Stop: Command
    }
    private enum class SensorMode { NONE, PREVIEW, RECORDING }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val commands=kotlinx.coroutines.channels.Channel<Command>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private val disk=ClosingWorkQueue()
    private val client by lazy { HealthServices.getClient(this).exerciseClient }
    private val outbox by lazy { HeartOutbox(this) }
    private val session by lazy { getSharedPreferences("heart-session",0) }
    private val windows by lazy { HeartWindows(runCatching {
        wire.decodeFromString<List<HeartWindow>>(session.getString("windows","[]")?:"[]")
    }.getOrDefault(emptyList())) }
    private var state=RideState()
    private var mode=SensorMode.NONE
    private var batching=emptySet<BatchingMode>()
    private var batchingApplied=false
    private var started=false
    private var ending=false
    @Volatile private var destroyed=false
    private var wake: PowerManager.WakeLock?=null
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate(); instance=this
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("hr","Live heart rate",NotificationManager.IMPORTANCE_LOW))
        notifyMonitoring(false)
        wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TrailPulse:heart-transfer").apply { setReferenceCounted(false) }
    }
    private fun notifyMonitoring(recording: Boolean) {
        val intent=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=NotificationCompat.Builder(this,"hr").setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(if(recording) "TrailPulse ride heart rate" else "TrailPulse live heart rate")
            .setContentText(if(recording) "Saving heart rate with your ride" else "Live readings · tap to view")
            .setContentIntent(intent).setOngoing(true).setCategory(NotificationCompat.CATEGORY_WORKOUT)
        OngoingActivity.Builder(this,2,notification).setStaticIcon(android.R.drawable.ic_menu_compass).setTouchIntent(intent).build().apply(this)
        if(Build.VERSION.SDK_INT>=34) startForeground(2,notification.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
        else startForeground(2,notification.build())
    }
    @android.annotation.SuppressLint("RestrictedApi", "WrongConstant")
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(intent?.action=="STOP") { if(started) end() else stopSelf(); return START_NOT_STICKY }
        if(started) return START_STICKY
        started=true
        scope.launch {
            runCatching {
                val current=client.getCurrentExerciseInfoAsync().await()
                check(current.exerciseTrackedStatus!=ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS) { "Another app is using the workout sensor. End that workout, then reopen TrailPulse." }
                val caps=client.getCapabilitiesAsync().await()
                check(ExerciseType.BIKING in caps.supportedExerciseTypes) { "Biking is not supported by Health Services" }
                check(DataType.HEART_RATE_BPM in caps.getExerciseTypeCapabilities(ExerciseType.BIKING).supportedDataTypes) { "Heart-rate sensor unavailable" }
                batching=setOf(BatchingMode.HEART_RATE_5_SECONDS).intersect(caps.supportedBatchingModeOverrides)
                val ownedRide=session.getString("activeRide","").orEmpty()
                if(current.exerciseTrackedStatus==ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS)
                    mode=if(ownedRide.isBlank()) SensorMode.PREVIEW else SensorMode.RECORDING
                client.setUpdateCallback(callback)
                val cached=WatchLive.state.value
                val fresh=watchReadingFresh(cached.sentAt,System.currentTimeMillis(),30000)
                configure(if(cached.recording && (fresh || cached.rideId==ownedRide)) cached else cached.copy(recording=false,rideId="",startedAt=0))
                scope.launch { while(isActive) { outbox.flush(); delay(5000) } }
                for(command in commands) {
                    when(command) {
                        is Command.State -> configure(command.value)
                        Command.SensorEnded -> {
                            val info=client.getCurrentExerciseInfoAsync().await()
                            // An end callback can arrive after end -> prepare has already completed.
                            if(info.exerciseTrackedStatus!=ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS) {
                                WatchLive.message.value=if(info.exerciseTrackedStatus==ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS)
                                    "Another workout is using the sensor. Reopen TrailPulse after it ends."
                                else "Heart-rate session ended. Reopen TrailPulse to resume automatically."
                                ending=true; stopSelf(); break
                            }
                        }
                        Command.Stop -> { shutdownSensor(); break }
                    }
                }
            }.onFailure {
                if(it is CancellationException) throw it
                WatchLive.message.value=it.message?:"Heart rate could not start"
                android.util.Log.e("TrailPulseHR","Heart service failed",it); stopSelf()
            }
        }
        return START_STICKY
    }
    private suspend fun configure(next: RideState) {
        if(ending || next.sentAt<state.sentAt) return
        state=next
        val previousWindows=windows.windows
        windows.observe(next)
        if(previousWindows!=windows.windows) session.edit().putString("windows",wire.encodeToString(windows.windows)).commit()
        val recording=next.recording && next.rideId.isNotBlank()
        val previous=mode
        if(recording) {
            if(mode!=SensorMode.RECORDING) client.startExerciseAsync(ExerciseConfig(
                exerciseType=ExerciseType.BIKING,dataTypes=setOf(DataType.HEART_RATE_BPM),isAutoPauseAndResumeEnabled=false,
                isGpsEnabled=false,batchingModeOverrides=batching)).await()
            else if(!batchingApplied && batching.isNotEmpty()) client.overrideBatchingModesForActiveExerciseAsync(batching).await()
            batchingApplied=true
            mode=SensorMode.RECORDING
            if(session.getString("activeRide","")!=next.rideId) session.edit().putString("activeRide",next.rideId).remove("pendingStartAt").commit()
        } else {
            if(mode==SensorMode.RECORDING) { mode=SensorMode.NONE; batchingApplied=false; client.endExerciseAsync().await() }
            if(mode!=SensorMode.PREVIEW) client.prepareExerciseAsync(WarmUpConfig(ExerciseType.BIKING,setOf(DataType.HEART_RATE_BPM))).await()
            mode=SensorMode.PREVIEW
            session.edit().remove("activeRide").remove("pendingStartAt").apply()
        }
        WatchLive.active.value=true
        if(previous!=mode) {
            WatchLive.message.value=if(recording) "Heart rate recording" else "Live heart rate"
            notifyMonitoring(recording)
        }
    }
    private val callback=object: ExerciseUpdateCallback {
        override fun onRegistered() = Unit
        override fun onRegistrationFailed(throwable: Throwable) {
            if(!destroyed) { WatchLive.message.value=throwable.message?:"Heart-rate permission or sensor unavailable"; end() }
        }
        override fun onAvailabilityChanged(dataType: DataType<*,*>,availability: Availability) {
            if(!destroyed && dataType==DataType.HEART_RATE_BPM) android.util.Log.i("TrailPulseHR","Heart availability: $availability")
        }
        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            if(destroyed || ending) return
            update.latestMetrics.getData(DataType.HEART_RATE_BPM).forEach { p ->
                if(p.value !in 25.0..240.0) return@forEach
                val at=System.currentTimeMillis()-SystemClock.elapsedRealtime()+p.timeDurationFromBoot.toMillis()
                val h=HeartSample(windows.rideAt(at),UUID.randomUUID().toString(),at,p.value)
                if(at>=WatchLive.heartAt.value) { WatchLive.heart.value=p.value; WatchLive.heartAt.value=at }
                if(h.rideId.isNotBlank()) disk.submit {
                    runCatching { outbox.append(h) }.onFailure { WatchLive.message.value="Heart-rate storage error: ${it.message}" }
                }
                wake?.acquire(15000L)
                scope.launch {
                    runCatching { Wearable.getNodeClient(this@HeartService).connectedNodes.await().forEach { n ->
                        Wearable.getMessageClient(this@HeartService).sendMessage(n.id,"/heart/live",wire.encodeToString(h).toByteArray()).await()
                    } }
                }
            }
            if(update.exerciseStateInfo.state.isEnded) commands.trySend(Command.SensorEnded)
        }
    }
    fun phoneState(next: RideState) { if(!destroyed && !ending) commands.trySend(Command.State(next)) }
    fun end() { if(!ending && !destroyed) { ending=true; commands.trySend(Command.Stop) } }
    @android.annotation.SuppressLint("RestrictedApi", "WrongConstant")
    private suspend fun shutdownSensor() {
        session.edit().remove("activeRide").remove("pendingStartAt").commit()
        runCatching {
            if(client.getCurrentExerciseInfoAsync().await().exerciseTrackedStatus==ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS)
                client.endExerciseAsync().await()
        }
        runCatching { client.clearUpdateCallbackAsync(callback).await() }
        val drained=CompletableDeferred<Unit>(); if(disk.submit { drained.complete(Unit) }) drained.await()
        runCatching { outbox.flush() }; stopSelf()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { if(!state.recording) end(); super.onTaskRemoved(rootIntent) }
    override fun onDestroy() {
        destroyed=true; runCatching { client.clearUpdateCallbackAsync(callback) }
        WatchLive.active.value=false
        instance=null; commands.close(); disk.close(); scope.cancel()
        if(wake?.isHeld==true) wake?.release(); super.onDestroy()
    }
}
