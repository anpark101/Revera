/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/ui/screens/ListenTogetherMembersSheet.kt (v1.12).
 * Styled for Revera's dark glass Material 3 aesthetic.
 */
package com.music.spotui.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.listentogether.ListenTogether
import com.music.spotui.listentogether.PartyPseudonyms
import com.music.spotui.listentogether.PartyStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenTogetherSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by ListenTogether.status.collectAsState()
    val snapshot by ListenTogether.snapshot.collectAsState()
    val isHost by ListenTogether.isHost.collectAsState()
    val myMemberId by ListenTogether.memberId.collectAsState()
    val activities by ListenTogether.activities.collectAsState()
    val lastError by ListenTogether.lastError.collectAsState()

    var nameInput by remember { mutableStateOf(ListenTogether.displayName) }
    var joinInput by remember { mutableStateOf("") }
    var serverInput by remember { mutableStateOf(ListenTogether.customServerUrl) }
    var showServerSection by remember { mutableStateOf(ListenTogether.customServerUrl.isNotBlank()) }
    var serverProbeResult by remember { mutableStateOf<String?>(null) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                            .background(Color(0xFF1DB954).copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Group,
                            contentDescription = null,
                            tint = Color(0xFF1DB954),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Listen Together", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        val rtt = ListenTogether.clock.bestRttMs
                        val sub = when (status) {
                            PartyStatus.CONNECTED -> if (rtt >= 0L) "Connected · ${rtt}ms NTP sync" else "Connected"
                            PartyStatus.CONNECTING -> "Connecting to Jam server..."
                            PartyStatus.RECONNECTING -> "Reconnecting..."
                            PartyStatus.ERROR -> "Connection issue"
                            PartyStatus.IDLE -> "Sync live playback with up to 5 friends"
                        }
                        Text(sub, fontSize = 12.sp, color = Color.White.copy(alpha = 0.65f))
                    }
                }
                if (status == PartyStatus.CONNECTING || status == PartyStatus.RECONNECTING) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF1DB954))
                }
            }

            if (!lastError.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFFF5252).copy(alpha = 0.14f))
                        .padding(12.dp),
                ) {
                    Text(lastError.orEmpty(), fontSize = 12.sp, color = Color(0xFFFF8A80))
                }
            }

            val snap = snapshot
            if (snap == null) {
                // Display name
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        ListenTogether.setUserDisplayName(context, it)
                    },
                    label = { Text("Your display name") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = {
                            val rnd = PartyPseudonyms.random()
                            nameInput = rnd
                            ListenTogether.setUserDisplayName(context, rnd)
                        }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Randomize name", tint = Color.White.copy(alpha = 0.75f))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = {
                        ListenTogether.setUserDisplayName(context, nameInput)
                        scope.launch { ListenTogether.createParty(context) }
                    },
                    enabled = status != PartyStatus.CONNECTING,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954), contentColor = Color.Black),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text("Start a Jam Room", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = joinInput,
                        onValueChange = { joinInput = it },
                        label = { Text("6-char code or invite link") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            ListenTogether.setUserDisplayName(context, nameInput)
                            scope.launch { ListenTogether.joinParty(context, joinInput) }
                        },
                        enabled = joinInput.isNotBlank() && status != PartyStatus.CONNECTING,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(54.dp),
                    ) {
                        Text("Join", fontWeight = FontWeight.SemiBold)
                    }
                }

                Text(
                    text = if (showServerSection) "Hide custom server" else "Use custom self-hosted Jam server",
                    fontSize = 12.sp,
                    color = Color(0xFF82B1FF),
                    modifier = Modifier.clickable { showServerSection = !showServerSection },
                )

                if (showServerSection) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.05f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = serverInput,
                            onValueChange = { serverInput = it },
                            label = { Text("Server URL (blank = default BitChord relay)") },
                            placeholder = { Text(ListenTogether.DEFAULT_SERVER_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    ListenTogether.setServerUrl(context, serverInput)
                                    val target = serverInput.ifBlank { ListenTogether.DEFAULT_SERVER_URL }
                                    scope.launch {
                                        serverProbeResult = "Testing..."
                                        serverProbeResult = ListenTogether.probeServer(target).fold(
                                            onSuccess = { ms -> "Healthy (${ms}ms)" },
                                            onFailure = { e -> "Failed: ${e.message}" },
                                        )
                                    }
                                },
                            ) {
                                Text("Save & Test /healthz", fontSize = 12.sp)
                            }
                            if (!serverProbeResult.isNullOrBlank()) {
                                Text(
                                    serverProbeResult.orEmpty(),
                                    fontSize = 12.sp,
                                    color = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                            }
                        }
                    }
                }
            } else {
                // Active Room Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text("ROOM CODE", fontSize = 11.sp, color = Color.White.copy(alpha = 0.55f), fontWeight = FontWeight.SemiBold)
                            Text(
                                text = snap.code,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 3.sp,
                                color = Color(0xFF1DB954),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Jam Code", snap.code))
                                Toast.makeText(context, "Copied code ${snap.code}", Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy code", tint = Color.White)
                            }
                            IconButton(onClick = {
                                val url = ListenTogether.inviteUrl() ?: snap.code
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "Join my Revera Jam room (${snap.code}): $url")
                                }
                                context.startActivity(Intent.createChooser(send, "Share Jam Invite"))
                            }) {
                                Icon(Icons.Rounded.Share, contentDescription = "Share link", tint = Color.White)
                            }
                        }
                    }

                    snap.playback.currentTrack?.let { tr ->
                        Text(
                            text = "${if (snap.playback.isPlaying) "Playing" else "Paused"}: ${tr.title} — ${tr.artist}",
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                    }

                    if (isHost) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Host-only playback control", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("Only you can skip, pause, or change songs", fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f))
                            }
                            Switch(
                                checked = snap.hostOnlyControl,
                                onCheckedChange = { ListenTogether.sendSetHostOnlyControl(it) },
                            )
                        }
                    }
                }

                // Members list
                Text(
                    text = "Members (${snap.members.size}/${snap.maxMembers})",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.9f),
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snap.members.forEach { member ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.04f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (member.connected) Color(0xFF1DB954) else Color.Gray),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = buildString {
                                        append(member.name)
                                        if (member.id == myMemberId) append(" (You)")
                                        if (member.isHost || member.id == snap.hostId) append(" · Host")
                                    },
                                    fontSize = 14.sp,
                                    color = Color.White,
                                )
                            }
                            if (isHost && member.id != myMemberId) {
                                IconButton(
                                    onClick = { ListenTogether.sendKick(member.id) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.PersonRemove,
                                        contentDescription = "Remove member",
                                        tint = Color(0xFFFF8A80),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (activities.isNotEmpty()) {
                    Text("Recent Activity", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.75f))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        activities.take(5).forEach { act ->
                            Text(
                                text = "${act.actorName}: ${act.summary}",
                                fontSize = 12.sp,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { ListenTogether.leaveParty(context) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Leave Jam Room", color = Color(0xFFFF8A80), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
