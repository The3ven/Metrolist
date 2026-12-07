package com.metrolist.android.ui.component

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.metrolist.android.ui.theme.MetrolistTheme
import com.metrolist.android.utils.LogCollector
import com.metrolist.android.utils.ShakeDetector
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.send_logs
import com.metrolist.shared.generated.resources.send_logs_failed
import com.metrolist.shared.generated.resources.send_logs_prompt
import com.metrolist.shared.generated.resources.send_logs_subject
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Host composable that listens for a shake gesture (while enabled and resumed) and,
 * on shake, offers to collect and share a diagnostic log.
 *
 * Call once from the app's root content.
 */
@Composable
fun ShakeToSendLogs() {
    val enabled = Settings.shared.shakeToSendLogs
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var showDialog by remember { mutableStateOf(false) }
    val shakeDetector = remember { ShakeDetector { showDialog = true } }

    DisposableEffect(enabled, lifecycleOwner) {
        if (!enabled) {
            shakeDetector.stop()
            onDispose { }
        } else {
            val observer =
                LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> shakeDetector.start(context)
                        Lifecycle.Event.ON_PAUSE -> shakeDetector.stop()
                        else -> {}
                    }
                }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                shakeDetector.start(context)
            }
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                shakeDetector.stop()
            }
        }
    }

    if (showDialog) {
        val chooserTitle = stringResource(Res.string.send_logs)
        val subject = stringResource(Res.string.send_logs_subject)
        val failed = stringResource(Res.string.send_logs_failed)
        MetrolistTheme {
            AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(Res.string.send_logs)) },
            text = { Text(stringResource(Res.string.send_logs_prompt)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDialog = false
                        coroutineScope.launch {
                            val ok = LogCollector.share(context, chooserTitle, subject)
                            if (!ok) {
                                Toast.makeText(context, failed, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) {
                    Text(stringResource(Res.string.send_logs))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
            )
        }
    }
}
