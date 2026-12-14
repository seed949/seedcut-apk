package id.seedcut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectStoreTest {

    private fun sample() = ProjectData(
        clips = listOf(
            Clip("content://media/video/1", "liburan | pantai.mp4", false, 20_000,
                trimStartMs = 1_000, trimEndMs = 15_000, speed = 1.5f,
                filter = FilterPreset.HANGAT, fadeIn = true, volume = 0.8f),
            Clip("file:///data/imports/foto 1.jpg", "foto 1.jpg", true, 3_000)
        ),
        subtitles = listOf(Subtitle(7, "halo = dunia\nbaris dua", 500, 2_500)),
        musicUri = "content://media/audio/9",
        musicName = "lagu énak.mp3",
        musicVolume = 0.4f,
        text = "Judul | Besar",
        textSize = 32f,
        textPos = 0,
        textColorIdx = 2,
        exportHeight = 720,
        canvasRatio = 9f / 16f,
        playheadMs = 4_200
    )

    @Test fun roundTripKeepsEverything() {
        val back = ProjectCodec.decode(ProjectCodec.encode(sample()))
        assertEquals(sample(), back)
    }

    @Test fun emptyProjectRoundTrips() {
        assertEquals(ProjectData(), ProjectCodec.decode(ProjectCodec.encode(ProjectData())))
    }

    @Test fun garbageFileIsRejectedNotCrash() {
        assertNull(ProjectCodec.decode("bukan proyek seedcut"))
        assertNull(ProjectCodec.decode(""))
    }

    @Test fun brokenLinesAreSkippedGoodClipsSurvive() {
        val text = ProjectCodec.encode(sample()) + "\nclip=rusak\nbaris-asing=1\nsub=xx"
        val back = ProjectCodec.decode(text)
        assertEquals(2, back?.clips?.size)
        assertEquals(1, back?.subtitles?.size)
    }

    @Test fun valuesAreClampedOnLoad() {
        val bad = sample().copy(
            musicVolume = 9f, textPos = 99, exportHeight = 9999, playheadMs = -5)
        val back = ProjectCodec.decode(ProjectCodec.encode(bad))!!
        assertTrue(back.musicVolume <= 1.5f)
        assertTrue(back.textPos in 0..2)
        assertEquals(1080, back.exportHeight)
        assertEquals(0L, back.playheadMs)
    }

    // --- Pengaman ekspor ---

    @Test fun sanitizeDropsInvalidClipsAndClampsTrim() {
        val clips = listOf(
            Clip("", "kosong", false, 10_000),
            Clip("u1", "nol", false, 0),
            Clip("u2", "bagus", false, 10_000, trimStartMs = -500, trimEndMs = 99_000,
                speed = 9f, volume = 9f)
        )
        val out = ExportPlan.sanitize(clips)
        assertEquals(1, out.size)
        assertEquals(0L, out[0].trimStartMs)
        assertEquals(10_000L, out[0].trimEndMs)
        assertEquals(2f, out[0].speed)
        assertTrue(out[0].volume <= 1.5f)
    }

    @Test fun sanitizeFixesInvertedTrim() {
        val out = ExportPlan.sanitize(
            listOf(Clip("u", "x", false, 10_000, trimStartMs = 8_000, trimEndMs = 2_000)))
        assertEquals(1, out.size)
        assertTrue(out[0].trimEndMs > out[0].trimStartMs)
    }

    @Test fun exportHeightAndWidthAreEncoderSafe() {
        assertEquals(720, ExportPlan.safeHeight(720))
        assertEquals(1080, ExportPlan.safeHeight(1234))
        // Lebar harus genap: encoder HP menolak dimensi ganjil.
        assertEquals(0, ExportPlan.canvasWidth(1080, 9f / 16f) % 2)
        assertEquals(0, ExportPlan.canvasWidth(720, 4f / 5f) % 2)
        assertTrue(ExportPlan.canvasWidth(720, 0f) >= 2)
    }
}
