package dev.trailpulse.phone

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.trailpulse.core.*
import kotlinx.coroutines.delay

@Composable fun WheelCalibrationPanel(address: String,chainring: Int?,cassette: List<Int>,onApply: (Int)->Unit) {
    val cogs=cassette.sortedDescending()
    val signature=chainring to cogs
    var gear by remember(signature) { mutableIntStateOf(1) }
    var menu by remember { mutableStateOf(false) }
    var running by remember(signature) { mutableStateOf(false) }
    var progress by remember(signature) { mutableStateOf(WheelCalibrationProgress(0)) }
    var status by remember(signature) { mutableStateOf("") }
    val connected by BikeStatus.connected.collectAsStateWithLifecycle()
    val connectedAddress by BikeStatus.connectedAddress.collectAsStateWithLifecycle()
    val metrics by LiveSensors.metrics.collectAsStateWithLifecycle()
    val fix by LiveSensors.fix.collectAsStateWithLifecycle()
    val latestMetrics by rememberUpdatedState(metrics); val latestFix by rememberUpdatedState(fix)
    val valid=chainring in 20..70 && cogs.size in 2..20 && cogs.distinct().size==cogs.size && cogs.all { it in 9..60 }
    val bikeReady=connected && connectedAddress==address
    LaunchedEffect(running,signature,gear,bikeReady) {
        if(!running) return@LaunchedEffect
        if(!bikeReady || !valid) { running=false; status="Connect this bike and enter its chainring and cassette first."; return@LaunchedEffect }
        val estimator=WheelCalibrator(chainring!!,cogs[gear-1])
        while(running) {
            val now=System.currentTimeMillis()
            val accurate=latestFix?.let { now-it.at in 0..3000 && it.accuracy<=10f }==true
            val readings=freshMetrics(latestMetrics,now)
            progress=estimator.add(readings["speed"].takeIf { accurate },readings["cadence"],now)
            if(progress.circumferenceMm!=null) { running=false; status="Calibration ready. Apply it below, then save bike settings." }
            else status=when {
                !accurate -> "Waiting for an accurate GPS fix (10 m or better)."
                (readings["speed"]?.value?:0.0)<2 -> "Ride steadily above 4.5 mph / 7.2 km/h."
                (readings["cadence"]?.value?:0.0)<30 -> "Keep pedaling in the selected gear."
                progress.count==15 -> "Readings vary too much. Hold the gear and keep a steady cadence."
                else -> "Collecting ${progress.count}/15 readings. Keep the same gear."
            }
            delay(500)
        }
    }
    Text("Calibrate wheel circumference",style=MaterialTheme.typography.titleMedium)
    Text("Select the gear you will ride in, then collect at least 15 seconds of steady pedaling on level ground. Uses GPS speed and bike cadence; stay in that gear throughout.",style=MaterialTheme.typography.bodySmall)
    if(valid) Box {
        OutlinedButton(onClick={ menu=true },enabled=!running) { Text("Known gear: $gear · ${cogs[gear-1]}T") }
        DropdownMenu(expanded=menu,onDismissRequest={ menu=false }) {
            cogs.forEachIndexed { index,teeth -> DropdownMenuItem(text={ Text("Gear ${index+1} · ${teeth}T") },onClick={ gear=index+1; menu=false; progress=WheelCalibrationProgress(0); status="" }) }
        }
    }
    if(!bikeReady) Text("Connect this bike to collect speed and cadence.",style=MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(!running) OutlinedButton(onClick={ progress=WheelCalibrationProgress(0); running=true },enabled=valid && bikeReady) { Text("Start calibration") }
        else OutlinedButton(onClick={ running=false; status="Calibration cancelled."; progress=WheelCalibrationProgress(0) }) { Text("Cancel calibration") }
        progress.circumferenceMm?.let { mm -> Button(onClick={ onApply(mm); status="Applied $mm mm. Save bike settings to keep it." }) { Text("Use $mm mm") } }
    }
    if(running) LinearProgressIndicator(progress={ progress.count/15f },modifier=Modifier.fillMaxWidth())
    if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall)
}
