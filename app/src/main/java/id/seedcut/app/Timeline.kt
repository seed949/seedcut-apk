package id.seedcut.app

/** Parameter warna murni; diterjemahkan ke efek Media3 di Exporter/preview. */
data class FilterParams(
    val red: Float = 1f, val green: Float = 1f, val blue: Float = 1f,
    val saturation: Float = 0f, val lightness: Float = 0f, val contrast: Float = 0f
)

enum class FilterPreset(val label: String, val params: FilterParams) {
    NORMAL("Normal", FilterParams()),
    CERAH("Cerah", FilterParams(red = 1.08f, green = 1.08f, blue = 1.08f, lightness = 8f)),
    KONTRAS("Kontras", FilterParams(saturation = 10f, contrast = 0.18f)),
    HANGAT("Hangat", FilterParams(red = 1.14f, green = 1.03f, blue = 0.86f)),
    DINGIN("Dingin", FilterParams(red = 0.87f, green = 1.0f, blue = 1.16f)),
    HITAM_PUTIH("Hitam-Putih", FilterParams(saturation = -100f, contrast = 0.08f)),
    VIVID("Vivid", FilterParams(saturation = 38f, contrast = 0.10f, lightness = 2f))
}

data class Clip(
    val uri: String,
    val name: String,
    val isImage: Boolean,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val filter: FilterPreset = FilterPreset.NORMAL,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
    val volume: Float = 1f
) {
    /** Durasi sumber setelah trim, sebelum kecepatan. */
    val durationMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0)
    /** Durasi tampil di timeline/hasil setelah kecepatan. */
    val effectiveMs: Long get() = (durationMs / speed.coerceAtLeast(0.1f)).toLong().coerceAtLeast(1)
}

/** Teks berwaktu di timeline efektif (setelah kecepatan klip).
 *  [highlightWord] = indeks kata aktif (kuning) di dalam [text] untuk
 *  subtitle karaoke; -1 = subtitle biasa, semua kata putih. */
data class Subtitle(
    val id: Long, val text: String, val startMs: Long, val endMs: Long,
    val highlightWord: Int = -1
)

/**
 * Subtitle karaoke kata-per-kata dari naskah tempel (gaya Seed: frasa
 * tampil utuh di bawah, kata yang sedang dibaca kuning). Murni, teruji.
 * Waktu dibagi sebanding panjang kata dari [startMs] sampai [endMs] —
 * perkiraan dari naskah, bukan dengar suara; titik mulai mengikuti
 * playhead supaya Seed bisa menyelaraskan dengan awal narasi.
 */
object Karaoke {
    const val MAX_WORDS_PER_PHRASE = 4

    fun build(script: String, startMs: Long, endMs: Long, firstId: Long): List<Subtitle> {
        val words = script.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty() || endMs <= startMs) return emptyList()
        val span = endMs - startMs
        if (span < words.size) {
            // Terlalu sempit untuk kata-per-kata: satu subtitle utuh saja.
            return listOf(Subtitle(firstId, words.joinToString(" "), startMs, endMs))
        }
        // Bobot waktu per kata: panjang kata + jeda setelah tanda baca.
        val weights = words.map { w ->
            var weight = w.length.coerceAtLeast(2)
            when (w.last()) {
                '.', '!', '?' -> weight += 4
                ',', ';', ':' -> weight += 2
            }
            weight
        }
        val totalWeight = weights.sum().toLong()
        val bounds = LongArray(words.size + 1)
        var cum = 0L
        for (i in words.indices) {
            bounds[i] = startMs + span * cum / totalWeight
            cum += weights[i]
        }
        bounds[words.size] = endMs
        // Jamin tiap kata punya durasi > 0, batas tetap naik, dan kata
        // terakhir tetap berakhir persis di endMs.
        for (i in 1 until words.size) {
            val latest = endMs - (words.size - i)
            bounds[i] = bounds[i].coerceIn(bounds[i - 1] + 1, latest)
        }

