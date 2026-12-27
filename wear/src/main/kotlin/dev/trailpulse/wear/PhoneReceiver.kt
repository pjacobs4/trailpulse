package dev.trailpulse.wear

import android.content.Context
import android.os.*
import android.speech.tts.*
import com.google.android.gms.wearable.*
import dev.trailpulse.core.*
import java.util.Locale
import kotlinx.serialization.encodeToString

object WatchStateCache {
    @Synchronized fun accept(context: Context,state: RideState) {
        if(state.sentAt<WatchLive.state.value.sentAt) return
        WatchLive.state.value=state; WatchLive.imperial.value=state.imperial
        context.getSharedPreferences("ride",0).edit().putString("state",wire.encodeToString(state)).apply()
        Handler(Looper.getMainLooper()).post { HeartService.instance?.phoneState(state) }
    }
    fun layout(context: Context,raw: String) {
        val value=runCatching { wire.decodeFromString<WatchLayout>(raw).normalized() }.getOrNull() ?: return
        WatchLive.layout.value=value
        context.getSharedPreferences("ride",0).edit().putString("layout",wire.encodeToString(value)).apply()
    }
    fun restore(context: Context) {
        context.getSharedPreferences("ride",0).getString("layout",null)?.let { layout(context,it) }
        context.getSharedPreferences("ride",0).getString("state",null)?.let { json ->
            runCatching { wire.decodeFromString<RideState>(json) }.getOrNull()?.let { accept(context,it) }
        }
        WatchLive.imperial.value=context.getSharedPreferences("ride",0).getBoolean("imperial",WatchLive.imperial.value)
    }
    fun units(context: Context,imperial: Boolean) {
        WatchLive.imperial.value=imperial; context.getSharedPreferences("ride",0).edit().putBoolean("imperial",imperial).apply()
    }
}

class PhoneReceiver: WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { e -> if(e.type==DataEvent.TYPE_CHANGED && e.dataItem.uri.path=="/ride/state") {
            val state=runCatching { wire.decodeFromString<RideState>(e.dataItem.data!!.decodeToString()) }.getOrNull()?:return@forEach
            WatchStateCache.accept(this,state)
        } else if(e.type==DataEvent.TYPE_CHANGED && e.dataItem.uri.path=="/settings/watch-layout") {
            e.dataItem.data?.decodeToString()?.let { WatchStateCache.layout(this,it) }
        } else if(e.type==DataEvent.TYPE_CHANGED && e.dataItem.uri.path=="/settings/units") {
            WatchStateCache.units(this,e.dataItem.data?.decodeToString()=="true")
        } }
    }
    override fun onMessageReceived(e: MessageEvent) {
        if(e.path=="/ride/error") WatchLive.message.value=e.data.decodeToString()
        if(e.path=="/battery/speak") {
            val announcement=runCatching { wire.decodeFromString<BatteryAnnouncement>(e.data.decodeToString()) }.getOrNull()?:return
            WatchSpeech.speak(applicationContext,announcement,e.sourceNodeId)
        }
    }
}

object WatchSpeech {
    private var tts: TextToSpeech?=null
    private var ready=false
    private val pending=mutableListOf<Triple<Context,BatteryAnnouncement,String>>()
    private val seen=mutableSetOf<String>()
    private val main=Handler(Looper.getMainLooper())
    private val speaking=mutableSetOf<String>()
    private val releaseEngine=Runnable { tts?.shutdown(); tts=null; ready=false; pending.clear(); speaking.clear() }
    private fun completed(id: String) { main.post {
        speaking.remove(id)
        if(speaking.isEmpty()) { main.removeCallbacks(releaseEngine); main.postDelayed(releaseEngine,5000) }
    } }
    fun speak(c: Context,a: BatteryAnnouncement,node: String) { main.post {
        if(a.id in seen) return@post
        main.removeCallbacks(releaseEngine)
        // Also release a failed/stalled engine that never delivers completion callbacks.
        main.postDelayed(releaseEngine,60000)
        if(!ready) {
            pending.add(Triple(c,a,node))
            if(tts==null) tts=TextToSpeech(c) { status -> main.post {
                ready=status==TextToSpeech.SUCCESS
                if(ready) { val all=pending.toList(); pending.clear(); all.forEach { speak(it.first,it.second,it.third) } }
                else releaseEngine.run()
            } }
            return@post
        }
        tts!!.language=Locale.getDefault()
        tts!!.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
            override fun onStart(id: String) { Wearable.getMessageClient(c).sendMessage(node,"/battery/ack",id.toByteArray()) }
            override fun onDone(id: String) { completed(id) }
            @Deprecated("Legacy") override fun onError(id: String) { completed(id) }
        })
        if(tts!!.speak(a.text,TextToSpeech.QUEUE_ADD,null,a.id)==TextToSpeech.SUCCESS) { seen.add(a.id); speaking.add(a.id) }
        else completed(a.id)
    } }
}
