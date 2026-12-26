package dev.trailpulse.phone

import android.content.Context
import android.os.*
import android.speech.tts.TextToSpeech
import com.google.android.gms.wearable.Wearable
import dev.trailpulse.core.*
import kotlinx.serialization.encodeToString
import java.util.Locale
import java.util.UUID

class BatteryAlerts(val context: Context) {
    private val main=Handler(Looper.getMainLooper())
    private var ready=false
    private val queued=mutableListOf<String>()
    private val pending=mutableMapOf<String,String>()
    private val tts=TextToSpeech(context) { code -> ready=code==TextToSpeech.SUCCESS; if(ready) { queued.toList().forEach(::speak); queued.clear() } }
    private var thresholds=BatteryThresholds(emptySet())
    private var settings=BikeStore.get(context).defaultBattery()
    fun beginRide(bike: BikeProfile? = null) {
        settings=bike?.battery ?: BikeStore.get(context).defaultBattery()
        thresholds=BatteryThresholds(settings.thresholds.toSet())
    }
    fun update(s: Sample) {
        if(!settings.enabled) return
        // Never substitute a BLE sensor battery, phone battery, or watch battery for the bicycle battery.
        val level=s.metrics["battery"]?.value?.toInt()?:return
        if(thresholds.update(level)!=null) announce("Bike battery $level percent")
    }
    fun announce(text: String) {
        val mode=settings.output
        if(mode=="phone") { speak(text); return }
        val id=UUID.randomUUID().toString(); pending[id]=text
        Wearable.getNodeClient(context).connectedNodes.addOnSuccessListener { nodes ->
            val node=nodes.firstOrNull { it.isNearby }
            if(node==null) { pending.remove(id)?.let(::speak) }
            else {
                val bytes=wire.encodeToString(BatteryAnnouncement(id,text)).toByteArray()
                Wearable.getMessageClient(context).sendMessage(node.id,"/battery/speak",bytes)
                    .addOnFailureListener { pending.remove(id)?.let(::speak) }
                main.postDelayed({ pending.remove(id)?.let(::speak) },7000)
            }
        }.addOnFailureListener { pending.remove(id)?.let(::speak) }
    }
    fun acknowledge(id: String) { main.post { pending.remove(id) } }
    private fun speak(text: String) {
        if(!ready) { queued.add(text); return }
        tts.language=Locale.getDefault(); tts.speak(text,TextToSpeech.QUEUE_ADD,null,UUID.randomUUID().toString())
    }
    fun close() { main.removeCallbacksAndMessages(null); tts.shutdown() }
}
