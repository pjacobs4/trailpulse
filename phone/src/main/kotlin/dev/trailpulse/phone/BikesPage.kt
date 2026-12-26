package dev.trailpulse.phone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.trailpulse.core.*

@Composable fun BikesPage(store: BikeStore, command: (String,String?)->Unit) {
    val registry by store.state.collectAsStateWithLifecycle()
    val found by BikeStatus.devices.collectAsStateWithLifecycle()
    val connected by BikeStatus.connected.collectAsStateWithLifecycle()
    val address by BikeStatus.connectedAddress.collectAsStateWithLifecycle()
    val target by BikeStatus.targetAddress.collectAsStateWithLifecycle()
    val status by BikeStatus.status.collectAsStateWithLifecycle()
    val ride by RideLive.ride.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<BikeProfile?>(null) }
    var removing by remember { mutableStateOf<BikeProfile?>(null) }
    var notice by remember { mutableStateOf("") }
    val editor=editing
    if(editor!=null) {
        BikeEditor(editor,onBack={ editing=null },onSave={ store.save(it); editing=null; notice="Bike settings saved. Gearing and battery changes apply to the next recording; live preview uses the current settings." })
    } else LazyColumn(Modifier.fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {
            Text("Bikes",style=MaterialTheme.typography.headlineSmall)
            Text("Find bikes by their Shimano Bluetooth services, then choose settings for each one.",style=MaterialTheme.typography.bodySmall)
            registry.lastConnected()?.let { Text("Last connected: ${it.name}",color=MaterialTheme.colorScheme.primary) }
            Text(status,style=MaterialTheme.typography.bodySmall)
            if(notice.isNotBlank()) Text(notice,color=MaterialTheme.colorScheme.primary)
            if(ride!=null) Text("Save this ride before switching bikes or removing its bike.",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={ command("SCAN",null) }) { Text("Add bike · scan") }
        }
        if(registry.bikes.isEmpty()) item { Text("No saved bikes yet. Turn on your bike and scan. A successful connection is remembered automatically.") }
        items(registry.bikes.sortedByDescending { it.lastConnectedAt },key={ it.address }) { bike ->
            val isConnected=connected && address==bike.address
            val isTarget=target==bike.address
            val usedByRide=ride!=null && (ride?.bikeAddress==bike.address || isTarget)
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(bike.name,style=MaterialTheme.typography.titleMedium)
                Text("${bike.advertisedName} · ${bike.address}",style=MaterialTheme.typography.bodySmall)
                if(isConnected) Text("● Connected",color=MaterialTheme.colorScheme.primary)
                else if(isTarget) Text("Connecting / reconnecting…",color=MaterialTheme.colorScheme.primary)
                if(bike.notes.isNotBlank()) Text(bike.notes,style=MaterialTheme.typography.bodySmall)
                Text(if(bike.autoConnect) "Automatic connection enabled" else "Connect manually",style=MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(isConnected || isTarget) OutlinedButton(onClick={ command("DISCONNECT",null) }) { Text("Disconnect") }
                    else Button(onClick={ command("CONNECT",bike.address) },enabled=ride==null || ride?.bikeAddress==null || ride?.bikeAddress==bike.address) { Text("Connect") }
                    TextButton(onClick={ editing=bike }) { Text("Settings") }
                }
                TextButton(onClick={ removing=bike },enabled=!usedByRide) { Text("Remove bike") }
            } }
        }
        val candidates=found.filter { registry.find(it.address)==null }
        if(candidates.isNotEmpty()) item { Text("Nearby bikes",style=MaterialTheme.typography.titleMedium) }
        items(candidates,key={ "found-${it.address}" }) { bike ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) {
                Text(bike.name); Text("${bike.address} · ${bike.rssi} dBm",style=MaterialTheme.typography.bodySmall)
                Text("Shimano service detected · telemetry checked when connecting",style=MaterialTheme.typography.bodySmall)
                Button(onClick={ store.add(bike); notice="Bike added. Connect to remember it as your latest bike." }) { Text("Add bike") }
            } }
        }
    }
    removing?.let { bike -> AlertDialog(onDismissRequest={ removing=null },title={ Text("Remove ${bike.name}?") },
        text={ Text("This removes its saved connection and settings. Recorded rides are kept.") },
        confirmButton={ TextButton(onClick={
            val service=RecordingService.instance
            if(service==null) { store.remove(bike.address); notice="Bike removed." }
            else notice=if(service.forgetBike(bike.address)) "Bike removed." else "Save the active ride before removing its bike."
            removing=null
        }) { Text("Remove") } },dismissButton={ TextButton(onClick={ removing=null }) { Text("Cancel") } }) }
}

