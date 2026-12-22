package com.ajayrajesh.musify.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.ajayrajesh.musify.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object LyricCardExporter {

    suspend fun shareLyricCard(
        context: Context,
        song: Song,
        selectedLines: List<String>,
        accentColorInt: Int
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val width = 1080
            val height = 1920
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val outFile = try {
                val canvas = Canvas(bitmap)

            val darkAccent = blendColor(accentColorInt, 0xFF0A0812.toInt(), 0.58f)
            val deepBottom = 0xFF07060C.toInt()
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(accentColorInt, darkAccent, deepBottom),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

            // Glass card container
            val cardRect = RectF(84f, 260f, width - 84f, height - 260f)
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xCC110F1D.toInt()
            }
            canvas.drawRoundRect(cardRect, 56f, 56f, cardPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = 0x33FFFFFF
            }
            canvas.drawRoundRect(cardRect, 56f, 56f, borderPaint)

            // Load cover art thumbnail
            val cover = loadBitmap(context, song.thumbnailUrl)
            val artRect = RectF(144f, 330f, 284f, 470f)
            if (cover != null) {
                val scaled = Bitmap.createScaledBitmap(cover, 140, 140, true)
                val save = canvas.save()
                val clipPath = android.graphics.Path().apply {
                    addRoundRect(artRect, 24f, 24f, android.graphics.Path.Direction.CW)
                }
                canvas.clipPath(clipPath)
                canvas.drawBitmap(scaled, artRect.left, artRect.top, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restoreToCount(save)
                if (scaled !== cover) scaled.recycle()
            } else {
                val phPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColorInt }
                canvas.drawRoundRect(artRect, 24f, 24f, phPaint)
            }

            // Title & artist beside artwork
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 44f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xB8FFFFFF.toInt()
                textSize = 32f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            canvas.drawText(song.title.take(26), 312f, 392f, titlePaint)
            canvas.drawText(song.artist.take(32), 312f, 444f, artistPaint)

            // Selected lyric lines
            val lyricsBody = selectedLines.take(5).joinToString("\n\n").ifBlank { song.title }
            val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 58f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val textWidth = (width - 288).coerceAtLeast(300)
            val layout = StaticLayout.Builder.obtain(lyricsBody, 0, lyricsBody.length, lyricPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(16f, 1.0f)
                .build()

            canvas.save()
            val yStart = (560f + ((height - 960f - layout.height).coerceAtLeast(0f) / 2f)).coerceAtMost(780f)
            canvas.translate(144f, yStart)
            layout.draw(canvas)
            canvas.restore()

            // Footer badge
                        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFA855F7.toInt()
                textSize = 30f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.08f
            }
            canvas.drawText("MUSIFY  •  24-BIT HI-RES AUDIO", 144f, height - 320f, badgePaint)

                val outDir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
                val target = File(outDir, "musify_lyric_${System.currentTimeMillis()}.png")
                FileOutputStream(target).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 96, fos)
                }
                target
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "${song.title} — ${song.artist} (Musify)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share Lyric Card").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun loadBitmap(context: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        return runCatching {
            val req = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .size(256)
                .build()
            val res = context.imageLoader.execute(req)
            ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        }.getOrNull()
    }

    private fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (android.graphics.Color.red(c1) * inv + android.graphics.Color.red(c2) * ratio).toInt()
        val g = (android.graphics.Color.green(c1) * inv + android.graphics.Color.green(c2) * ratio).toInt()
        val b = (android.graphics.Color.blue(c1) * inv + android.graphics.Color.blue(c2) * ratio).toInt()
        return android.graphics.Color.rgb(r, g, b)
    }
}
