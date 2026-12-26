package dev.trailpulse.phone

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.File
import java.io.OutputStream

object BundledWatchInstaller {
    const val MIME="application/vnd.android.package-archive"
    data class Info(val version: String,val bytes: Long) {
        val filename get()="TrailPulse-watch-$version.apk"
    }
    fun info(context: Context): Info = context.assets.open("watch/installer.json").bufferedReader().use {
        val json=JSONObject(it.readText()); Info(json.getString("version"),json.getLong("bytes"))
    }
    fun write(context: Context,output: OutputStream) {
        context.assets.open("watch/TrailPulse-watch.apk").use { input -> input.copyTo(output) }
    }
    fun shareFile(context: Context,info: Info): File {
        val folder=File(context.cacheDir,"exports").apply { mkdirs() }
        val file=File(folder,info.filename)
        val pending=File(folder,"${info.filename}.tmp")
        try {
            pending.outputStream().use { write(context,it); it.fd.sync() }
            check(pending.length()==info.bytes) { "Watch installer could not be copied. Try again." }
            check(pending.renameTo(file)) { "Could not prepare watch installer." }
        } finally { pending.delete() }
        return file
    }
}

@Composable fun WatchSetup(context: Context,openWatch: ()->Unit) {
    val scope=rememberCoroutineScope()
    var installer by remember { mutableStateOf<BundledWatchInstaller.Info?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var connection by remember { mutableStateOf("Checking watch…") }
    var steps by remember { mutableStateOf(false) }
    suspend fun refresh() {
        connection=runCatching { withTimeout(8000) {
            val nodes=Wearable.getNodeClient(context).connectedNodes.await()
            if(nodes.isEmpty()) "No connected watch. Pair it using the Google Pixel Watch app."
            else {
                val installed=Wearable.getCapabilityClient(context).getCapability("trailpulse_live_hr_v04",CapabilityClient.FILTER_REACHABLE).await().nodes.map { it.id }.toSet()
                nodes.joinToString("\n") { "${it.displayName}: "+if(it.id in installed) "TrailPulse detected" else "TrailPulse not detected" }
            }
        } }.getOrElse { "Could not check watch connection. Try Refresh." }
    }
    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { BundledWatchInstaller.info(context) } }
            .onSuccess { installer=it }.onFailure { status="Watch installer is missing from this phone build." }
        refresh()
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BundledWatchInstaller.MIME)) { uri ->
        if(uri!=null) scope.launch {
            busy=true
            try {
                withContext(Dispatchers.IO) {
                    val output=context.contentResolver.openOutputStream(uri,"wt") ?: error("Could not open the selected file.")
                    output.use { BundledWatchInstaller.write(context,it) }
                }
                status="Watch installer saved. Install this APK on the watch using Wireless debugging."
            } catch(e: Exception) {
                if(e is CancellationException) throw e
                status=e.message?:"Could not save the watch installer."
            } finally { busy=false }
        }
    }
    Text("Watch setup",style=MaterialTheme.typography.titleLarge)
    Text(connection,style=MaterialTheme.typography.bodySmall)
    installer?.let { info -> Text("Watch app ${info.version} is included with this phone app (${info.bytes/1048576} MB).",style=MaterialTheme.typography.bodySmall) }
    Text("For a new or replacement watch, save or share the included installer. It must be installed on the watch separately; installing this phone app does not install it on the watch.",style=MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={ installer?.let { save.launch(it.filename) } },enabled=installer!=null && !busy) { Text("Save watch APK") }
        OutlinedButton(onClick={ installer?.let { info -> scope.launch {
            busy=true
            try {
                val file=withContext(Dispatchers.IO) { BundledWatchInstaller.shareFile(context,info) }
                val uri=FileProvider.getUriForFile(context,"${context.packageName}.files",file)
                val intent=Intent(Intent.ACTION_SEND).setType(BundledWatchInstaller.MIME)
                    .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(intent,"Share watch installer"))
            } catch(e: Exception) {
                if(e is CancellationException) throw e
                status=e.message?:"Could not share the watch installer."
            } finally { busy=false }
        } } },enabled=installer!=null && !busy) { Text("Share watch APK") }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        TextButton(onClick=openWatch) { Text("Open watch app") }
        TextButton(onClick={ scope.launch { refresh() } }) { Text("Refresh") }
        TextButton(onClick={ steps=!steps }) { Text(if(steps) "Hide steps" else "Setup steps") }
    }
    if(steps) Text("1. Enable Developer options → Wireless debugging on your watch.\n"+
        "2. Pair your computer once using ‘Pair new device’ and adb pair with its pairing address.\n"+
        "3. Use adb connect with the main Wireless debugging address, then adb -s WATCH_ADDRESS install -r ${installer?.filename?:"TrailPulse-watch.apk"}.\n"+
        "4. Open TrailPulse on the watch, grant heart-rate permissions, then save your watch layout below.\n"+
        "This APK is for the watch only. Keep it off the phone.",style=MaterialTheme.typography.bodySmall)
    if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall)
}
