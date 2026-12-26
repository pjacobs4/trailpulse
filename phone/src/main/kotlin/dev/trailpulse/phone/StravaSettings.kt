package dev.trailpulse.phone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.trailpulse.core.StravaConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun StravaSettings(
    client: StravaClient, revision: Int, openUrl: (String) -> Unit,
    notice: (String) -> Unit, changed: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf(StravaConnection("", false, false, "")) }
    var clientId by remember { mutableStateOf("") }
    // Never use rememberSaveable for a client secret.
    var secret by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(revision) {
        try {
            info = client.connection()
            clientId = info.clientId
        } catch(e: Exception) {
            if(e is CancellationException) throw e
            notice(e.message ?: "Could not read the Strava connection.")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Strava", style = MaterialTheme.typography.titleLarge)
        Text(if(info.connected) "Connected${info.athleteName.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}" else "Not connected")
        Text("Sign in once, then upload saved recordings directly from this phone. No server is needed.", fontSize = 12.sp)
        if(!info.hasSecret || editing) {
            OutlinedTextField(clientId, { clientId = it }, enabled = !busy, label = { Text("Client ID") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(secret, { secret = it }, enabled = !busy,
                label = { Text(if(info.hasSecret) "Client Secret · blank keeps saved" else "Client Secret") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Use your own Strava API application. Set its Authorization Callback Domain to localhost. Your secret is encrypted on this phone; access and refresh tokens are obtained during sign-in.", fontSize = 12.sp)
            TextButton(onClick = { openUrl("https://www.strava.com/settings/api") }, enabled = !busy) { Text("Open Strava API settings") }
        } else {
            Text("App credentials saved · Client ID ${info.clientId}", fontSize = 12.sp)
            TextButton(onClick = { editing = true }, enabled = !busy) { Text("Change app credentials") }
        }
        Button(enabled = !busy, onClick = { scope.launch {
            busy = true
            try {
                val url = client.connect(clientId, secret)
                secret = ""; editing = false
                changed()
                openUrl(url)
            } catch(e: Exception) {
                if(e is CancellationException) throw e
                notice(e.message ?: "Could not start Strava sign-in.")
            } finally { busy = false }
        } }) { Text(if(busy) "Connecting…" else "Connect with Strava") }
        if(info.hasSecret) TextButton(enabled = !busy, onClick = { scope.launch {
            busy = true
            try {
                client.disconnect(); secret = ""; changed()
                notice("Strava connection and credentials removed from this phone. Recordings and uploaded activities are unchanged.")
            } catch(e: Exception) {
                if(e is CancellationException) throw e
                notice(e.message ?: "Could not disconnect.")
            } finally { busy = false }
        } }) { Text("Disconnect and remove credentials") }
        Text("Uploads happen only when you choose Upload on a saved ride. Each upload is an E-Mountain Bike Ride. Full bike telemetry stays in TrailPulse and your ZIP export.", fontSize = 12.sp)
    }
}
