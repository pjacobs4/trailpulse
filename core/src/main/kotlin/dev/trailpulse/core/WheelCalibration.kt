package dev.trailpulse.core

import kotlin.math.abs
import kotlin.math.roundToInt

data class WheelCalibrationProgress(val count: Int,val circumferenceMm: Int?=null,val spreadPercent: Double?=null)

/** Known-gear rollout from 15 distinct, fresh GPS/cadence pairs spanning at least 10 seconds. */
class WheelCalibrator(private val chainring: Int,private val sprocket: Int) {
    private val points=ArrayDeque<Pair<Long,Double>>()
    private var lastSpeedAt=Long.MIN_VALUE
    var progress=WheelCalibrationProgress(0); private set
    fun add(speed: Metric?,cadence: Metric?,now: Long): WheelCalibrationProgress {
        if(chainring !in 20..70 || sprocket !in 9..60 || speed==null || cadence==null ||
            !speed.value.isFinite() || !cadence.value.isFinite() || speed.value !in 2.0..25.0 || cadence.value !in 30.0..140.0 ||
            now-speed.at !in 0..3000 || now-cadence.at !in 0..3000 || abs(speed.at-cadence.at)>1500) {
            points.clear(); lastSpeedAt=Long.MIN_VALUE; progress=WheelCalibrationProgress(0); return progress
        }
        if(speed.at<=lastSpeedAt) return progress
        if(points.isNotEmpty() && speed.at-points.last().first>3000) points.clear()
        lastSpeedAt=speed.at
        val mm=speed.value*60*sprocket/(cadence.value*chainring)*1000
        if(mm !in 1000.0..3000.0) { points.clear(); progress=WheelCalibrationProgress(0); return progress }
        points.addLast(speed.at to mm); if(points.size>15) points.removeFirst()
        val values=points.map { it.second }.sorted(); val median=values[values.size/2]
        val spread=(values.last()-values.first())/median*100
        val ready=points.size==15 && points.last().first-points.first().first>=10000 && spread<=3.0
        progress=WheelCalibrationProgress(points.size,median.roundToInt().takeIf { ready },spread)
        return progress
    }
}
