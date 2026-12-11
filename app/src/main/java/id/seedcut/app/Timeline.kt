package id.seedcut.app

data class Clip(
    val uri: String,
    val name: String,
    val isImage: Boolean,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs
) {
    val durationMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0)
}

object Timeline {
    const val MIN_CLIP_MS = 500L
    fun trim(clip: Clip, startMs: Long, endMs: Long): Clip {
        val s = startMs.coerceIn(0, (clip.sourceDurationMs - MIN_CLIP_MS).coerceAtLeast(0))
        val e = endMs.coerceIn(s + MIN_CLIP_MS, clip.sourceDurationMs)
        return clip.copy(trimStartMs = s, trimEndMs = e)
    }
    fun move(clips: List<Clip>, from: Int, to: Int): List<Clip> {
        if (from !in clips.indices || to !in clips.indices || from == to) return clips
        return clips.toMutableList().apply { add(to, removeAt(from)) }
    }
    fun totalMs(clips: List<Clip>): Long = clips.sumOf { it.durationMs }
    fun format(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
