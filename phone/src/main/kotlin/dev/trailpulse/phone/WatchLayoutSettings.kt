package dev.trailpulse.phone

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.android.gms.wearable.*
import dev.trailpulse.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.encodeToString

object WatchLayoutSettings {
    fun load(c: Context)=runCatching { wire.decodeFromString<WatchLayout>(
        c.getSharedPreferences("settings",0).getString("watchLayout",null)?:"{}") }.getOrDefault(WatchLayout()).normalized()
    suspend fun publish(c: Context,layout: WatchLayout)=withTimeout(15000) {
        Wearable.getDataClient(c).putDataItem(PutDataRequest.create("/settings/watch-layout")
            .setData(wire.encodeToString(layout.normalized()).toByteArray()).setUrgent()).await()
    }
}

@Composable fun WatchLayoutEditor(context: Context) {
    var fields by remember { mutableStateOf(WatchLayoutSettings.load(context).fields) }
    var saving by remember { mutableStateOf(false) }; var status by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    Text("Watch display",style=MaterialTheme.typography.titleLarge)
    Text("Choose up to eight live values. The first is large; the others appear in pairs. Scroll the watch to see more.",style=MaterialTheme.typography.bodySmall)
    fields.forEachIndexed { index,id ->
        val field=WatchField.entries.first { it.id==id }
        Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Text("${index+1}. ${field.label}",Modifier.weight(1f))
            fun move(to: Int) { fields=fields.toMutableList().apply { add(to,removeAt(index)) }; status="" }
            IconButton(onClick={ move(index-1) },enabled=index>0 && !saving,modifier=Modifier.semantics { contentDescription="Move ${field.label} up" }) { Text("↑") }
            IconButton(onClick={ move(index+1) },enabled=index<fields.lastIndex && !saving,modifier=Modifier.semantics { contentDescription="Move ${field.label} down" }) { Text("↓") }
            IconButton(onClick={ fields=fields-id; status="" },enabled=fields.size>1 && !saving,modifier=Modifier.semantics { contentDescription="Remove ${field.label}" }) { Text("×") }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        WatchField.entries.filter { it.id !in fields }.forEach { field ->
            AssistChip(onClick={ fields=fields+field.id; status="" },enabled=fields.size<8 && !saving,label={ Text("+ ${field.label}") })
        }
    }
    Button(onClick={ scope.launch {
        saving=true
        try {
            val layout=WatchLayout(fields).normalized()
            withContext(Dispatchers.IO) { check(context.getSharedPreferences("settings",0).edit().putString("watchLayout",wire.encodeToString(layout)).commit()) { "Could not save layout." } }
            status="Saved on phone. Syncing…"
            WatchLayoutSettings.publish(context,layout)
            status="Layout saved. Syncs automatically when the watch connects."
        } catch(e: Exception) {
            if(e is CancellationException && e !is TimeoutCancellationException) throw e
            status="${e.message ?: "Sync unavailable"} Tap Save watch layout to retry."
        } finally { saving=false }
    } },enabled=!saving) { Text(if(saving) "Saving…" else "Save watch layout") }
    if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall)
}
