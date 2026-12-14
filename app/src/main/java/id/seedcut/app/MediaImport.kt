package id.seedcut.app

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

enum class MediaKind { VIDEO, IMAGE, UNSUPPORTED }

/**
 * Klasifikasi + pesan impor media (murni, tanpa Android, teruji unit).
 *
 * Desain (design-it-twice, 14 Des 2026):
 * A) Probe URI saja dengan banyak strategi — ringan, tapi URI cloud/
 *    penyedia yang tidak bisa seek tetap gagal dan izin bisa kedaluwarsa.
 * B) Salin SEMUA impor ke penyimpanan aplikasi — paling kokoh, tapi
 *    video besar menggandakan storage dan lambat untuk semua file.
 * Dipilih hybrid: probe URI dulu (retriever + extractor), hanya bila
 * gagal file disalin ke filesDir/imports lalu di-probe lagi dari file
 * lokal. Format yang memang tidak didukung mesin (AVI/WMV/dll) ditolak
 * dengan pesan Bahasa Indonesia yang menyebut formatnya — perilaku lama
 * membuang klip diam-diam saat durasi terbaca 0, itulah laporan Seed
 * "kadang ga kebaca pas masukin vidio".
 */
object MediaImportLogic {
    /** Kontainer yang bisa diputar ExoPlayer + diekspor Transformer. */
    val SUPPORTED_VIDEO_EXTS = setOf(
        "mp4", "m4v", "mov", "3gp", "3gpp", "mkv", "webm",
        "ts", "m2ts", "mts", "flv", "mpg", "mpeg", "f4v"
    )
    val SUPPORTED_IMAGE_EXTS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif"
    )
    /** Dikenali sebagai video tapi mesin tidak mendukungnya. */
    val UNSUPPORTED_VIDEO_EXTS = setOf(
        "avi", "wmv", "asf", "rm", "rmvb", "vob", "divx", "ogv", "swf"
    )

    /**
     * Jenis MIME untuk pemilih file. application/octet-stream wajib ikut:
     * banyak penyedia file melabeli .mkv/.ts begitu, dan dengan filter
     * video/* saja file itu tidak muncul/tidak bisa dipilih sama sekali.
     * Validasi sesungguhnya tetap di [kind], jadi file bukan media yang
     * ikut terpilih ditolak dengan pesan jelas.
     */
    val PICKER_TYPES = arrayOf("video/*", "image/*", "application/octet-stream")

    fun extension(name: String): String =
        name.substringAfterLast('.', "").lowercase().trim()

    fun kind(mimeType: String?, name: String): MediaKind {
        val ext = extension(name)
        if (ext in UNSUPPORTED_VIDEO_EXTS) return MediaKind.UNSUPPORTED
        if (ext in SUPPORTED_VIDEO_EXTS) return MediaKind.VIDEO
        if (ext in SUPPORTED_IMAGE_EXTS) return MediaKind.IMAGE
        val mime = mimeType?.lowercase().orEmpty()
        return when {
            mime.startsWith("video/") -> MediaKind.VIDEO
            mime.startsWith("image/") -> MediaKind.IMAGE
            else -> MediaKind.UNSUPPORTED
        }
    }

    /** Pesan gagal yang jujur: nama file + format + jalan keluar. */
    fun failureMessage(name: String, mimeType: String?): String {
        val ext = extension(name)
        val format = when {
            ext.isNotEmpty() -> ext.uppercase()
            !mimeType.isNullOrBlank() -> mimeType
            else -> "tidak dikenal"
        }
        return "Video \"$name\" (format $format) tidak bisa dibaca SeedCut. " +
            "Coba file MP4, MOV, MKV, WebM, atau 3GP."
    }

    fun safeFileName(name: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_', '.')
        return safe.ifEmpty { "klip" }
    }
}

/** Hasil impor satu file: klip siap timeline, atau pesan gagal untuk Seed. */
sealed interface ImportResult {
    data class Ok(val clip: Clip) : ImportResult
    data class Failed(val message: String) : ImportResult
}

object MediaImporter {

    /**
     * Impor satu URI. Panggil dari thread IO — probe dan penyalinan file
     * besar tidak boleh memblokir UI (perilaku lama membaca durasi di
     * main thread, aplikasi terasa macet saat memilih video besar/cloud).
     */
    fun importOne(ctx: Context, uri: Uri): ImportResult {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) { /* izin sementara sesi ini tetap berlaku */ }

