/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.deviceconnect

import com.metrolist.shared.api.isLiveLyricsVideo
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.api.lyrics.romanizer.LyricsRomanizer
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.repository.translationSourceLine
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_LINES = 400
private const val MAX_LINE_CHARS = 160
private const val MAX_TEXT_CHARS = 12_000
private const val BREAK_MS = 5_000L

/**
 * Loads [song]'s lyrics like the player does and prepares them for a character display, which can
 * only draw ASCII. Displays show English and Hinglish: Hindi is always romanized, whatever the
 * phone's romanization settings are, and lines in any other script are left out.
 */
suspend fun LyricsRepository.deviceConnectLyrics(
    song: SongItem,
    durationMs: Long?,
): LyricsPayload {
    val result =
        getLyrics(
            videoId = song.id,
            title = song.title,
            artist = song.artists.joinToString { it.name },
            duration = durationMs,
            album = song.album?.name,
            preferVideoProviders = isLiveLyricsVideo(song.musicVideoType, song.title),
        ) ?: return LyricsPayload(song.id)
    val offsetMs = LyricsUtils.combinedLyricsOffsetMs(getLyricsOffset(song.id), Settings.shared.globalLyricsOffsetMs)
    return withContext(Dispatchers.Default) {
        val entries = LyricsUtils.parseMlxDocument(result.lyrics)?.lines ?: LyricsUtils.parseLyrics(result.lyrics)
        // The romanizer cannot read Hindi without its data file; this downloads it once.
        val hindi = entries.map(::translationSourceLine).filter { line -> line.any { it in DEVANAGARI } }
        if (hindi.isNotEmpty()) LyricsRomanizer.prepareDictionariesIfNeeded(hindi.joinToString("\n"), HINDI)
        deviceConnectLyricsPayload(song.id, entries, offsetMs) { hinglishLine(it) }
    }
}

/** English or Hinglish text of [entry], or nothing when it is in another script. */
internal suspend fun hinglishLine(
    entry: LyricsEntry,
    romanizeHindi: suspend (String) -> String? = { LyricsRomanizer.romanize(it, it, HINDI, cyrillicByLine = false) },
): String {
    val line = translationSourceLine(entry)
    if (line.any { it.isLetter() && !it.isLatin() && it !in DEVANAGARI }) return ""
    val text = StringBuilder()
    var end = 0
    // Word by word, so the spelling rules never touch English words in the same line.
    for (word in HINDI_WORD.findAll(line)) {
        text.append(line, end, word.range.first)
        val romanized = romanizeHindi(word.value).orEmpty()
        text.append(casualHinglish(LyricsRomanizer.stripAccents(romanized)))
        end = word.range.last + 1
    }
    text.append(line, end, line.length)
    return LyricsRomanizer.stripAccents(text.toString())
}

/** Turns the romanizer's letter-by-letter spelling into the usual one: "mujhase karatii" becomes "mujhse karti". */
internal fun casualHinglish(romanized: String): String {
    var word = romanized.lowercase()
    COMMON_WORDS[word]?.let { return it }
    for (index in word.indices.reversed()) {
        val silent = SILENT_A.matchAt(word, index)?.range?.last ?: continue
        word = word.removeRange(silent, silent + 1)
    }
    return word
        .replace(Regex("(ii|uu|aa)$")) { it.value.take(1) }
        .replace("ii", "ee")
        .replace("uu", "oo")
}

private val HINDI = setOf("Hindi")
private const val CONSONANT = "(?:chh|kh|gh|ch|jh|th|dh|ph|bh|sh|[b-df-hj-np-tv-z])"
private val SILENT_A = Regex("[aeiou]${CONSONANT}a(?=$CONSONANT[aeiou])")
private val COMMON_WORDS =
    mapOf(
        "men" to "mein",
        "nahiin" to "nahi",
        "yuun" to "yun",
        "vah" to "woh",
        "vo" to "wo",
        "yah" to "yeh",
        "pahale" to "pehle",
        "kahate" to "kehte",
        "rahate" to "rehte",
    )
private val HINDI_WORD = Regex("[\\u0900-\\u097F]+")
private val DEVANAGARI = '\u0900'..'\u097F'

private fun Char.isLatin(): Boolean = this <= '\u024F' || this in '\u1E00'..'\u1EFF'

internal suspend fun deviceConnectLyricsPayload(
    songId: String,
    entries: List<LyricsEntry>,
    offsetMs: Int,
    latinText: suspend (LyricsEntry) -> String,
): LyricsPayload {
    if (!LyricsUtils.hasPlaybackTiming(entries)) return LyricsPayload(songId)
    val lines = entries.filterNot(LyricsEntry::isBackground).sortedBy(LyricsEntry::time)
    val times = mutableListOf<Long>()
    val texts = mutableListOf<String>()
    var chars = 0

    fun add(
        timeMs: Long,
        text: String,
    ) {
        if (text.isEmpty() && texts.lastOrNull().isNullOrEmpty()) return
        times += LyricsUtils.lyricsSeekPositionForOffset(timeMs, offsetMs)
        texts += text
        chars += text.length + 1
    }
    for ((index, entry) in lines.withIndex()) {
        if (texts.size >= MAX_LINES || chars >= MAX_TEXT_CHARS) break
        add(entry.time, latinText(entry).toDisplayAscii())
        val next = lines.getOrNull(index + 1)
        if (entry.endTime == null && entry.words.isNullOrEmpty()) continue
        val end = LyricsUtils.getLineEndTime(entry, next).coerceAtLeast(entry.time)
        if (next == null || next.time - end >= BREAK_MS) add(end, "")
    }
    if (texts.all(String::isEmpty)) return LyricsPayload(songId)
    return LyricsPayload(songId, times, texts.joinToString("\n"))
}

private const val ACCENTED = "àáâãäåāăąçćčďèéêëēėęěğìíîïīįłñńňòóôõöøōőřßśşšťùúûüūůűýÿźżž"
private const val UNACCENTED = "aaaaaaaaacccdeeeeeeeegiiiiiilnnnoooooooorsssstuuuuuuuyyzzz"

private fun Char.withoutAccent(): Char {
    val index = ACCENTED.indexOf(lowercaseChar())
    if (this < '\u0080' || index < 0) return this
    return if (isUpperCase()) UNACCENTED[index].uppercaseChar() else UNACCENTED[index]
}

private fun String.toDisplayAscii(): String =
    replace('\u2018', '\'')
        .replace('\u2019', '\'')
        .replace('\u201C', '"')
        .replace('\u201D', '"')
        .replace("\u2026", "...")
        .replace('\u2013', '-')
        .replace('\u2014', '-')
        .map { if (it.isWhitespace()) ' ' else it.withoutAccent() }
        .filter { it in ' '..'~' }
        .joinToString("")
        .replace(Regex(" {2,}"), " ")
        .trim()
        .take(MAX_LINE_CHARS)
