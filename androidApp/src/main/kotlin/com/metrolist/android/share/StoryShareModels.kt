package com.metrolist.android.share

import android.graphics.Typeface
import android.util.Log
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.story_font_mono
import com.metrolist.shared.generated.resources.story_font_sans
import com.metrolist.shared.generated.resources.story_font_serif
import org.jetbrains.compose.resources.StringResource
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Background treatment for the shared Instagram-story poster. */
enum class StoryBackgroundStyle {
    GRADIENT,
    BLURRED_ART,
}

/**
 * A resolved pair of typefaces for the story poster.
 * @param syntheticBold true when no real bold face was found and the bold text
 * should be emulated via [android.text.TextPaint.setFakeBoldText].
 */
data class StoryTypefaces(
    val regular: Typeface,
    val bold: Typeface,
    val syntheticBold: Boolean,
)

/** Font choices offered for the story poster. */
enum class StoryFont(
    val label: StringResource,
) {
    SANS(Res.string.story_font_sans),
    SERIF(Res.string.story_font_serif),
    MONO(Res.string.story_font_mono),
    ;

    fun resolve(): StoryTypefaces =
        cache.getOrPut(this) {
            when (this) {
                SANS -> systemFaces(SANS_REGULAR, SANS_BOLD, Typeface.SANS_SERIF)
                SERIF -> systemFaces(SERIF_REGULAR, SERIF_BOLD, Typeface.SERIF)
                MONO -> systemFaces(MONO_REGULAR, MONO_BOLD, Typeface.MONOSPACE)
            }
        }

    private fun systemFaces(
        regularNames: List<String>,
        boldNames: List<String>,
        fallback: Typeface,
    ): StoryTypefaces {
        val regular = loadFirst(regularNames) ?: fallback
        val bold = loadFirst(boldNames)
        return StoryTypefaces(
            regular = regular,
            bold = bold ?: regular,
            syntheticBold = bold == null,
        )
    }

    private fun loadFirst(names: List<String>): Typeface? {
        for (name in names) {
            val file = File(SYSTEM_FONT_DIR, name)
            if (file.exists()) {
                val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull()
                if (typeface != null) return typeface
                Log.w("StoryFont", "Found $file but could not load it as a typeface")
            }
        }
        return null
    }

    companion object {
        private const val SYSTEM_FONT_DIR = "/system/fonts"
        private val SANS_REGULAR = listOf("Roboto-Regular.ttf", "DroidSans.ttf")
        private val SANS_BOLD = listOf("Roboto-Bold.ttf", "DroidSans-Bold.ttf")
        private val SERIF_REGULAR = listOf("NotoSerif-Regular.ttf", "Tinos-Regular.ttf", "DroidSerif-Regular.ttf")
        private val SERIF_BOLD = listOf("NotoSerif-Bold.ttf", "Tinos-Bold.ttf", "DroidSerif-Bold.ttf")
        private val MONO_REGULAR = listOf("RobotoMono-Regular.ttf", "DroidSansMono.ttf", "CutiveMono.ttf")
        private val MONO_BOLD = listOf("RobotoMono-Bold.ttf")
        private val cache = ConcurrentHashMap<StoryFont, StoryTypefaces>()
    }
}
