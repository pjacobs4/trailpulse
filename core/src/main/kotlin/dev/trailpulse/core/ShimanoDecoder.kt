package dev.trailpulse.core

/** Community-documented SC-E7000/EW-EN100 profile, not an official Shimano SDK.
 * Layout reference: markdotai/emtb, MIT, Copyright (c) 2019 Mark Edmonds.
 * See THIRD_PARTY_NOTICES.txt. Unknown payloads are retained by the raw recorder.
 */
object ShimanoDecoder {
    const val SERVICE="000018ef-5348-494d-414e-4f5f424c4500"
    const val TELEMETRY="00002ac1-5348-494d-414e-4f5f424c4500"
    const val BATTERY_SERVICE="0000180f-0000-1000-8000-00805f9b34fb"
    const val BATTERY="00002a19-0000-1000-8000-00805f9b34fb"
    fun decode(service: String,characteristic: String,bytes: ByteArray): Map<String,Double> {
        fun u(i: Int)=bytes[i].toInt() and 255
        if(service==BATTERY_SERVICE && characteristic==BATTERY && bytes.size==1 && u(0)<=100) return mapOf("battery" to u(0).toDouble())
        if(service!=SERVICE || characteristic!=TELEMETRY) return emptyMap()
        if(bytes.size==10 && u(0)==2) return buildMap {
            if(u(1)<=4) put("mode",u(1).toDouble())
            val kph=(u(2)+(u(3) shl 8))/10.0
            if(kph<=125) put("bikeSpeed",kph/3.6)
            if(u(5)<=250) put("cadence",u(5).toDouble())
            if(u(4)!=255) put("assistLevelRaw",u(4).toDouble())
        }
        if(bytes.size==17 && u(0)==0 && u(5) in 1..14) return mapOf("gear" to u(5).toDouble())
        return emptyMap()
    }
}
