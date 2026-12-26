package dev.trailpulse.core

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable data class WatchLayout(val fields: List<String> = listOf("moving","distance","speed","heart")) {
    fun normalized(): WatchLayout {
        val known=fields.filter { id -> WatchField.entries.any { it.id==id } }.distinct().take(8)
        return WatchLayout(known.ifEmpty { listOf("moving","distance","speed","heart") })
    }
}

enum class WatchField(val id: String,val label: String) {
    MOVING("moving","Moving time"), DISTANCE("distance","Distance"), SPEED("speed","Speed"),
    HEART("heart","Heart rate"), CADENCE("cadence","Cadence"), MODE("mode","Assist mode"),
    BATTERY("battery","Bike battery"), ASSIST("assistLevelRaw","Raw assist"),
    GEAR("estimatedGear","Estimated gear"), ALTITUDE("altitude","Altitude"), ASCENT("ascent","Ascent"), DESCENT("descent","Descent");
    fun display(state: RideState,units: Units,now: Long,heart: Double?,heartAt: Long): String {
        val fresh=watchReadingFresh(state.sentAt,now,10000)
        fun number(value: Double?,decimals: Int=0,suffix: String="")=value?.takeIf { it.isFinite() }?.let {
            String.format(Locale.getDefault(),"%.${decimals}f",it)+suffix
        } ?: "—"
        val metric=state.metrics[id]?.takeIf { watchReadingFresh(it.at,now,if(this==BATTERY) 60000L else 8000L) }?.value
        return when(this) {
            MOVING -> duration(state.movingMs)
            DISTANCE -> number(units.distance(state.distanceM),2," ${units.distanceLabel}")
            SPEED -> number(state.speedMps?.takeIf { fresh }?.let(units::speed),1," ${units.speedLabel}")
            HEART -> number(heart?.takeIf { watchReadingFresh(heartAt,now,10000) },0," bpm")
            CADENCE -> number(metric?.takeIf { fresh },0," rpm")
            MODE -> metricText("mode",metric?.takeIf { fresh })
            BATTERY -> number(metric?.takeIf { fresh },0,"%")
            ASSIST,GEAR -> number(metric?.takeIf { fresh })
            ALTITUDE -> number(state.altitudeM?.takeIf { fresh }?.let(units::height),0," ${units.heightLabel}")
            ASCENT -> number(state.ascentM?.let(units::height),0," ${units.heightLabel}")
            DESCENT -> number(state.descentM?.let(units::height),0," ${units.heightLabel}")
        }
    }
}

/** Allow a small phone/watch clock offset without making expired or far-future data live. */
fun watchReadingFresh(at: Long,now: Long,maxAgeMs: Long): Boolean =
    at>0 && now-at in -2000L..maxAgeMs
