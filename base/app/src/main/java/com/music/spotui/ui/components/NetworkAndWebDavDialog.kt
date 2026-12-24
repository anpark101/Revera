/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/ui/screens/{NetworkProxySettingsScreen,WebDavSettingsScreen}.kt (v1.12).
 * Styled for Revera's dark glass Material 3 aesthetic.
 */
package com.music.spotui.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.network.NetworkAndWebDavPrefs
import com.music.spotui.network.ProxyConfig
import com.music.spotui.network.ProxyProtocol
import com.music.spotui.network.ProxyTester
import com.music.spotui.network.WebDavClient
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkProxySheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var enabled by remember { mutableStateOf(NetworkAndWebDavPrefs.proxyEnabled) }
    var protocol by remember { mutableStateOf(NetworkAndWebDavPrefs.proxyProtocol) }
    var host by remember { mutableStateOf(NetworkAndWebDavPrefs.proxyHost) }
    var portText by remember { mutableStateOf(NetworkAndWebDavPrefs.proxyPort.toString()) }
    var username by remember { mutableStateOf(NetworkAndWebDavPrefs.proxyUsername) }
    var password by remember { mutableStateOf(NetworkAndWebDavPrefs.proxyPassword) }
    var statusText by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF14151B),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF448AFF).copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Public, contentDescription = null, tint = Color(0xFF82B1FF))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Network Proxy", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("Route HTTP, HTTPS, or SOCKS5 traffic", fontSize = 12.sp, color = Color.White.copy(alpha = 0.65f))
                    }
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProxyProtocol.entries.forEach { proto ->
                    FilterChip(
                        selected = protocol == proto,
                        onClick = { protocol = proto },
                        label = { Text(proto.name) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Proxy host / IP") },
                    placeholder = { Text("127.0.0.1 or proxy.example.com") },
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!statusText.isNullOrBlank()) {
                Text(statusText.orEmpty(), fontSize = 12.sp, color = Color(0xFF82B1FF))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val port = portText.toIntOrNull() ?: 0
                        val candidate = ProxyConfig(
                            enabled = true,
                            protocol = protocol,
                            host = host,
                            port = port,
                            username = username,
                            password = password,
                        )
                        val err = candidate.validationError(requireConfigured = true)
                        if (err != null) {
                            statusText = "Invalid proxy configuration: $err"
                        } else {
                            scope.launch {
                                statusText = "Testing proxy reachability..."
                                statusText = ProxyTester.test(candidate).fold(
                                    onSuccess = { ms -> "Proxy reachable (${ms}ms RTT)" },
                                    onFailure = { e -> "Proxy test failed: ${e.message}" },
                                )
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Test Proxy")
                }

                Button(
                    onClick = {
                        val port = portText.toIntOrNull() ?: 0
                        val candidate = ProxyConfig(enabled, protocol, host, port, username, password)
                        val err = candidate.validationError()
                        if (err != null) {
                            statusText = "Cannot enable invalid proxy: $err"
                        } else {
                            NetworkAndWebDavPrefs.saveProxy(
                                context = context,
                                enabled = enabled,
                                protocol = protocol,
                                host = host,
                                port = port,
                                username = username,
                                password = password,
                            )
                            Toast.makeText(context, if (enabled) "Proxy enabled" else "Proxy saved (off)", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF448AFF), contentColor = Color.White),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save & Apply", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebDavCloudSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tracks by NetworkAndWebDavPrefs.webDavTracks.collectAsState()

    var url by remember { mutableStateOf(NetworkAndWebDavPrefs.webDavUrl) }
    var username by remember { mutableStateOf(NetworkAndWebDavPrefs.webDavUsername) }
    var password by remember { mutableStateOf(NetworkAndWebDavPrefs.webDavPassword) }
    var statusText by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF14151B),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF7C4DFF).copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Cloud, contentDescription = null, tint = Color(0xFFB388FF))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("WebDAV Cloud Library & Sync", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("Stream Nextcloud / Synology lossless folders & cloud backup", fontSize = 12.sp, color = Color.White.copy(alpha = 0.65f))
                }
            }

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("WebDAV folder URL") },
                placeholder = { Text("https://cloud.example.com/remote.php/dav/files/me/Music") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("App password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!statusText.isNullOrBlank()) {
                Text(statusText.orEmpty(), fontSize = 12.sp, color = Color(0xFFB388FF))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        NetworkAndWebDavPrefs.saveWebDav(context, url, username, password)
                        scope.launch {
                            statusText = "Testing PROPFIND..."
                            statusText = WebDavClient.testConnection(url, username, password).fold(
                                onSuccess = { "Connected to WebDAV server" },
                                onFailure = { e -> "Connection failed: ${e.message}" },
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Test & Save", fontSize = 13.sp)
                }
                Button(
                    onClick = {
                        NetworkAndWebDavPrefs.saveWebDav(context, url, username, password)
                        scope.launch {
                            statusText = "Scanning WebDAV audio files..."
                            statusText = NetworkAndWebDavPrefs.scanWebDavLibrary().fold(
                                onSuccess = { list -> "Found ${list.size} audio tracks" },
                                onFailure = { e -> "Scan failed: ${e.message}" },
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C4DFF), contentColor = Color.White),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Scan Music", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            // Cloud Backup / Restore buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        NetworkAndWebDavPrefs.saveWebDav(context, url, username, password)
                        scope.launch {
                            statusText = "Uploading cloud backup..."
                            statusText = NetworkAndWebDavPrefs.uploadCloudBackup(context).fold(
                                onSuccess = { "Backup uploaded to WebDAV" },
                                onFailure = { e -> "Upload failed: ${e.message}" },
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Cloud Backup", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        NetworkAndWebDavPrefs.saveWebDav(context, url, username, password)
                        scope.launch {
                            statusText = "Restoring cloud backup..."
                            statusText = NetworkAndWebDavPrefs.restoreCloudBackup(context).fold(
                                onSuccess = { n -> "Restored $n preference keys from WebDAV" },
                                onFailure = { e -> "Restore failed: ${e.message}" },
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Cloud Restore", fontSize = 12.sp)
                }
            }

            if (tracks.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Cloud Tracks (${tracks.size}) — tap to stream",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tracks.take(40).forEachIndexed { index, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .clickable {
                                    NetworkAndWebDavPrefs.playWebDavTrack(index)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${track.artist} · ${track.album}", fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color(0xFFB388FF))
                        }
                    }
                }
            }
        }
    }
}
