package com.metrolist.android.ui.component

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
 * downloaded audio file over the encrypted link.
 */
@Composable
fun SendToDeviceDialog(
    song: SongItem,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cacheManager: AudioCacheManager = koinInject()
    val scope = rememberCoroutineScope()
    val state by AndroidDeviceConnect.manager.state.collectAsState()
    var sendingTo by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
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
                                    scope.launch {
                                        val bytes =
                                            withContext(Dispatchers.IO) {
                                                val resource =
                                                    cacheManager.getCachedPlaybackResource(song, touch = false)
                                                resource?.url?.toUri()?.let { uri ->
                                                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                                }
                                            }
                                        val ok =
                                            bytes != null &&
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
                                        sendingTo = null
                                        Toast
                                            .makeText(
                                                context,
                                                context.getString(if (ok) R.string.file_sent else R.string.file_send_failed),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        if (ok) onDismiss()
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
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.close))
            }
        },
    )
}
