package com.metrolist.android.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min

/**
 * Renders the album/song poster shared to an Instagram story: a full-bleed gradient
 * (or blurred-art) [background] plus a centered card [sticker] with cover art, title,
 * artist and a QR code linking back to the track.
 *
 * Ported from the v13 fork; art loading and blurring are self-contained here.
 */
object StoryPoster {
    const val BACKGROUND_WIDTH = 1440
    const val BACKGROUND_HEIGHT = 2560
    const val STICKER_WIDTH_FRACTION = 0.78f

    private const val STICKER_DESIGN_WIDTH = 640.0f
    private const val PALETTE_SIZE = 6
    private const val STOP_COUNT = 3

    val STICKER_WIDTH = 1123

    data class Assets(
        val background: Bitmap,
        val sticker: Bitmap,
        val gradientColors: List<Int>,
        val palette: List<Int>,
    )

    suspend fun render(
        context: Context,
        coverArtUrl: String?,
        title: String,
        artist: String,
        linkUrl: String,
        style: StoryBackgroundStyle = StoryBackgroundStyle.GRADIENT,
        font: StoryFont = StoryFont.SANS,
    ): Assets =
        withContext(Dispatchers.Default) {
            val coverArt = loadCoverArt(coverArtUrl)
            val palette = artworkPalette(coverArt)
            val gradient = gradientStops(palette)
            Assets(
                background = renderBackground(coverArt, gradient, style),
                sticker = renderSticker(context, coverArt, title, artist, linkUrl, font),
                gradientColors = gradient,
                palette = palette,
            )
        }

    /** Composites the [Assets] into a single full-size poster bitmap. */
    suspend fun flatten(assets: Assets): Bitmap =
        withContext(Dispatchers.Default) {
            val bitmap = Bitmap.createBitmap(BACKGROUND_WIDTH, BACKGROUND_HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint =
                Paint().apply {
                    isAntiAlias = true
                    isFilterBitmap = true
                }
            canvas.drawBitmap(
                assets.background,
                Rect(0, 0, assets.background.width, assets.background.height),
                RectF(0f, 0f, BACKGROUND_WIDTH.toFloat(), BACKGROUND_HEIGHT.toFloat()),
                paint,
            )
            val stickerWidth = STICKER_WIDTH_FRACTION * BACKGROUND_WIDTH
            val stickerHeight = assets.sticker.height * (stickerWidth / assets.sticker.width)
            val left = (BACKGROUND_WIDTH - stickerWidth) / 2f
            val top = (BACKGROUND_HEIGHT - stickerHeight) / 2f
            canvas.drawBitmap(
                assets.sticker,
                Rect(0, 0, assets.sticker.width, assets.sticker.height),
                RectF(left, top, left + stickerWidth, top + stickerHeight),
                paint,
            )
            bitmap
        }

    private suspend fun loadCoverArt(url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.inputStream.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
        }
    }

    // --- palette / color helpers -------------------------------------------------

