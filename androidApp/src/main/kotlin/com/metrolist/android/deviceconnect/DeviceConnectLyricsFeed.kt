/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.deviceconnect

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.deviceconnect.LyricsPayload
import com.metrolist.shared.deviceconnect.deviceConnectLyrics
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.repository.LyricsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds

private const val SETTLE_MS = 1_200L

/** Sends the playing song's lyrics to connected displays; runs until cancelled. */
internal suspend fun feedDeviceConnectLyrics(
    manager: DeviceConnectManager,
    repository: LyricsRepository,
    dao: DatabaseDao,
    currentSong: Flow<SongItem?>,
    durationMs: () -> Long,
) {
    combine(currentSong, manager.lyricsWanted) { song, wanted -> song.takeIf { wanted } }
        .distinctUntilChangedBy { it?.id }
        .collectLatest { song ->
            if (song == null) return@collectLatest
            manager.shareLyrics(LyricsPayload(song.id))
            delay(SETTLE_MS.milliseconds) // Skipping through songs must not query the providers for each.
            // Picking other lyrics, editing them or changing their offset updates the display too.
            dao
                .lyrics(song.id)
                .map { listOf(it?.lyrics, it?.userLyrics, it?.offsetMs) }
                .distinctUntilChanged()
                .collectLatest {
                    try {
                        val duration = durationMs().takeIf { it > 0L } ?: song.duration?.times(1_000L)
                        manager.shareLyrics(repository.deviceConnectLyrics(song, duration))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // No lyrics for this song; the display keeps showing the artist.
                    }
                }
        }
}
