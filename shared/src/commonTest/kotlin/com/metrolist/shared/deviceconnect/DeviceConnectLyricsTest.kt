/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.deviceconnect

import com.metrolist.shared.model.LyricsEntry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceConnectLyricsTest {
    private suspend fun payload(
        vararg entries: LyricsEntry,
        offsetMs: Int = 0,
    ) = deviceConnectLyricsPayload("song", entries.toList(), offsetMs) { it.text }

    @Test
    fun linesAreOrderedCleanedAndShiftedByTheSavedOffset() =
        runTest {
            val result =
                payload(
                    LyricsEntry(4_000, "second \u2019line\u2026"),
                    LyricsEntry(1_000, "  first\tline "),
                    LyricsEntry(2_000, "echo", isBackground = true),
                    offsetMs = 1_500,
                )
            assertEquals(LyricsPayload("song", listOf(0L, 2_500L), "first line\nsecond 'line..."), result)
        }

    @Test
    fun longBreaksAndTheEndBecomeOneEmptyLine() =
        runTest {
            val result =
                payload(
                    LyricsEntry(1_000, "one", endTime = 3_000),
                    LyricsEntry(9_000, "\u266A"),
                    LyricsEntry(20_000, "two", endTime = 22_000),
                )
            assertEquals(LyricsPayload("song", listOf(1_000L, 3_000L, 20_000L, 22_000L), "one\n\ntwo\n"), result)
        }

    // What the romanizer returns for these words once its data file is there.
    private val romanizer =
        mapOf(
            "\u092E\u0941\u091D\u0938\u0947" to "mujhase",
            "\u092C\u093E\u0924" to "baat",
            "\u0915\u0930\u0924\u0940" to "karatii",
            "\u0939\u0948" to "hai",
        )

    private suspend fun shown(text: String) = hinglishLine(LyricsEntry(0, text)) { romanizer[it] }

    @Test
    fun onlyEnglishAndHinglishLinesAreShown() =
        runTest {
            assertEquals("You belong with me", shown("You belong with me"))
            assertEquals("Tum hi ho", shown("Tum hi ho"))
            assertEquals("mujhse baat karti hai, paradise", shown(romanizer.keys.joinToString(" ") + ", paradise"))
            for (other in listOf("\u0CA8\u0CBF\u0CA8\u0CCD\u0CA8", "\u0C28\u0C41 baby", "\uC548\uB155", "\u041F\u0440\u0438", "\u611B")) {
                assertEquals("", shown(other))
            }
        }

    @Test
    fun accentedLettersKeepTheirBaseLetter() =
        runTest {
            assertEquals("Cafe Ole nino", payload(LyricsEntry(1_000, "Caf\u00E9 Ol\u00E9 ni\u00F1o"), LyricsEntry(2_000, "x")).text.lines().first())
        }

    @Test
    fun hindiSpellingIsCasual() {
        val expected =
            mapOf("badalate" to "badalte", "chiiz" to "cheez", "zamaane" to "zamaane", "zindagii" to "zindagi", "men" to "mein", "tuu" to "tu")
        expected.forEach { (romanized, casual) -> assertEquals(casual, casualHinglish(romanized)) }
    }

    @Test
    fun lyricsWithoutTimingOrDrawableTextAreNotSent() =
        runTest {
            assertEquals(LyricsPayload("song"), payload(LyricsEntry(0, "one"), LyricsEntry(0, "two")))
            assertEquals(LyricsPayload("song"), payload(LyricsEntry(1_000, "\u0C95"), LyricsEntry(2_000, "\u0C96")))
            assertEquals(LyricsPayload("song"), payload())
        }

    @Test
    fun displaysReceivePlaybackWithoutPitchSupport() {
        val info = DeviceInfoPayload("id", "name", "model", playbackVersion = 5, supportsPlaybackClock = true)
        assertEquals(0, negotiatedPlaybackVersion(info))
        assertEquals(5, negotiatedPlaybackVersion(info.copy(supportsPlaybackPitch = true)))
        assertEquals(5, negotiatedPlaybackVersion(info.copy(supportsLyrics = true)))
        assertEquals(0, negotiatedPlaybackVersion(info.copy(supportsPlaybackClock = false, supportsLyrics = true)))
    }
}