        val name = queryName(ctx, uri)
        val mime = try { ctx.contentResolver.getType(uri) } catch (e: Exception) { null }
        return when (MediaImportLogic.kind(mime, name)) {
            MediaKind.UNSUPPORTED ->
                ImportResult.Failed(MediaImportLogic.failureMessage(name, mime))
            MediaKind.IMAGE -> importImage(ctx, uri, name, mime)
            MediaKind.VIDEO -> importVideo(ctx, uri, name, mime)
        }
    }

    private fun importImage(ctx: Context, uri: Uri, name: String, mime: String?): ImportResult {
        // Foto yang tidak bisa di-decode (mis. HEIC di HP tanpa decoder)
        // ditolak terang-terangan, bukan jadi klip hitam di timeline.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        } catch (e: Exception) { /* jatuh ke cek ukuran di bawah */ }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return ImportResult.Failed(
                "Foto \"$name\" tidak bisa dibaca SeedCut. Coba foto JPG atau PNG.")
        }
        return ImportResult.Ok(Clip(uri.toString(), name, true, 3_000L))
    }

    private fun importVideo(ctx: Context, uri: Uri, name: String, mime: String?): ImportResult {
        val direct = probeDurationMs(ctx, uri)
        if (direct > 0) return ImportResult.Ok(Clip(uri.toString(), name, false, direct))

        // Probe URI gagal: sering karena penyedia cloud tidak bisa seek,
        // metadata durasi kosong, atau izin baca terbatas. Salin ke
        // penyimpanan aplikasi dan probe file lokalnya — jalur ini juga
        // membuat pratinjau/ekspor kebal izin URI yang kedaluwarsa.
        val copy = copyToImports(ctx, uri, name)
        if (copy != null) {
            val local = probeDurationMs(copy)
            if (local > 0) {
                return ImportResult.Ok(
                    Clip(Uri.fromFile(copy).toString(), name, false, local))
            }
            copy.delete()
        }
        return ImportResult.Failed(MediaImportLogic.failureMessage(name, mime))
    }

    private fun copyToImports(ctx: Context, uri: Uri, name: String): File? = try {
        val dir = File(ctx.filesDir, "imports").apply { mkdirs() }
        val dest = File(dir, "${System.currentTimeMillis()}-" +
            MediaImportLogic.safeFileName(name))
        val input = ctx.contentResolver.openInputStream(uri) ?: return null
        input.use { ins ->
            dest.outputStream().use { out -> ins.copyTo(out, 64 * 1024) }
        }
        if (dest.length() > 0) dest else { dest.delete(); null }
    } catch (e: Exception) { null }

    /** Durasi dari URI: retriever dulu, extractor sebagai cadangan. */
    private fun probeDurationMs(ctx: Context, uri: Uri): Long {
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(pfd.fileDescriptor)
                    val d = r.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    if (d > 0) return d
                } finally { r.release() }
            }
        } catch (e: Exception) { /* lanjut ke extractor */ }
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                return extractorDurationMs { it.setDataSource(pfd.fileDescriptor) }
            }
        } catch (e: Exception) { /* tidak terbaca */ }
        return 0
    }

    private fun probeDurationMs(file: File): Long {
        try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.absolutePath)
                val d = r.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                if (d > 0) return d
            } finally { r.release() }
        } catch (e: Exception) { /* lanjut ke extractor */ }
        return try {
            extractorDurationMs { it.setDataSource(file.absolutePath) }
        } catch (e: Exception) { 0 }
    }

    private inline fun extractorDurationMs(setup: (MediaExtractor) -> Unit): Long {
        val ex = MediaExtractor()
        try {
            setup(ex)
            var best = 0L
            for (i in 0 until ex.trackCount) {
                val format = ex.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    val us = format.getLong(MediaFormat.KEY_DURATION)
                    if (us > 0) best = maxOf(best, us / 1000)
                }
            }
            return best
        } finally { ex.release() }
    }

    private fun queryName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) {
                    c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        } catch (e: Exception) { /* jatuh ke segmen terakhir URI */ }
        return uri.lastPathSegment ?: "klip"
    }
}
