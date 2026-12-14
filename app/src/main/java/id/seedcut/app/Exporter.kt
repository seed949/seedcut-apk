package id.seedcut.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment

import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class TextSpec(val text: String, val sizeSp: Float, val color: Int, val position: Int) // 0 atas 1 tengah 2 bawah

/** Gain volume PCM16. Format lain diteruskan apa adanya (processor tidak aktif). */
@UnstableApi
class GainAudioProcessor(private val gain: Float) : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val output = replaceOutputBuffer(remaining)
        val input = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val out = output.duplicate().order(ByteOrder.nativeOrder())
        while (input.remaining() >= 2) {
            val sample = (input.short * gain).toInt().coerceIn(-32768, 32767)
            out.putShort(sample.toShort())
        }
        while (input.hasRemaining()) out.put(input.get())
        inputBuffer.position(inputBuffer.limit())
        output.position(remaining)
        output.flip()
    }
}

/** Lapisan hitam penuh; alpha berubah di awal/akhir klip = fade ke/dari hitam. */
@UnstableApi
class FadeOverlay(private val clipMs: Long, private val fadeIn: Boolean, private val fadeOut: Boolean) :
    BitmapOverlay() {
    private val black: Bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(Color.BLACK) }
    private var firstUs = Long.MIN_VALUE

    override fun getBitmap(presentationTimeUs: Long): Bitmap = black

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        if (firstUs == Long.MIN_VALUE || presentationTimeUs < firstUs) firstUs = presentationTimeUs
        val localMs = (presentationTimeUs - firstUs) / 1000
        val alpha = Timeline.fadeAlpha(localMs, clipMs, fadeIn, fadeOut)
        return OverlaySettings.Builder().setAlphaScale(alpha).build()
    }
}

/** Subtitle berwaktu untuk satu klip; jendela lokal dalam ms efektif. */
@UnstableApi
class SubtitleOverlay(private val windows: List<Triple<Long, Long, Bitmap>>) : BitmapOverlay() {
    private val empty: Bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    private var firstUs = Long.MIN_VALUE

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (firstUs == Long.MIN_VALUE || presentationTimeUs < firstUs) firstUs = presentationTimeUs
        val localMs = (presentationTimeUs - firstUs) / 1000
        return windows.firstOrNull { localMs >= it.first && localMs < it.second }?.third ?: empty
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
        OverlaySettings.Builder().build()
}

