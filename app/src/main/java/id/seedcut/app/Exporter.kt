package id.seedcut.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File

data class TextSpec(val text: String, val sizeSp: Float, val color: Int, val position: Int) // 0 atas 1 tengah 2 bawah

object Exporter {
    fun textBitmap(spec: TextSpec, width: Int = 720, height: Int = 1280): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = spec.color
            textSize = spec.sizeSp * 2.2f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(6f, 0f, 3f, 0xCC000000.toInt())
        }
        val y = when (spec.position) { 0 -> height * 0.12f; 1 -> height * 0.5f; else -> height * 0.88f }
        spec.text.lines().forEachIndexed { i, line ->
            canvas.drawText(line, width / 2f, y + i * paint.textSize * 1.2f, paint)
        }
        return bmp
    }

    fun export(
        context: Context, clips: List<Clip>, musicUri: String?, text: TextSpec?,
        height: Int, onProgress: (Int) -> Unit, onDone: (String?) -> Unit
    ) {
        val effects = mutableListOf<Effect>(Presentation.createForHeight(height))
        if (text != null && text.text.isNotBlank()) {
            effects += OverlayEffect(ImmutableList.of(BitmapOverlay.createStaticBitmapOverlay(textBitmap(text))))
        }
        val items = clips.map { clip ->
            val mediaItem = MediaItem.Builder().setUri(Uri.parse(clip.uri))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs)
                        .setEndPositionMs(clip.trimEndMs).build()
                ).build()
            EditedMediaItem.Builder(mediaItem)
                .setEffects(androidx.media3.transformer.Effects(emptyList(), effects))
                .apply { if (clip.isImage) setDurationUs(clip.durationMs * 1000) }
                .build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence(items))
        if (!musicUri.isNullOrBlank()) {
            val music = EditedMediaItem.Builder(MediaItem.fromUri(Uri.parse(musicUri))).build()
            sequences += EditedMediaItemSequence.Builder(listOf(music)).setIsLooping(true).build()
        }
        val composition = Composition.Builder(sequences).build()
        val outFile = File(context.cacheDir, "seedcut-export.mp4")
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(comp: Composition, result: ExportResult) {
                    onDone(saveToDownloads(context, outFile))
                }
                override fun onError(comp: Composition, result: ExportResult, e: ExportException) {
                    onDone(null)
                }
            }).build()
        transformer.start(composition, outFile.absolutePath)
        val holder = ProgressHolder()
        Thread {
            while (true) {
                val state = transformer.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                if (state == Transformer.PROGRESS_STATE_NOT_STARTED) break
                Thread.sleep(400)
            }
        }.start()
    }

    private fun saveToDownloads(context: Context, file: File): String? {
        val name = "SeedCut-${System.currentTimeMillis()}.mp4"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                name
            } else {
                val dest = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
                file.copyTo(dest, overwrite = true); name
            }
        } catch (e: Exception) { null }
    }
}
