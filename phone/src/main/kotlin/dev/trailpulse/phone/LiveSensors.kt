package dev.trailpulse.phone

import dev.trailpulse.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Display state exists independently of the recording service and never writes ride data. */
object LiveSensors {
    private val mutable=MutableStateFlow<Map<String,Metric>>(emptyMap())
    val metrics=mutable.asStateFlow()
    val fix=MutableStateFlow<Fix?>(null)
    @Synchronized fun put(key: String,value: Double,at: Long,source: String) {
        if(value.isFinite() && at>=(mutable.value[key]?.at?:0)) mutable.value=mutable.value+(key to Metric(value,at,source))
    }
    @Synchronized fun clearBike() {
        mutable.value=mutable.value.filterValues { !it.source.startsWith("BLE") && !it.source.startsWith("SC-E7000") }
    }
    @Synchronized fun clearGps() { mutable.value=mutable.value.filterKeys { it!="speed" }; fix.value=null }
    fun heart(h: HeartSample) {
        if(h.bpm in 25.0..240.0 && h.at<=System.currentTimeMillis()+2000) put("heart",h.bpm,h.at,"Pixel Watch")
    }
}
