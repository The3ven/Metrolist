package com.metrolist.android.ui.component

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.metrolist.android.R
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.playback.AudioCacheManager
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.send_action
import com.metrolist.shared.generated.resources.send_to_device
import com.metrolist.shared.generated.resources.send_to_device_connected
import com.metrolist.shared.generated.resources.send_to_device_empty
import com.metrolist.shared.generated.resources.send_to_device_offline
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/**
 * AirDrop-style song sharing: lists paired Device Connect peers and sends the
 * downloaded audio files (one or many) over the encrypted link.
 */
@Composable
fun SendToDeviceDialog(
    songs: List<SongItem>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cacheManager: AudioCacheManager = koinInject()
    val scope = rememberCoroutineScope()
    val state by AndroidDeviceConnect.manager.state.collectAsState()
    var sendingTo by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    AlertDialog(
        onDismissRequest = { if (sendingTo == null) onDismiss() },
        title = { Text(stringResource(Res.string.send_to_device)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val devices = state.pairedDevices
                if (devices.isEmpty()) {
                    Text(stringResource(Res.string.send_to_device_empty))
                } else {
                    devices.forEach { device ->
                        val connected =
                            state.peers.any {
                                it.id == device.deviceId && it.state == DeviceConnectManager.PeerState.CONNECTED
                            }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(device.deviceName, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    stringResource(
                                        if (connected) {
                                            Res.string.send_to_device_connected
                                        } else {
                                            Res.string.send_to_device_offline
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                enabled = connected && sendingTo == null,
                                onClick = {
                                    sendingTo = device.deviceId
                                    progress = 0 to songs.size
                                    scope.launch {
                                        var sent = 0
                                        for (song in songs) {
                                            val bytes =
                                                withContext(Dispatchers.IO) {
                                                    val resource = cacheManager.getCachedPlaybackResource(song, touch = false)
                                                    resource?.url?.toUri()?.let { uri ->
                                                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                                    }
                                                }
                                            if (bytes != null) {
                                                val ok =
                                                    AndroidDeviceConnect.manager.sendFile(
                                                        device.deviceId,
                                                        DeviceConnectManager.SharedFile(
                                                            songId = song.id,
                                                            title = song.title,
                                                            artist = song.artists.joinToString(", ") { it.name },
                                                            mimeType = "audio/mp4",
                                                            bytes = bytes,
                                                        ),
                                                    )
                                                if (ok) sent++
                                            }
                                            progress = sent to songs.size
                                        }
                                        sendingTo = null
                                        progress = null
                                        Toast
                                            .makeText(
                                                context,
                                                if (sent == songs.size) {
                                                    context.getString(R.string.file_sent)
                                                } else {
                                                    context.getString(R.string.file_send_failed)
                                                },
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        if (sent > 0) onDismiss()
                                    }
                                },
                            ) {
                                if (sendingTo == device.deviceId) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text(stringResource(Res.string.send_action))
                                }
                            }
                        }
                    }
                    progress?.let { (sent, total) ->
                        LinearProgressIndicator(
                            progress = { if (total > 0) sent.toFloat() / total else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "$sent / $total",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = sendingTo == null) {
                Text(stringResource(Res.string.close))
            }
        },
    )
}
