package dev.trailpulse.phone

import android.content.Context
import dev.trailpulse.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

class BikeStore private constructor(context: Context) {
    companion object {
        @Volatile private var instance: BikeStore?=null
        fun get(context: Context): BikeStore = instance ?: synchronized(this) {
            instance ?: BikeStore(context.applicationContext).also { instance=it }
        }
    }
    private val prefs=context.getSharedPreferences("bikes",0)
    private val defaults=context.getSharedPreferences("settings",0)
    private val mutable=MutableStateFlow(runCatching {
        wire.decodeFromString<BikeRegistry>(prefs.getString("registry",null)?:"{}")
    }.getOrDefault(BikeRegistry()))
    val state=mutable.asStateFlow()
    fun defaultBattery() = BikeBatterySettings(
        defaults.getBoolean("batteryAlerts",true),
        parseBatteryThresholds(defaults.getString("batteryPoints","80,60,40,20,10")?:"") ?: listOf(80,60,40,20,10),
        defaults.getString("batteryOutput","watch").takeIf { it in setOf("watch","phone") } ?: "watch")
    private fun persist(next: BikeRegistry) {
        prefs.edit().putString("registry",wire.encodeToString(next)).apply()
        mutable.value=next
    }
    @Synchronized fun add(bike: FoundBike) {
        if(mutable.value.find(bike.address)==null) persist(mutable.value.save(BikeProfile(bike.address,bike.name,battery=defaultBattery())))
    }
    @Synchronized fun save(profile: BikeProfile) {
        // Preserve any successful connection received while the editor was open.
        val current=mutable.value.find(profile.address) ?: return
        persist(mutable.value.save(profile.copy(advertisedName=current.advertisedName,lastConnectedAt=current.lastConnectedAt)))
    }
    @Synchronized fun connected(address: String,name: String) {
        persist(mutable.value.connected(address,name,System.currentTimeMillis(),defaultBattery()))
    }
    @Synchronized fun remove(address: String) { persist(mutable.value.remove(address)) }
}
