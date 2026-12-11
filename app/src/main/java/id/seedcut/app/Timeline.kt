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

/** Teks berwaktu di timeline efektif (setelah kecepatan klip). */
data class Subtitle(val id: Long, val text: String, val startMs: Long, val endMs: Long)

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
            if (globalMs <= end || i == clips.lastIndex) {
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
