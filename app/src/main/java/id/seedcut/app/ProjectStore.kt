package id.seedcut.app

import android.content.Context
import java.io.File

/**
 * Seluruh isi proyek editor yang harus selamat dari aplikasi ditutup.
 * Laporan Seed 14 Des 21:45 WIB: keluar lalu masuk lagi proyek hilang —
 * sebelumnya semua state hanya di memori (remember), tidak pernah
 * ditulis ke penyimpanan.
 */
data class ProjectData(
    val clips: List<Clip> = emptyList(),
    val subtitles: List<Subtitle> = emptyList(),
    val musicUri: String? = null,
    val musicName: String = "",
    val musicVolume: Float = 0.5f,
    val text: String = "",
    val textSize: Float = 28f,
    val textPos: Int = 2,
    val textColorIdx: Int = 0,
    val exportHeight: Int = 1080,
    val canvasRatio: Float = 0f,
    val playheadMs: Long = 0
)

/**
 * Codec proyek murni (tanpa Android, teruji unit): satu baris per item,
 * nilai di-percent-encode UTF-8 supaya nama file/teks berisi |, =, atau
 * baris baru tidak merusak format. Baris rusak dilewati, bukan crash —
 * proyek terakhir yang bagus tidak boleh hilang gara-gara satu baris.
 */
object ProjectCodec {
    private const val HEADER = "SEEDCUT-PROJECT-1"

    fun encode(p: ProjectData): String = buildString {
        appendLine(HEADER)
        appendLine("musicUri=${enc(p.musicUri.orEmpty())}")
        appendLine("musicName=${enc(p.musicName)}")
        appendLine("musicVolume=${p.musicVolume}")
        appendLine("text=${enc(p.text)}")
        appendLine("textSize=${p.textSize}")
        appendLine("textPos=${p.textPos}")
        appendLine("textColorIdx=${p.textColorIdx}")
        appendLine("exportHeight=${p.exportHeight}")
        appendLine("canvasRatio=${p.canvasRatio}")
        appendLine("playheadMs=${p.playheadMs}")
        p.clips.forEach { c ->
            appendLine("clip=" + listOf(
                enc(c.uri), enc(c.name), if (c.isImage) "1" else "0",
                c.sourceDurationMs.toString(), c.trimStartMs.toString(),
                c.trimEndMs.toString(), c.speed.toString(), c.filter.name,
                if (c.fadeIn) "1" else "0", if (c.fadeOut) "1" else "0",
                c.volume.toString()
            ).joinToString("|"))
        }
        p.subtitles.forEach { s ->
            appendLine("sub=${s.id}|${enc(s.text)}|${s.startMs}|${s.endMs}|${s.highlightWord}")
        }
    }

    fun decode(text: String): ProjectData? {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != HEADER) return null
        var p = ProjectData()
        val clips = mutableListOf<Clip>()
        val subs = mutableListOf<Subtitle>()
        for (line in lines.drop(1)) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq)
            val value = line.substring(eq + 1)
            try {
                when (key) {
                    "musicUri" -> p = p.copy(musicUri = dec(value).ifBlank { null })
                    "musicName" -> p = p.copy(musicName = dec(value))
                    "musicVolume" -> p = p.copy(
                        musicVolume = Timeline.clampVolume(value.toFloat()))
                    "text" -> p = p.copy(text = dec(value))
                    "textSize" -> p = p.copy(textSize = value.toFloat().coerceIn(10f, 72f))
                    "textPos" -> p = p.copy(textPos = value.toInt().coerceIn(0, 2))
                    "textColorIdx" -> p = p.copy(textColorIdx = value.toInt().coerceIn(0, 3))
                    "exportHeight" -> p = p.copy(exportHeight = ExportPlan.safeHeight(value.toInt()))
                    "canvasRatio" -> p = p.copy(canvasRatio = value.toFloat().coerceIn(0f, 4f))
                    "playheadMs" -> p = p.copy(playheadMs = value.toLong().coerceAtLeast(0))
                    "clip" -> decodeClip(value)?.let { clips += it }
                    "sub" -> decodeSubtitle(value)?.let { subs += it }
                }
            } catch (e: Exception) { /* satu baris rusak tidak membunuh proyek */ }
        }
        return p.copy(clips = clips, subtitles = subs.sortedBy { it.startMs })
    }

    private fun decodeClip(value: String): Clip? {
        val f = value.split("|")
        if (f.size != 11) return null
        val uri = dec(f[0])
        val source = f[3].toLong()
        if (uri.isBlank() || source <= 0) return null
        return Clip(
            uri = uri,
            name = dec(f[1]).ifBlank { "klip" },
            isImage = f[2] == "1",
            sourceDurationMs = source,
            trimStartMs = f[4].toLong().coerceIn(0, source),
            trimEndMs = f[5].toLong().coerceIn(0, source),
            speed = Timeline.clampSpeed(f[6].toFloat()),
            filter = FilterPreset.entries.firstOrNull { it.name == f[7] }
                ?: FilterPreset.NORMAL,
            fadeIn = f[8] == "1",
            fadeOut = f[9] == "1",
            volume = Timeline.clampVolume(f[10].toFloat())
        )
    }

    private fun decodeSubtitle(value: String): Subtitle? {
        val f = value.split("|")
        // 4 field = format lama (sebelum karaoke 2.7), tetap terbaca.
        if (f.size != 4 && f.size != 5) return null
        val start = f[2].toLong().coerceAtLeast(0)
        val end = f[3].toLong()
        if (end <= start) return null
        val highlight = if (f.size == 5) f[4].toInt().coerceAtLeast(-1) else -1
        return Subtitle(f[0].toLong(), dec(f[1]), start, end, highlight)
    }

    private fun enc(s: String): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '.' || ch == '_' || ch == '-') append(ch)
            else append('%').append("%02X".format(c))
        }
    }

    private fun dec(s: String): String {
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) { bytes += hex.toByte(); i += 3; continue }
            }
            bytes += s[i].code.toByte(); i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}

/** Simpan/buka proyek di filesDir. Tulis atomik: .tmp lalu rename. */
object ProjectStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "proyek-terakhir.txt")

    fun load(ctx: Context): ProjectData = try {
        val f = file(ctx)
        if (f.exists()) ProjectCodec.decode(f.readText()) ?: ProjectData()
        else ProjectData()
    } catch (e: Exception) { ProjectData() }

    fun save(ctx: Context, project: ProjectData) {
        try {
            val tmp = File(ctx.filesDir, "proyek-terakhir.txt.tmp")
            tmp.writeText(ProjectCodec.encode(project))
            if (!tmp.renameTo(file(ctx))) {
                file(ctx).writeText(ProjectCodec.encode(project))
                tmp.delete()
            }
        } catch (e: Exception) { /* gagal simpan tidak boleh bikin crash */ }
    }
}