    private fun artworkPalette(coverArt: Bitmap?): List<Int> {
        if (coverArt == null) return emptyList()
        return try {
            val scaled = Bitmap.createScaledBitmap(coverArt, 64, 64, true)
            val buckets = mutableMapOf<Int, MutableList<Int>>()
            for (y in 0 until scaled.height step 4) {
                for (x in 0 until scaled.width step 4) {
                    val color = scaled.getPixel(x, y)
                    val hsl = FloatArray(3)
                    ColorUtils.colorToHSL(color, hsl)
                    if (hsl[1] < 0.15f) continue
                    buckets.getOrPut((hsl[0] / 30f).toInt()) { mutableListOf() }.add(color)
                }
            }
            scaled.recycle()
            buckets.entries
                .sortedByDescending { it.value.size }
                .take(PALETTE_SIZE)
                .map { storyTone(averageColor(it.value)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun averageColor(colors: List<Int>): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        colors.forEach {
            r += android.graphics.Color.red(it)
            g += android.graphics.Color.green(it)
            b += android.graphics.Color.blue(it)
        }
        val n = colors.size.coerceAtLeast(1)
        return android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private fun gradientStops(palette: List<Int>): List<Int> {
        val base = palette.take(STOP_COUNT)
        val stops =
            when (base.size) {
                0 -> List(STOP_COUNT) { 0xFF212121.toInt() }
                1 -> listOf(0.46f, 0.3f, 0.16f).map { adjustLightness(base[0], it) }
                2 -> listOf(base[0], blend(base[0], base[1]), base[1])
                else -> base.take(STOP_COUNT)
            }
        return stops.sortedByDescending { lightnessOf(it) }
    }

    private fun lightnessOf(color: Int): Float {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        return hsl[2]
    }

    private fun storyTone(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = min(hsl[1], 0.75f)
        hsl[2] = hsl[2].coerceIn(0.18f, 0.52f)
        return ColorUtils.HSLToColor(hsl)
    }

    private fun adjustLightness(
        color: Int,
        lightness: Float,
    ): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = min(hsl[1], 0.7f)
        hsl[2] = lightness
        return ColorUtils.HSLToColor(hsl)
    }

    private fun blend(
        first: Int,
        second: Int,
    ): Int = ColorUtils.blendARGB(first, second, 0.5f)

    // --- drawing -----------------------------------------------------------------

    private fun renderBackground(
        coverArt: Bitmap?,
        colors: List<Int>,
        style: StoryBackgroundStyle,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(BACKGROUND_WIDTH, BACKGROUND_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val rect = RectF(0f, 0f, BACKGROUND_WIDTH.toFloat(), BACKGROUND_HEIGHT.toFloat())
        val paint = Paint().apply { isAntiAlias = true }
        val intColors = colors.toIntArray()
        val positions = FloatArray(colors.size) { i -> i / (colors.size - 1.0f) }
        paint.shader =
            LinearGradient(
                0f,
                0f,
                0f,
                BACKGROUND_HEIGHT.toFloat(),
                intColors,
                positions,
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(rect, paint)
        if (style == StoryBackgroundStyle.BLURRED_ART && coverArt != null) {
            drawBlurredCover(canvas, coverArt, BACKGROUND_WIDTH.toFloat(), BACKGROUND_HEIGHT.toFloat())
        }
        return bitmap
    }

    private fun drawBlurredCover(
        canvas: Canvas,
        coverArt: Bitmap,
        width: Float,
        height: Float,
    ) {
        try {
            val small =
                Bitmap.createScaledBitmap(
                    coverArt,
                    max(1, coverArt.width / 16),
                    max(1, coverArt.height / 16),
                    true,
                )
            val blurred = boxBlur(small, 2)
            val paint =
                Paint().apply {
                    isAntiAlias = true
                    isFilterBitmap = true
                    alpha = 210
                }
            val scale = max(width / blurred.width, height / blurred.height)
            val scaledW = blurred.width * scale
            val scaledH = blurred.height * scale
            val left = (width - scaledW) / 2f
            val top = (height - scaledH) / 2f
            canvas.drawBitmap(
                blurred,
                Rect(0, 0, blurred.width, blurred.height),
                RectF(left, top, left + scaledW, top + scaledH),
                paint,
            )
            canvas.drawRect(RectF(0f, 0f, width, height), Paint().apply { color = 0x59000000 })
        } catch (e: Exception) {
        }
    }

    private fun boxBlur(
        source: Bitmap,
        radius: Int,
    ): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val out = IntArray(pixels.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0L
                var g = 0L
                var b = 0L
                var count = 0
                for (dy in -radius..radius) {
                    val yy = (y + dy).coerceIn(0, height - 1)
                    for (dx in -radius..radius) {
                        val xx = (x + dx).coerceIn(0, width - 1)
                        val c = pixels[yy * width + xx]
                        r += android.graphics.Color.red(c)
                        g += android.graphics.Color.green(c)
                        b += android.graphics.Color.blue(c)
                        count++
                    }
                }
                out[y * width + x] =
                    android.graphics.Color.rgb((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
            }
        }
        source.recycle()
        return Bitmap.createBitmap(out, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun renderSticker(
        context: Context,
        coverArt: Bitmap?,
        title: String,
        artist: String,
        linkUrl: String,
        font: StoryFont,
    ): Bitmap {
        val width = STICKER_WIDTH
        val scale = width / STICKER_DESIGN_WIDTH
        val pad = scale * 44.0f
        val coverSize = width - pad * 2.0f
        val corner = scale * 40.0f

        val faces = font.resolve()
        val titlePaint =
            TextPaint().apply {
                isAntiAlias = true
                color = -0x1 // white
                textSize = scale * 46.0f
                typeface = faces.bold
                isFakeBoldText = faces.syntheticBold
            }
        val artistPaint =
            TextPaint().apply {
                isAntiAlias = true
                color = -0x4c000001 // white @ ~0.76 alpha
                textSize = scale * 34.0f
                typeface = faces.regular
            }
        val appNamePaint =
            TextPaint().apply {
                isAntiAlias = true
                color = -0x75000001 // white @ ~0.54 alpha
                textSize = 28.0f * scale
                typeface = faces.bold
                isFakeBoldText = faces.syntheticBold
            }

        val qrSize = 148.0f * scale
        val qrPad = scale * 8.0f
        val gapAfterCover = scale * 62.0f
        val gapAfterTitle = scale * 46.0f
        val gapAfterArtist = scale * 34.0f
        val coverRadius = 16.0f * scale
        val appMarkLeft = 46.0f * scale

        val height = (pad + coverSize + gapAfterCover + gapAfterTitle + gapAfterArtist + qrSize + pad).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // card background
        canvas.drawRoundRect(
            RectF(0f, 0f, width.toFloat(), height.toFloat()),
            corner,
            corner,
            Paint().apply {
                isAntiAlias = true
                color = -0x0de1e1e6
            },
        )

        // cover art
        val coverRect = RectF(pad, pad, pad + coverSize, pad + coverSize)
        if (coverArt != null) {
            drawRoundedBitmap(canvas, coverArt, coverRect, coverRadius)
        } else {
            canvas.drawRoundRect(
                coverRect,
                coverRadius,
                coverRadius,
                Paint().apply {
                    isAntiAlias = true
                    color = -0x00d1d1d2
                },
            )
        }

        val textWidth = width - pad * 2.0f
        var baseline = pad + coverSize + gapAfterCover
        canvas.drawText(
            TextUtils.ellipsize(title, titlePaint, textWidth, TextUtils.TruncateAt.END).toString(),
            pad,
            baseline,
            titlePaint,
        )
        baseline += gapAfterTitle
        canvas.drawText(
            TextUtils.ellipsize(artist, artistPaint, textWidth, TextUtils.TruncateAt.END).toString(),
            pad,
            baseline,
            artistPaint,
        )
        baseline += gapAfterArtist

        val qrLeft = (width - pad) - qrSize
        val qr = QrEncoder.encode(linkUrl, qrSize.toInt(), -0x1000000, -0x1)
        if (qr != null) {
            canvas.drawRoundRect(
                RectF(qrLeft - qrPad, baseline - qrPad, qrLeft + qrSize + qrPad, baseline + qrSize + qrPad),
                scale * 12.0f,
                12.0f * scale,
                Paint().apply {
                    isAntiAlias = true
                    color = -0x1
                },
            )
            canvas.drawBitmap(qr, qrLeft, baseline, Paint().apply { isFilterBitmap = false })
        }

        drawAppMark(context, canvas, pad, baseline + qrSize / 2.0f, scale * 34.0f)
        val appNameLeft = pad + appMarkLeft
        val appName = context.applicationInfo.loadLabel(context.packageManager).toString()
        canvas.drawText(
            TextUtils.ellipsize(
                appName,
                appNamePaint,
                (((qrLeft - qrPad) - (pad / 2.0f)) - appNameLeft).coerceAtLeast(0.0f),
                TextUtils.TruncateAt.END,
            ).toString(),
            appNameLeft,
            baseline + qrSize / 2.0f + 10.0f * scale,
            appNamePaint,
        )

        return bitmap
    }

    private fun drawAppMark(
        context: Context,
        canvas: Canvas,
        left: Float,
        centerY: Float,
        size: Float,
    ) {
        try {
            val icon = context.packageManager.getApplicationIcon(context.packageName)
            val bitmap = icon.toBitmap(size.toInt(), size.toInt())
            val dest = RectF(left, centerY - size / 2.0f, left + size, centerY + size / 2.0f)
            val paint =
                Paint().apply {
                    isAntiAlias = true
                    isFilterBitmap = true
                }
            canvas.drawBitmap(bitmap, null, dest, paint)
        } catch (e: Exception) {
        }
    }

    private fun drawRoundedBitmap(
        canvas: Canvas,
        source: Bitmap,
        dest: RectF,
        radius: Float,
    ) {
        val outer = canvas.save()
        try {
            val path = Path().apply { addRoundRect(dest, radius, radius, Path.Direction.CW) }
            canvas.clipPath(path)
            val scale = max(dest.width() / source.width, dest.height() / source.height)
            val scaledW = source.width * scale
            val scaledH = source.height * scale
            val left = dest.centerX() - scaledW / 2.0f
            val top = dest.centerY() - scaledH / 2.0f
            val inner = canvas.save()
            canvas.translate(left, top)
            try {
                canvas.drawBitmap(
                    source,
                    Rect(0, 0, source.width, source.height),
                    RectF(0f, 0f, scaledW, scaledH),
                    Paint().apply {
                        isAntiAlias = true
                        isFilterBitmap = true
                    },
                )
            } finally {
                canvas.restoreToCount(inner)
            }
        } finally {
            canvas.restoreToCount(outer)
        }
    }
}