        // Frasa maks 4 kata; akhir kalimat memutus frasa lebih awal.
        val phrases = mutableListOf<IntRange>()
        var phraseStart = 0
        for (i in words.indices) {
            val full = i - phraseStart + 1 >= MAX_WORDS_PER_PHRASE
            val sentenceEnd = words[i].last() in ".!?" && i > phraseStart
            if (full || sentenceEnd || i == words.lastIndex) {
                phrases += phraseStart..i
                phraseStart = i + 1
            }
        }
        val out = mutableListOf<Subtitle>()
        var id = firstId
        for (range in phrases) {
            val phraseText = words.subList(range.first, range.last + 1).joinToString(" ")
            for (i in range) {
                out += Subtitle(id++, phraseText, bounds[i], bounds[i + 1],
                    highlightWord = i - range.first)
            }
        }
        return out
    }
}

/** Riwayat snapshot untuk undo/redo. Murni, tanpa Android. */
class History<T>(initial: T, private val cap: Int = 50) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()
    var current: T = initial
        private set
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun push(next: T) {
        if (next == current) return
        past.addLast(current)
        while (past.size > cap) past.removeFirst()
        current = next
        future.clear()
    }

    fun undo(): T? {
        if (past.isEmpty()) return null
        future.addLast(current)
        current = past.removeLast()
        return current
    }

    fun redo(): T? {
        if (future.isEmpty()) return null
        past.addLast(current)
        current = future.removeLast()
        return current
    }
}

object Timeline {
    const val MIN_CLIP_MS = 500L
    const val FADE_MS = 500L
    val SPEEDS = listOf(0.5f, 1f, 1.5f, 2f)

    fun trim(clip: Clip, startMs: Long, endMs: Long): Clip {
        val s = startMs.coerceIn(0, (clip.sourceDurationMs - MIN_CLIP_MS).coerceAtLeast(0))
        val e = endMs.coerceIn(s + MIN_CLIP_MS, clip.sourceDurationMs)
        return clip.copy(trimStartMs = s, trimEndMs = e)
    }

