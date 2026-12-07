package com.metrolist.shared.ui.components

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import com.metrolist.shared.model.SongItem

/**
 * Opens the "send to device" flow for the given songs. Provided by platforms that
 * support device-to-device sharing; null hides the action from selection menus.
 */
val LocalSendToDevice: ProvidableCompositionLocal<((List<SongItem>) -> Unit)?> = staticCompositionLocalOf { null }
