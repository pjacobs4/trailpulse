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
    var interactive=false
    var startingUntil=0L // elapsed realtime; never persisted across a process restart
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
        data object Visibility: Command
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
    private var restartRequested=false
    private var shutdownComplete=false
    private var flushJob: Job?=null
    private var startTimeout: Job?=null
    @Volatile private var destroyed=false
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate(); instance=this
        WatchStateCache.restore(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("hr","Live heart rate",NotificationManager.IMPORTANCE_LOW))
        notifyMonitoring(false)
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
        val restartMode=if(WatchLive.state.value.recording) START_STICKY else START_NOT_STICKY
        if(ending) { restartRequested=WatchLive.interactive; return restartMode }
        if(started) { commands.trySend(Command.Visibility); return restartMode }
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
                if(ending) { if(!shutdownComplete) shutdownSensor(); return@launch }
                for(command in commands) {
                    when(command) {
                        is Command.State -> configure(command.value)
                        Command.Visibility -> configure(state)
                        Command.SensorEnded -> {
                            val info=client.getCurrentExerciseInfoAsync().await()
                            // An end callback can arrive after end -> prepare has already completed.
                            if(info.exerciseTrackedStatus!=ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS) {
                                WatchLive.message.value=if(info.exerciseTrackedStatus==ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS)
                                    "Another workout is using the sensor. Reopen TrailPulse after it ends."
                                else "Heart-rate session ended. Reopen TrailPulse to resume automatically."
                                ending=true; shutdownSensor(); break
                            }
                        }
                        Command.Stop -> { shutdownSensor(); break }
                    }
                    if(shutdownComplete) break
                }
            }.onFailure {
                if(it is CancellationException) throw it
                WatchLive.message.value=it.message?:"Heart rate could not start"
                android.util.Log.e("TrailPulseHR","Heart service failed",it)
                ending=true; shutdownSensor()
            }
        }
        return restartMode
    }
    private suspend fun configure(next: RideState) {
        if(ending || next.sentAt<state.sentAt) return
        // Cached DataItems may outlive a completed ride. Only resume an owned session
        // or a fresh phone confirmation; never resurrect a stale cached workout.
        if(next.recording && mode!=SensorMode.RECORDING && session.getString("activeRide","")!=next.rideId &&
            !watchReadingFresh(next.sentAt,System.currentTimeMillis(),30000)) return
        state=next
        val previousWindows=windows.windows
        windows.observe(next)
        if(previousWindows!=windows.windows) session.edit().putString("windows",wire.encodeToString(windows.windows)).commit()
        val recording=next.recording && next.rideId.isNotBlank()
        if(recording || next.pendingFinishId.isNotBlank()) WatchLive.startingUntil=0
        startTimeout?.cancel()
        if(!watchNeedsHeart(next,WatchLive.interactive,WatchLive.startingUntil,SystemClock.elapsedRealtime())) {
            ending=true; WatchLive.message.value="Heart rate paused to save battery"
            shutdownSensor(); return
        }
        if(!recording && WatchLive.startingUntil>SystemClock.elapsedRealtime()) startTimeout=scope.launch {
            delay((WatchLive.startingUntil-SystemClock.elapsedRealtime()).coerceAtLeast(1))
            commands.trySend(Command.Visibility)
        }
        val previous=mode
        if(recording) {
            if(mode!=SensorMode.RECORDING) client.startExerciseAsync(ExerciseConfig(
                exerciseType=ExerciseType.BIKING,dataTypes=setOf(DataType.HEART_RATE_BPM),isAutoPauseAndResumeEnabled=false,
                isGpsEnabled=false,batchingModeOverrides=batching)).await()
            else if(!batchingApplied && batching.isNotEmpty()) client.overrideBatchingModesForActiveExerciseAsync(batching).await()
            batchingApplied=true
            mode=SensorMode.RECORDING
            if(flushJob==null) flushJob=scope.launch { while(isActive) { outbox.flush(); delay(5000) } }
            if(session.getString("activeRide","")!=next.rideId) session.edit().putString("activeRide",next.rideId).remove("pendingStartAt").commit()
        } else {
            flushJob?.cancelAndJoin(); flushJob=null
            if(mode==SensorMode.RECORDING) {
                mode=SensorMode.NONE; batchingApplied=false; client.endExerciseAsync().await()
                drainAndFlush()
            }
            if(mode!=SensorMode.PREVIEW) client.prepareExerciseAsync(WarmUpConfig(ExerciseType.BIKING,setOf(DataType.HEART_RATE_BPM))).await()
            mode=SensorMode.PREVIEW
            session.edit().remove("activeRide").remove("pendingStartAt").apply()
        }
        WatchLive.active.value=true
        if(previous!=mode) {
            WatchLive.message.value=if(recording) "Heart rate recording" else "Live heart rate"
            notifyMonitoring(recording)
            // Update Android's restart policy when preview turns into a real ride (or ends).
            startService(Intent(this,HeartService::class.java).setAction("MODE_CHANGED"))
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
            if(destroyed) return
            val samples=update.latestMetrics.getData(DataType.HEART_RATE_BPM).mapNotNull { p ->
                if(p.value !in 25.0..240.0) return@mapNotNull null
                val at=System.currentTimeMillis()-SystemClock.elapsedRealtime()+p.timeDurationFromBoot.toMillis()
                val h=HeartSample(windows.rideAt(at),UUID.randomUUID().toString(),at,p.value)
                if(at>=WatchLive.heartAt.value) { WatchLive.heart.value=p.value; WatchLive.heartAt.value=at }
                h
            }
            if(samples.isNotEmpty()) {
                // One short, released lock per recorded batch; preview never holds a CPU lock.
                val wake=if(samples.any { it.rideId.isNotBlank() })
                    getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TrailPulse:heart-transfer").apply { acquire(15000L) }
                else null
                val persisted=CompletableDeferred<Unit>()
                if(!disk.submit {
                    samples.filter { it.rideId.isNotBlank() }.forEach { h ->
                        runCatching { outbox.append(h) }.onFailure { WatchLive.message.value="Heart-rate storage error: ${it.message}" }
                    }
                    persisted.complete(Unit)
                }) persisted.complete(Unit)
                scope.launch {
                    try {
                        persisted.await()
                        val latest=samples.maxBy { it.at }
                        runCatching { withTimeout(5000) { Wearable.getNodeClient(this@HeartService).connectedNodes.await().forEach { n ->
                            Wearable.getMessageClient(this@HeartService).sendMessage(n.id,"/heart/live",wire.encodeToString(latest).toByteArray()).await()
                        } } }
                    } finally { if(wake?.isHeld==true) wake.release() }
                }
            }
            if(update.exerciseStateInfo.state.isEnded) commands.trySend(Command.SensorEnded)
        }
    }
    fun phoneState(next: RideState) { if(!destroyed && !ending) commands.trySend(Command.State(next)) }
    fun visibilityChanged() { if(!destroyed && !ending) commands.trySend(Command.Visibility) }
    fun end() { if(!ending && !destroyed) { ending=true; commands.trySend(Command.Stop) } }
    @android.annotation.SuppressLint("RestrictedApi", "WrongConstant")
    private suspend fun shutdownSensor() {
        flushJob?.cancelAndJoin(); flushJob=null
        startTimeout?.cancel(); WatchLive.startingUntil=0
        session.edit().remove("activeRide").remove("pendingStartAt").commit()
        runCatching { withTimeout(5000) {
            if(client.getCurrentExerciseInfoAsync().await().exerciseTrackedStatus==ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS)
                client.endExerciseAsync().await()
        } }
        mode=SensorMode.NONE
        runCatching { withTimeout(5000) { client.clearUpdateCallbackAsync(callback).await() } }
        drainAndFlush(); shutdownComplete=true
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    private suspend fun drainAndFlush() {
        val drained=CompletableDeferred<Unit>(); if(disk.submit { drained.complete(Unit) }) drained.await()
        runCatching { withTimeout(5000) { outbox.flush() } }
    }
    override fun onTaskRemoved(rootIntent: Intent?) { WatchLive.interactive=false; visibilityChanged(); super.onTaskRemoved(rootIntent) }
    override fun onDestroy() {
        destroyed=true; runCatching { client.clearUpdateCallbackAsync(callback) }
        WatchLive.active.value=false
        instance=null; commands.close(); disk.close(); scope.cancel()
        super.onDestroy()
        // Reopening during the asynchronous shutdown must not leave preview stopped.
        if(restartRequested && WatchLive.interactive) runCatching {
            startForegroundService(Intent(this,HeartService::class.java).setAction("MONITOR"))
        }
    }
}
