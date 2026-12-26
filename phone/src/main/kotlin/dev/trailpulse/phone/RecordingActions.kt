package dev.trailpulse.phone

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.trailpulse.core.Ride
import kotlinx.coroutines.*

@Composable
fun RecordingActions(ride: Ride, db: RideDb, deleted: Boolean, enabled: Boolean, busy: Boolean,
    onBusy: (Boolean) -> Unit, onChanged: (Ride?, String) -> Unit, onError: (String) -> Unit) {
    val scope=rememberCoroutineScope()
    var renaming by remember(ride.id) { mutableStateOf(false) }
    var removing by remember(ride.id) { mutableStateOf(false) }
    var name by remember(ride.id,ride.title) { mutableStateOf(ride.title) }
    fun change(message: String, action: () -> Ride?) { scope.launch {
        onBusy(true)
        try {
            val updated=withContext(Dispatchers.IO) { action() }
            renaming=false; removing=false; onChanged(updated,message)
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) { onError(e.message?:"Could not update recording. Your data is retained.") }
        finally { onBusy(false) }
    } }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        TextButton(enabled=enabled && !busy,onClick={ name=ride.title; renaming=true }) { Text("Rename") }
        if(deleted) TextButton(enabled=enabled && !busy,onClick={
            change("Recording restored.") { db.setDeleted(ride.id,false); null }
        }) { Text("Restore") }
        else TextButton(enabled=enabled && !busy,onClick={ removing=true }) { Text("Remove") }
    }
    if(renaming) AlertDialog(
        onDismissRequest={ if(!busy) renaming=false }, title={ Text("Rename recording") },
        text={ OutlinedTextField(value=name,onValueChange={ name=it },singleLine=true,enabled=!busy,
            label={ Text("Recording name") },isError=name.trim().isEmpty() || name.trim().length>120,
            supportingText={ Text("${name.trim().length}/120 characters") },modifier=Modifier.fillMaxWidth()) },
        confirmButton={ TextButton(enabled=!busy && name.trim().length in 1..120,onClick={
            change("Recording renamed.") { db.rename(ride.id,name) }
        }) { Text("Save name") } },
        dismissButton={ TextButton(enabled=!busy,onClick={ renaming=false }) { Text("Cancel") } }
    )
    if(removing) AlertDialog(
        onDismissRequest={ if(!busy) removing=false }, title={ Text("Remove recording?") },
        text={ Text("Move “${ride.title}” to Recently deleted? The original recording, route and all telemetry stay on this phone. You can restore it at any time. Any exported files or Strava activity are unchanged.") },
        confirmButton={ TextButton(enabled=!busy,onClick={
            change("Moved to Recently deleted. All recorded data is retained.") { db.setDeleted(ride.id,true); null }
        }) { Text("Move to Recently deleted") } },
        dismissButton={ TextButton(enabled=!busy,onClick={ removing=false }) { Text("Cancel") } }
    )
}