@UnstableApi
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

    /**
     * Bitmap subtitle karaoke: frasa utuh di bawah, kata aktif kuning,
     * sisanya putih, outline hitam tebal (gaya subtitle Seed, terbaca
     * tanpa suara). Font menyusut sendiri dan frasa dibungkus maks
     * 2 baris supaya tidak pernah keluar layar. highlightWord -1 =
     * subtitle biasa, semua putih.
     */
    fun subtitleBitmap(text: String, highlightWord: Int,
                       width: Int = 720, height: Int = 1280): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val words = text.split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return bmp
        val maxWidth = width - 48f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        // Kecilkan font sampai frasa muat maks 2 baris.
        var textSize = 26f * 2.2f
        var lines: List<List<Int>> = emptyList()
        while (textSize >= 24f) {
            paint.textSize = textSize
            val space = paint.measureText(" ")
            lines = mutableListOf<MutableList<Int>>().apply {
                var line = mutableListOf<Int>()
                var lineWidth = 0f
                words.forEachIndexed { i, w ->
                    val ww = paint.measureText(w)
                    val add = if (line.isEmpty()) ww else space + ww
                    if (line.isNotEmpty() && lineWidth + add > maxWidth) {
                        add(line); line = mutableListOf(); lineWidth = 0f
                    }
                    line += i
                    lineWidth += if (line.size == 1) ww else space + ww
                }
                if (line.isNotEmpty()) add(line)
            }
            if (lines.size <= 2) break
            textSize -= 4f
        }
        paint.textSize = textSize
        val space = paint.measureText(" ")
        val lineHeight = textSize * 1.25f
        var y = height * 0.88f - (lines.size - 1) * lineHeight
        for (line in lines) {
            val lineWidth = line.sumOf { paint.measureText(words[it]).toDouble() }.toFloat() +
                space * (line.size - 1)
            var x = (width - lineWidth) / 2f
            for (i in line) {
                // Outline hitam dulu, isi warna di atasnya.
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = textSize / 6f
                paint.color = Color.BLACK
                canvas.drawText(words[i], x, y, paint)
                paint.style = Paint.Style.FILL
                paint.color = if (i == highlightWord) Color.YELLOW else Color.WHITE
                canvas.drawText(words[i], x, y, paint)
                x += paint.measureText(words[i]) + space
            }
            y += lineHeight
        }
        return bmp
    }

    /** Efek warna preset; dipakai sama di preview ExoPlayer dan ekspor. */
    fun filterEffects(preset: FilterPreset): List<Effect> {
        if (preset == FilterPreset.NORMAL) return emptyList()
        val p = preset.params
        val effects = mutableListOf<Effect>()
        if (p.red != 1f || p.green != 1f || p.blue != 1f) {
            effects += RgbAdjustment.Builder()
                .setRedScale(p.red).setGreenScale(p.green).setBlueScale(p.blue).build()
        }
        if (p.saturation != 0f || p.lightness != 0f) {
            effects += HslAdjustment.Builder()
                .adjustSaturation(p.saturation).adjustLightness(p.lightness).build()
        }
        if (p.contrast != 0f) effects += Contrast(p.contrast)
        return effects
    }

    /**
     * Ekspor tidak boleh membuat aplikasi keluar. Akar crash 2.5:
     * getProgress() dipanggil dari Thread latar padahal Transformer
     * hanya boleh diakses dari satu thread aplikasi (main) — exception
     * tidak tertangkap membunuh proses. Sekarang: semua akses
     * Transformer di main thread, salin hasil di latar, semua
     * kegagalan dilaporkan lewat [onDone] sebagai pesan sederhana.
     * Gagal di resolusi tinggi dicoba ulang sekali di 720P.
     */
    fun export(
        context: Context, clips: List<Clip>, musicUri: String?, musicVolume: Float,
        text: TextSpec?, subtitles: List<Subtitle>,
        height: Int, canvasRatio: Float = 0f,
        onProgress: (Int) -> Unit, onDone: (String?, String?) -> Unit
    ) {
        val safeClips = ExportPlan.sanitize(clips)
        if (safeClips.isEmpty()) {
            onDone(null, "Tidak ada klip yang bisa diekspor. Tambah video dulu.")
            return
        }
        exportAttempt(context, safeClips, musicUri, musicVolume, text, subtitles,
            ExportPlan.safeHeight(height), canvasRatio, retry720 = true,
            onProgress, onDone)
    }

    private fun exportAttempt(
        context: Context, clips: List<Clip>, musicUri: String?, musicVolume: Float,
        text: TextSpec?, subtitles: List<Subtitle>,
        height: Int, canvasRatio: Float, retry720: Boolean,
        onProgress: (Int) -> Unit, onDone: (String?, String?) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun fail(message: String) {
            if (finished) return
            if (retry720 && height > 720) {
                finished = true // hentikan polling percobaan ini
                // Encoder HP sering menolak 1080P/4K untuk sumber tertentu;
                // turun ke 720P sekali sebelum menyerah.
                onProgress(0)
                exportAttempt(context, clips, musicUri, musicVolume, text,
                    subtitles, 720, canvasRatio, retry720 = false,
                    onProgress, onDone)
            } else {
                finished = true
                onDone(null, message)
            }
        }
        try {
            val offsets = Timeline.startOffsetsMs(clips)
            val subtitleBitmaps = mutableMapOf<String, Bitmap>()
            val items = clips.mapIndexed { index, clip ->
                val mediaItem = MediaItem.Builder().setUri(Uri.parse(clip.uri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs).build()
                    ).build()

                val audioProcessors = mutableListOf<AudioProcessor>()
                val videoEffects = mutableListOf<Effect>()

                if (!clip.isImage && clip.speed != 1f) {
                    val speed = clip.speed
                    val provider = object : SpeedProvider {
                        override fun getSpeed(timeUs: Long): Float = speed
                        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                    }
                    val pair = Effects.createExperimentalSpeedChangingEffect(provider)
                    audioProcessors += pair.first
                    videoEffects += pair.second
                }
                if (!clip.isImage && clip.volume != 1f) {
                    audioProcessors += GainAudioProcessor(Timeline.clampVolume(clip.volume))
                }

                videoEffects += filterEffects(clip.filter)
                videoEffects += if (canvasRatio > 0f)
                    Presentation.createForWidthAndHeight(
                        ExportPlan.canvasWidth(height, canvasRatio), height,
                        Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                else Presentation.createForHeight(height)

                val overlays = mutableListOf<BitmapOverlay>()
                if (text != null && text.text.isNotBlank()) {
                    overlays += BitmapOverlay.createStaticBitmapOverlay(textBitmap(text))
                }
                val clipStart = offsets[index]
                val clipEnd = clipStart + clip.effectiveMs
                val windows = subtitles.mapNotNull { sub ->
                    Timeline.subtitleLocal(sub, clipStart, clipEnd)?.let { (s, e) ->
                        // Kunci cache wajib ikut kata aktif: frasa karaoke
                        // yang sama tampil beda tiap kata yang kuning.
                        Triple(s, e, subtitleBitmaps.getOrPut(
                            "${sub.text}#${sub.highlightWord}") {
                            subtitleBitmap(sub.text, sub.highlightWord)
                        })
                    }
                }
                if (windows.isNotEmpty()) overlays += SubtitleOverlay(windows)
                if (overlays.isNotEmpty()) videoEffects += OverlayEffect(
                        ImmutableList.builder<androidx.media3.effect.TextureOverlay>().addAll(overlays).build())
                if (clip.fadeIn || clip.fadeOut) {
                    videoEffects += OverlayEffect(
                        ImmutableList.of(FadeOverlay(clip.effectiveMs, clip.fadeIn, clip.fadeOut))
                    )
                }

                EditedMediaItem.Builder(mediaItem)
                    .setEffects(Effects(audioProcessors, videoEffects))
                    .apply { if (clip.isImage) setDurationUs(clip.effectiveMs * 1000) }
                    .build()
            }
            val sequences = mutableListOf(EditedMediaItemSequence(items))
            if (!musicUri.isNullOrBlank()) {
                val musicEffects = if (musicVolume != 1f) {
                    Effects(listOf(GainAudioProcessor(Timeline.clampVolume(musicVolume))), emptyList())
                } else Effects.EMPTY
                val music = EditedMediaItem.Builder(MediaItem.fromUri(Uri.parse(musicUri)))
                    .setEffects(musicEffects).build()
                sequences += EditedMediaItemSequence(listOf(music), true)
            }
            val composition = Composition.Builder(sequences).build()
            val outFile = File(context.cacheDir,
                "seedcut-export-${System.currentTimeMillis()}.mp4")
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(comp: Composition, result: ExportResult) {
                        if (finished) return
                        finished = true
                        // Salin file besar di latar, kabari UI di main.
                        Thread {
                            val name = saveToDownloads(context, outFile)
                            outFile.delete()
                            main.post {
                                if (name != null) onDone(name, null)
                                else onDone(null,
                                    "Video jadi, tapi gagal disimpan ke Download. " +
                                    "Cek ruang kosong HP lalu ekspor lagi.")
                            }
                        }.start()
                    }
                    override fun onError(comp: Composition, result: ExportResult, e: ExportException) {
                        outFile.delete()
                        fail("Ekspor gagal di ${height}P. Coba 720P, " +
                            "atau hapus musik/filter lalu ekspor lagi.")
                    }
                }).build()
            transformer.start(composition, outFile.absolutePath)
            val holder = ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    try {
                        val state = transformer.getProgress(holder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress.coerceIn(0, 100))
                        }
                    } catch (e: Exception) { /* progres gagal dibaca bukan alasan crash */ }
                    if (!finished) main.postDelayed(this, 400)
                }
            }
            main.postDelayed(poll, 400)
        } catch (e: Exception) {
            fail("Ekspor gagal dimulai. Coba 720P atau klip lain.")
        }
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
