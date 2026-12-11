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
