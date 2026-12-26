package dev.trailpulse.core

/** Standard Bluetooth profiles only. Never interprets Shimano vendor bytes as standard telemetry. */
class BleDecoder {
    private var previousCrank: Pair<Int, Int>? = null
    fun decode(uuid: String, bytes: ByteArray): Map<String, Double> = runCatching {
        require(uuid.lowercase().endsWith("-0000-1000-8000-00805f9b34fb"))
        val b = Cursor(bytes); val out = mutableMapOf<String, Double>()
        when (uuid.lowercase().substringBefore('-')) {
            "00002a37" -> { val f = b.u8(); val hr = if (f and 1 == 1) b.u16() else b.u8(); if (hr in 25..240) out["heart"] = hr.toDouble() }
            "00002a19" -> { val battery = b.u8(); if (battery <= 100) out["sensorBattery"] = battery.toDouble() }
            "00002a5b" -> {
                val f = b.u8(); if (f and 1 != 0) b.skip(6)
                if (f and 2 != 0) crank(b.u16(), b.u16())?.let { out["cadence"] = it }
            }
            "00002a63" -> {
                val f = b.u16(); out["power"] = b.i16().toDouble()
                if (f and 1 != 0) out["pedalBalance"] = b.u8()/2.0
                // Accumulated torque is NOT instantaneous crank or motor torque.
                if (f and 4 != 0) out["accumulatedTorque"] = b.u16()/32.0
                if (f and 16 != 0) b.skip(6)
                if (f and 32 != 0) crank(b.u16(), b.u16())?.let { out["cadence"] = it }
            }
        }
        out
    }.getOrDefault(emptyMap())
    private fun crank(rev: Int, time: Int): Double? {
        val old = previousCrank; previousCrank = rev to time
        if (old == null) return null
        val dt = (time-old.second) and 65535; val dr = (rev-old.first) and 65535
        if (dt == 0) return null // expires instead of fabricating stationary samples
        val rpm = dr * 60.0 * 1024 / dt
        return rpm.takeIf { it in 0.0..250.0 }
    }
    private class Cursor(val data: ByteArray) {
        var p = 0
        fun u8(): Int = data[p++].toInt() and 255
        fun u16(): Int = u8() or (u8() shl 8)
        fun i16(): Int = u16().toShort().toInt()
        fun skip(n: Int) { require(p+n<=data.size); p+=n }
    }
}