    fun move(clips: List<Clip>, from: Int, to: Int): List<Clip> {
        if (from !in clips.indices || to !in clips.indices || from == to) return clips
        return clips.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** Potong klip di [sourceMs] (posisi di file sumber). Terlalu dekat tepi = tidak berubah. */
    fun split(clips: List<Clip>, index: Int, sourceMs: Long): List<Clip> {
        val clip = clips.getOrNull(index) ?: return clips
        if (sourceMs - clip.trimStartMs < MIN_CLIP_MS) return clips
        if (clip.trimEndMs - sourceMs < MIN_CLIP_MS) return clips
        val first = clip.copy(trimEndMs = sourceMs)
        val second = clip.copy(trimStartMs = sourceMs)
        return clips.toMutableList().apply { set(index, first); add(index + 1, second) }
    }

    fun duplicate(clips: List<Clip>, index: Int): List<Clip> {
        val clip = clips.getOrNull(index) ?: return clips
        return clips.toMutableList().apply { add(index + 1, clip) }
    }

    fun clampSpeed(speed: Float): Float = speed.coerceIn(SPEEDS.first(), SPEEDS.last())
    fun clampVolume(volume: Float): Float = volume.coerceIn(0f, 1.5f)

    fun totalMs(clips: List<Clip>): Long = clips.sumOf { it.effectiveMs }

    /** Posisi mulai tiap klip di timeline efektif. */
    fun startOffsetsMs(clips: List<Clip>): List<Long> {
        var acc = 0L
        return clips.map { val s = acc; acc += it.effectiveMs; s }
    }

    /**
     * Alpha lapisan hitam fade pada posisi [localMs] di dalam klip berdurasi
     * efektif [clipMs]. 1 = hitam penuh, 0 = bening.
     */
    fun fadeAlpha(localMs: Long, clipMs: Long, fadeIn: Boolean, fadeOut: Boolean): Float {
        var alpha = 0f
        if (fadeIn && localMs < FADE_MS) alpha = maxOf(alpha, 1f - localMs.toFloat() / FADE_MS)
        if (fadeOut && localMs > clipMs - FADE_MS) {
            alpha = maxOf(alpha, (localMs - (clipMs - FADE_MS)).toFloat() / FADE_MS)
        }
        return alpha.coerceIn(0f, 1f)
    }

    fun subtitleAt(subs: List<Subtitle>, globalMs: Long): Subtitle? =
        subs.firstOrNull { globalMs >= it.startMs && globalMs < it.endMs }

    /** Jendela subtitle relatif terhadap klip, atau null bila tidak tumpang tindih. */
    fun subtitleLocal(sub: Subtitle, clipStartMs: Long, clipEndMs: Long): Pair<Long, Long>? {
        val s = maxOf(sub.startMs, clipStartMs)
        val e = minOf(sub.endMs, clipEndMs)
        if (e <= s) return null
        return (s - clipStartMs) to (e - clipStartMs)
    }

    /**
     * Petakan posisi global timeline -> (indeks klip, posisi lokal sumber ms).
     * Tepat di batas klip = awal klip berikutnya (kecuali akhir timeline).
     */
    fun locate(clips: List<Clip>, globalMs: Long): Pair<Int, Long> {
        if (clips.isEmpty()) return 0 to 0L
        val offsets = startOffsetsMs(clips)
        val ms = globalMs.coerceIn(0, totalMs(clips))
        for (i in clips.indices) {
            if (ms < offsets[i] + clips[i].effectiveMs || i == clips.lastIndex) {
                val local = ((ms - offsets[i]) * clips[i].speed).toLong()
                return i to local.coerceIn(0, clips[i].durationMs)
            }
        }
        return clips.lastIndex to clips.last().durationMs
    }

    /** Kunci struktural playlist: berubah hanya bila isi/urutan/trim klip berubah,
     *  BUKAN saat filter/kecepatan/volume/fade diedit (itu tidak perlu prepare ulang). */
    fun playlistKey(clips: List<Clip>): String =
        clips.joinToString("|") { "${it.uri}#${it.trimStartMs}-${it.trimEndMs}#${it.isImage}#${if (it.isImage) it.effectiveMs else 0}" }

    fun format(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}

/**
 * Geometri timeline visual (satuan dp sebagai Float, murni tanpa Android).
 * Lebar klip proporsional durasi efektif, dibatasi min/max supaya klip
 * sangat pendek tetap bisa diketuk dan klip panjang tidak mendominasi.
 */
object TimelineLayout {
    const val DP_PER_SECOND = 22f
    const val MIN_CLIP_DP = 64f
    const val MAX_CLIP_DP = 440f
    const val CLIP_GAP_DP = 3f

    /** [dpPerSecond] = zoom timeline (tombol +/-; CapCut pinch). */
    fun clipWidthDp(effectiveMs: Long, dpPerSecond: Float = DP_PER_SECOND): Float =
        (effectiveMs / 1000f * dpPerSecond)
            .coerceIn(MIN_CLIP_DP, MAX_CLIP_DP * dpPerSecond / DP_PER_SECOND)

    fun widthsDp(clips: List<Clip>, dpPerSecond: Float = DP_PER_SECOND): List<Float> =
        clips.map { clipWidthDp(it.effectiveMs, dpPerSecond) }

    fun totalWidthDp(clips: List<Clip>, dpPerSecond: Float = DP_PER_SECOND): Float {
        val w = widthsDp(clips, dpPerSecond)
        return if (w.isEmpty()) 0f else w.sum() + CLIP_GAP_DP * (w.size - 1)
    }

    /** Posisi x (dp) untuk waktu global; interpolasi linear di dalam klip. */
    fun offsetDpForMs(clips: List<Clip>, globalMs: Long, dpPerSecond: Float = DP_PER_SECOND): Float {
        if (clips.isEmpty()) return 0f
        val offsets = Timeline.startOffsetsMs(clips)
        var x = 0f
        for (i in clips.indices) {
            val w = clipWidthDp(clips[i].effectiveMs, dpPerSecond)
            val start = offsets[i]; val end = start + clips[i].effectiveMs
            if (globalMs < end || i == clips.lastIndex) {
                val frac = if (clips[i].effectiveMs <= 0) 0f
                    else ((globalMs - start).toFloat() / clips[i].effectiveMs).coerceIn(0f, 1f)
                return x + frac * w
            }
            x += w + CLIP_GAP_DP
        }
        return x
    }

    /** Kebalikan offsetDpForMs: waktu global dari posisi x (dp). */
    fun msForOffsetDp(clips: List<Clip>, xDp: Float, dpPerSecond: Float = DP_PER_SECOND): Long {
        if (clips.isEmpty()) return 0
        val offsets = Timeline.startOffsetsMs(clips)
        var x = 0f
        for (i in clips.indices) {
            val w = clipWidthDp(clips[i].effectiveMs, dpPerSecond)
            if (xDp <= x + w || i == clips.lastIndex) {
                val frac = ((xDp - x) / w).coerceIn(0f, 1f)
                return offsets[i] + (frac * clips[i].effectiveMs).toLong()
            }
            x += w + CLIP_GAP_DP
        }
        return Timeline.totalMs(clips)
    }

    /** Delta drag handle trim (dp) -> delta ms sumber untuk klip itu. */
    fun trimDeltaMs(clip: Clip, dragDp: Float, dpPerSecond: Float = DP_PER_SECOND): Long {
        val w = clipWidthDp(clip.effectiveMs, dpPerSecond)
        return (dragDp / w * clip.durationMs).toLong()
    }

    /** Tanda penggaris tiap [stepMs]: pasangan (waktu, x dp). */
    fun rulerTicks(clips: List<Clip>, stepMs: Long = 5_000, dpPerSecond: Float = DP_PER_SECOND): List<Pair<Long, Float>> {
        val total = Timeline.totalMs(clips)
        if (total <= 0) return emptyList()
        val out = mutableListOf<Pair<Long, Float>>()
        var t = 0L
        while (t <= total) { out += t to offsetDpForMs(clips, t, dpPerSecond); t += stepMs }
        return out
    }
}

/**
 * Geometri vertikal layar editing (dp, murni tanpa Android).
 *
 * Akar bug 2.2 (screenshot Seed 12 Des 05:31): Box timeline tanpa tinggi
 * eksplisit berisi playhead fillMaxHeight() -> timeline mengembang ke tinggi
 * maksimum Column, pratinjau weight(1f) kolaps ke 0, toolbar terdorong
 * keluar layar. Pengaman: SEMUA area punya tinggi eksplisit dari sini,
 * jumlahnya persis tinggi layar, tidak ada yang bisa kolaps/menelan area lain.
 */
data class EditorHeights(
    val top: Float, val preview: Float, val control: Float,
    val middle: Float, val toolbar: Float
) {
    val total: Float get() = top + preview + control + middle + toolbar
}

object EditorLayout {
    const val TOP_DP = 56f
    const val CONTROL_DP = 40f
    const val TOOLBAR_DP = 68f
    const val MIN_PREVIEW_DP = 300f
    const val MIN_MIDDLE_DP = 96f

    fun heights(
        screenDp: Float,
        panelOpen: Boolean,
        hasMusic: Boolean,
        hasSubtitles: Boolean,
        fullscreen: Boolean
    ): EditorHeights {
        if (fullscreen) {
            return EditorHeights(TOP_DP, (screenDp - TOP_DP - CONTROL_DP).coerceAtLeast(0f),
                CONTROL_DP, 0f, 0f)
        }
        var middle = if (panelOpen) 248f
            else 168f + (if (hasMusic) 26f else 0f) + (if (hasSubtitles) 26f else 0f)
        var preview = screenDp - TOP_DP - CONTROL_DP - middle - TOOLBAR_DP
        // Pratinjau dibatasi 58% layar (proporsi CapCut); sisa masuk area
        // timeline, bukan ruang kosong tanpa pemilik.
        val cap = screenDp * 0.58f
        if (preview > cap) { middle += preview - cap; preview = cap }
        // Layar pendek: pratinjau tidak boleh kolaps, area tengah yang menyusut
        // (isinya bisa di-scroll), toolbar selalu utuh.
        if (preview < MIN_PREVIEW_DP) {
            middle = (screenDp - TOP_DP - CONTROL_DP - TOOLBAR_DP - MIN_PREVIEW_DP)
                .coerceAtLeast(MIN_MIDDLE_DP)
            preview = screenDp - TOP_DP - CONTROL_DP - middle - TOOLBAR_DP
        }
        return EditorHeights(TOP_DP, preview.coerceAtLeast(0f), CONTROL_DP, middle, TOOLBAR_DP)
    }
}

/**
 * Setelan pratinjau yang sedang terpasang di player. Di batas klip, setelan
 * hanya dipasang ulang bila benar-benar berubah: setVideoEffects() membangun
 * ulang rantai efek video dan setPlaybackSpeed() mengubah clock — memasangnya
 * di SETIAP sambungan klip (perilaku 2.3) bikin macet sebentar walau klip
 * berikutnya sama-sama Normal/1x.
 */
data class AppliedPreviewSettings(
    val filter: FilterPreset = FilterPreset.NORMAL,
    val speed: Float = 1f,
    val volume: Float = 1f
) {
    fun needsFilter(clip: Clip): Boolean = clip.filter != filter
    fun needsSpeed(clip: Clip): Boolean = clip.speed != speed
    fun needsVolume(clip: Clip): Boolean = clip.volume.coerceIn(0f, 1f) != volume
    fun afterApplying(clip: Clip): AppliedPreviewSettings = AppliedPreviewSettings(
        clip.filter, clip.speed, clip.volume.coerceIn(0f, 1f))
}

/**
 * Pengaman sebelum ekspor (murni, teruji unit). Klip tidak valid
 * disaring/dibetulkan di sini supaya Transformer tidak pernah menerima
 * trim terbalik, durasi nol, atau dimensi ganjil yang ditolak encoder
 * HP — kegagalan harus jadi pesan, bukan aplikasi keluar.
 */
object ExportPlan {
    val HEIGHTS = listOf(720, 1080, 2160)

    fun safeHeight(height: Int): Int = if (height in HEIGHTS) height else 1080

    /** Lebar kanvas selalu genap dan minimal 2 (syarat encoder). */
    fun canvasWidth(height: Int, ratio: Float): Int {
        val raw = if (ratio > 0f) (height * ratio).toInt() else height
        return (raw.coerceAtLeast(2) / 2) * 2
    }

    fun sanitize(clips: List<Clip>): List<Clip> = clips.mapNotNull { clip ->
        if (clip.uri.isBlank() || clip.sourceDurationMs <= 0) return@mapNotNull null
        val start = clip.trimStartMs.coerceIn(0, clip.sourceDurationMs - 1)
        var end = clip.trimEndMs.coerceIn(0, clip.sourceDurationMs)
        if (end <= start) end = clip.sourceDurationMs
        clip.copy(
            trimStartMs = start,
            trimEndMs = end,
            speed = Timeline.clampSpeed(clip.speed),
            volume = Timeline.clampVolume(clip.volume)
        )
    }
}
