package dev.trailpulse.core

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable data class BikeBatterySettings(
    val enabled: Boolean = true,
    val thresholds: List<Int> = listOf(80,60,40,20,10),
    val output: String = "watch"
)

@Serializable data class BikeProfile(
    val address: String,
    val advertisedName: String,
    val name: String = advertisedName,
    val notes: String = "",
    val autoConnect: Boolean = true,
    val battery: BikeBatterySettings = BikeBatterySettings(),
    val lastConnectedAt: Long = 0,
    val gearing: Gearing? = null
)

/** Only a successful connection changes the last-connected bike. Adding/editing does not. */
@Serializable data class BikeRegistry(
    val bikes: List<BikeProfile> = emptyList(),
    val lastConnectedAddress: String? = null
) {
    fun find(address: String?) = bikes.firstOrNull { it.address.equals(address,ignoreCase=true) }
    fun lastConnected() = find(lastConnectedAddress)
    fun save(profile: BikeProfile): BikeRegistry {
        require(profile.name.isNotBlank()) { "Enter a bike name." }
        require(Regex("(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}").matches(profile.address)) { "Invalid Bluetooth address." }
        require(profile.battery.thresholds.isNotEmpty() && profile.battery.thresholds.all { it in 1..100 }) { "Use battery percentages from 1 to 100." }
        require(profile.gearing==null || profile.gearing.valid()) { "Invalid gearing configuration." }
        require(profile.battery.output in setOf("watch","phone")) { "Invalid announcement output." }
        val p=profile.copy(address=profile.address.uppercase(Locale.US),name=profile.name.trim(),
            battery=profile.battery.copy(thresholds=profile.battery.thresholds.distinct().sortedDescending()))
        return copy(bikes=bikes.filterNot { it.address.equals(p.address,true) }+p)
    }
    fun connected(address: String, advertisedName: String, at: Long, defaults: BikeBatterySettings): BikeRegistry {
        val old=find(address)
        val profile=(old ?: BikeProfile(address,advertisedName,battery=defaults))
            .copy(advertisedName=advertisedName,lastConnectedAt=at)
        return save(profile).copy(lastConnectedAddress=profile.address.uppercase(Locale.US))
    }
    fun remove(address: String) = copy(bikes=bikes.filterNot { it.address.equals(address,true) },
        lastConnectedAddress=lastConnectedAddress?.takeUnless { it.equals(address,true) })
}

fun parseBatteryThresholds(text: String): List<Int>? {
    val values=text.split(',').map { it.trim().toIntOrNull() }
    if(values.isEmpty() || values.any { it==null || it !in 1..100 }) return null
    return values.filterNotNull().distinct().sortedDescending()
}