@Composable private fun BikeEditor(bike: BikeProfile,onBack: ()->Unit,onSave: (BikeProfile)->Unit) {
    var name by remember(bike.address) { mutableStateOf(bike.name) }
    var notes by remember(bike.address) { mutableStateOf(bike.notes) }
    var auto by remember(bike.address) { mutableStateOf(bike.autoConnect) }
    var enabled by remember(bike.address) { mutableStateOf(bike.battery.enabled) }
    var thresholds by remember(bike.address) { mutableStateOf(bike.battery.thresholds.joinToString(",")) }
    var output by remember(bike.address) { mutableStateOf(bike.battery.output) }
    var gearEnabled by remember(bike.address) { mutableStateOf(bike.gearing!=null) }
    var chainring by remember(bike.address) { mutableStateOf(bike.gearing?.chainring?.toString().orEmpty()) }
    var cassette by remember(bike.address) { mutableStateOf(bike.gearing?.cassette?.sortedDescending()?.joinToString(",").orEmpty()) }
    var circumference by remember(bike.address) { mutableStateOf(bike.gearing?.wheelCircumferenceMm?.toString().orEmpty()) }
    var tolerance by remember(bike.address) { mutableStateOf((bike.gearing?.tolerancePercent?:5.0).toString()) }
    var error by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        TextButton(onClick=onBack) { Text("‹ Bikes") }
        Text("Bike settings",style=MaterialTheme.typography.headlineSmall)
        Text("${bike.advertisedName}\n${bike.address}",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(name,{ name=it },label={ Text("Bike name") },singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(notes,{ notes=it },label={ Text("Model / notes") },modifier=Modifier.fillMaxWidth())
        Row { Text("Connect automatically",Modifier.weight(1f)); Switch(auto,{ auto=it }) }
        Text("Reconnect to this bike when it was the last connected bike and you start a ride or enable Ready for watch control.",style=MaterialTheme.typography.bodySmall)
        Text("Gear estimation",style=MaterialTheme.typography.titleMedium)
        Row { Text("Estimate current gear",Modifier.weight(1f)); Switch(gearEnabled,{ gearEnabled=it }) }
        if(gearEnabled) {
            OutlinedTextField(chainring,{ chainring=it },label={ Text("Front chainring teeth") },singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(cassette,{ cassette=it },label={ Text("Rear sprocket teeth, separated by commas") },supportingText={ Text("Enter every sprocket. Gear 1 is the largest cog; the list is sorted automatically.") },modifier=Modifier.fillMaxWidth())
            OutlinedTextField(circumference,{ circumference=it },label={ Text("Rear wheel circumference (mm)") },supportingText={ Text("Measure a full wheel rollout with the tire inflated.") },singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(tolerance,{ tolerance=it },label={ Text("Allowed speed difference (%)") },supportingText={ Text("1–20%. Default 5%. A gear appears only when exactly one ratio matches.") },singleLine=true,modifier=Modifier.fillMaxWidth())
            WheelCalibrationPanel(bike.address,chainring.trim().toIntOrNull(),cassette.split(',').map { it.trim().toIntOrNull()?:0 }) { circumference=it.toString() }
            Text("Uses bike speed when available, otherwise GPS, plus cadence. No estimate while coasting or when readings are stale. Recorded gear estimates keep the settings used during that ride.",style=MaterialTheme.typography.bodySmall)
        }
        Text("Battery announcements",style=MaterialTheme.typography.titleMedium)
        Row { Text("Announce battery thresholds",Modifier.weight(1f)); Switch(enabled,{ enabled=it }) }
        OutlinedTextField(thresholds,{ thresholds=it },label={ Text("Battery thresholds (%)") },supportingText={ Text("Example: 80,60,40,20,10. Applied to the next ride.") },modifier=Modifier.fillMaxWidth())
        FilterChip(output=="watch",{ output="watch" },label={ Text("Watch, with phone fallback") })
        FilterChip(output=="phone",{ output="phone" },label={ Text("Phone speaker") })
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
        Button(onClick={
            val parsed=parseBatteryThresholds(thresholds)
            val gear=if(gearEnabled) Gearing(chainring.trim().toIntOrNull()?:0,
                cassette.split(',').map { it.trim().toIntOrNull()?:0 }.sortedDescending(),
                circumference.trim().toIntOrNull()?:0,tolerance.trim().toDoubleOrNull()?:Double.NaN) else null
            if(name.isBlank()) error="Enter a bike name."
            else if(parsed==null) error="Use whole percentages from 1 to 100, separated by commas."
            else if(gear!=null && !gear.valid()) error="Use a 20–70 tooth chainring, 2–20 distinct rear cogs (9–60 teeth), a 1000–3000 mm wheel circumference and 1–20% tolerance."
            else onSave(bike.copy(name=name,notes=notes,autoConnect=auto,battery=BikeBatterySettings(enabled,parsed,output),gearing=gear))
        },modifier=Modifier.fillMaxWidth()) { Text("Save bike settings") }
    }
}
