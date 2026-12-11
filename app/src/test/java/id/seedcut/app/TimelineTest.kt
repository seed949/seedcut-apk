package id.seedcut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private fun clip(dur: Long, name: String = "c") = Clip("u-$name", name, false, dur)

    @Test fun trimClamps() {
        val c = Timeline.trim(clip(10_000), -5_000, 99_000)
        assertEquals(0, c.trimStartMs); assertEquals(10_000, c.trimEndMs)
    }
    @Test fun trimKeepsMinimum() {
        val c = Timeline.trim(clip(10_000), 9_900, 9_950)
        assertEquals(500, c.durationMs)
    }
    @Test fun moveReorders() {
        val a = clip(1_000, "a"); val b = clip(1_000, "b")
        assertEquals(listOf("b", "a"), Timeline.move(listOf(a, b), 0, 1).map { it.name })
        assertEquals(listOf("a", "b"), Timeline.move(listOf(a, b), 0, 5).map { it.name })
    }
    @Test fun totalAndFormat() {
        assertEquals(3_000, Timeline.totalMs(listOf(clip(1_000), clip(2_000))))
        assertEquals("1:05", Timeline.format(65_000))
    }

    // --- Fase 2 ---
    @Test fun splitAtPlayhead() {
        val clips = listOf(clip(10_000, "a"), clip(4_000, "b"))
        val out = Timeline.split(clips, 0, 4_000)
        assertEquals(3, out.size)
        assertEquals(4_000, out[0].durationMs)
        assertEquals(4_000, out[1].trimStartMs); assertEquals(10_000, out[1].trimEndMs)
        assertEquals("b", out[2].name)
    }
    @Test fun splitRejectsTooCloseToEdges() {
        val clips = listOf(clip(10_000))
        assertEquals(1, Timeline.split(clips, 0, 200).size)
        assertEquals(1, Timeline.split(clips, 0, 9_800).size)
        assertEquals(1, Timeline.split(clips, 5, 5_000).size)
    }
    @Test fun splitKeepsClipSettings() {
        val c = clip(10_000).copy(speed = 2f, filter = FilterPreset.HANGAT, fadeIn = true)
        val out = Timeline.split(listOf(c), 0, 5_000)
        assertTrue(out.all { it.speed == 2f && it.filter == FilterPreset.HANGAT && it.fadeIn })
    }
    @Test fun duplicateInsertsCopyAfter() {
        val out = Timeline.duplicate(listOf(clip(1_000, "a"), clip(1_000, "b")), 0)
        assertEquals(listOf("a", "a", "b"), out.map { it.name })
        assertEquals(2, Timeline.duplicate(out, 9).size - 1)
    }
    @Test fun effectiveDurationUsesSpeed() {
        assertEquals(5_000, clip(10_000).copy(speed = 2f).effectiveMs)
        assertEquals(20_000, clip(10_000).copy(speed = 0.5f).effectiveMs)
        assertEquals(15_000, Timeline.totalMs(listOf(clip(10_000).copy(speed = 2f), clip(10_000))))
    }
    @Test fun speedClampedToChoices() {
        assertEquals(0.5f, Timeline.clampSpeed(0.1f))
        assertEquals(2f, Timeline.clampSpeed(9f))
        assertEquals(1.5f, Timeline.clampSpeed(1.5f))
    }
    @Test fun globalOffsets() {
        val clips = listOf(clip(10_000).copy(speed = 2f), clip(3_000), clip(2_000))
        assertEquals(listOf(0L, 5_000L, 8_000L), Timeline.startOffsetsMs(clips))
    }
    @Test fun filterMapping() {
        val bw = FilterPreset.HITAM_PUTIH.params
        assertEquals(-100f, bw.saturation)
        val warm = FilterPreset.HANGAT.params
        assertTrue(warm.red > 1f && warm.blue < 1f)
        val cool = FilterPreset.DINGIN.params
        assertTrue(cool.blue > 1f && cool.red < 1f)
        val normal = FilterPreset.NORMAL.params
        assertEquals(1f, normal.red); assertEquals(0f, normal.saturation)
        assertTrue(FilterPreset.CERAH.params.lightness > 0f)
        assertTrue(FilterPreset.VIVID.params.saturation > 0f)
        assertTrue(FilterPreset.KONTRAS.params.contrast > 0f)
    }
    @Test fun fadeAlpha() {
        // fade-in 500ms: awal hitam penuh, tengah setengah, lewat jendela bening
        assertEquals(1f, Timeline.fadeAlpha(0, 10_000, fadeIn = true, fadeOut = false), 0.001f)
        assertEquals(0.5f, Timeline.fadeAlpha(250, 10_000, fadeIn = true, fadeOut = false), 0.001f)
        assertEquals(0f, Timeline.fadeAlpha(600, 10_000, fadeIn = true, fadeOut = false), 0.001f)
        // fade-out
        assertEquals(1f, Timeline.fadeAlpha(10_000, 10_000, fadeIn = false, fadeOut = true), 0.001f)
        assertEquals(0f, Timeline.fadeAlpha(9_000, 10_000, fadeIn = false, fadeOut = true), 0.001f)
        // tanpa fade
        assertEquals(0f, Timeline.fadeAlpha(0, 10_000, fadeIn = false, fadeOut = false), 0.001f)
        // klip pendek: alpha tidak keluar 0..1
        val a = Timeline.fadeAlpha(300, 600, fadeIn = true, fadeOut = true)
        assertTrue(a in 0f..1f)
    }
    @Test fun subtitleTiming() {
        val subs = listOf(
            Subtitle(1, "halo", 1_000, 3_000),
            Subtitle(2, "dunia", 3_000, 5_000)
        )
        assertEquals("halo", Timeline.subtitleAt(subs, 1_500)?.text)
        assertEquals("dunia", Timeline.subtitleAt(subs, 3_000)?.text)
        assertNull(Timeline.subtitleAt(subs, 500))
        assertNull(Timeline.subtitleAt(subs, 5_000))
    }
    @Test fun subtitleLocalWindowForClip() {
        // klip global 4000..9000, subtitle global 3000..6000 -> lokal 0..2000
        val local = Timeline.subtitleLocal(Subtitle(1, "x", 3_000, 6_000), clipStartMs = 4_000, clipEndMs = 9_000)
        assertEquals(0L, local?.first); assertEquals(2_000L, local?.second)
        assertNull(Timeline.subtitleLocal(Subtitle(1, "x", 0, 1_000), 4_000, 9_000))
    }
    @Test fun volumeClamp() {
        assertEquals(0f, Timeline.clampVolume(-1f))
        assertEquals(1.5f, Timeline.clampVolume(9f))
        assertEquals(0.5f, Timeline.clampVolume(0.5f))
    }
    @Test fun historyUndoRedo() {
        val h = History<List<String>>(listOf("a"))
        h.push(listOf("a", "b")); h.push(listOf("a", "b", "c"))
        assertEquals(listOf("a", "b"), h.undo())
        assertEquals(listOf("a"), h.undo())
        assertNull(h.undo())
        assertEquals(listOf("a", "b"), h.redo())
        // push baru membuang cabang redo
        h.push(listOf("x"))
        assertNull(h.redo())
        assertEquals(listOf("a", "b"), h.undo())
    }
    // --- Redesain UI: geometri timeline ---
    @Test fun clipWidthProportionalWithClamps() {
        assertEquals(220f, TimelineLayout.clipWidthDp(10_000), 0.01f)
        assertEquals(TimelineLayout.MIN_CLIP_DP, TimelineLayout.clipWidthDp(500), 0.01f)
        assertEquals(TimelineLayout.MAX_CLIP_DP, TimelineLayout.clipWidthDp(120_000), 0.01f)
    }
    @Test fun offsetAndMsRoundTrip() {
        val clips = listOf(clip(10_000, "a"), clip(5_000, "b"))
        assertEquals(0f, TimelineLayout.offsetDpForMs(clips, 0), 0.01f)
        // tengah klip pertama = separuh lebarnya
        assertEquals(110f, TimelineLayout.offsetDpForMs(clips, 5_000), 0.01f)
        // awal klip kedua = lebar pertama + gap
        assertEquals(223f, TimelineLayout.offsetDpForMs(clips, 10_000), 0.01f)
        assertEquals(5_000L, TimelineLayout.msForOffsetDp(clips, 110f))
        assertEquals(10_000L, TimelineLayout.msForOffsetDp(clips, 223f))
        assertEquals(15_000L, TimelineLayout.msForOffsetDp(clips, 9_999f))
        assertEquals(0L, TimelineLayout.msForOffsetDp(emptyList(), 100f))
    }
    @Test fun trimDeltaFromDrag() {
        val c = clip(10_000) // lebar 220dp
        assertEquals(1_000L, TimelineLayout.trimDeltaMs(c, 22f))
        assertEquals(-500L, TimelineLayout.trimDeltaMs(c, -11f))
    }
    @Test fun rulerTicksEveryFiveSeconds() {
        val clips = listOf(clip(12_000))
        val ticks = TimelineLayout.rulerTicks(clips)
        assertEquals(listOf(0L, 5_000L, 10_000L), ticks.map { it.first })
        assertTrue(ticks.zipWithNext().all { (a, b) -> b.second > a.second })
        assertTrue(TimelineLayout.rulerTicks(emptyList()).isEmpty())
    }

    @Test fun zoomScalesTimelineGeometry() {
        val clips = listOf(clip(10_000, "a"), clip(10_000, "b"))
        // zoom 2x: lebar & offset dobel, round-trip waktu tetap
        assertEquals(440f, TimelineLayout.clipWidthDp(10_000, 44f), 0.01f)
        assertEquals(443f, TimelineLayout.offsetDpForMs(clips, 10_000, 44f), 0.01f)
        assertEquals(10_000L, TimelineLayout.msForOffsetDp(clips, 443f, 44f))
        assertEquals(500L, TimelineLayout.trimDeltaMs(clips[0], 22f, 44f))
    }

    @Test fun historyIgnoresDuplicateAndCaps() {
        val h = History<Int>(0, cap = 3)
        h.push(0); assertNull(h.undo())
        h.push(1); h.push(2); h.push(3); h.push(4)
        assertEquals(3, h.undo()); assertEquals(2, h.undo()); assertEquals(1, h.undo()); assertNull(h.undo())
    }
}

class EditorLayoutTest {
    @Test fun tallPhonePreviewLargeToolbarVisible() {
        // Layar Seed ~1080x2400 portrait (~850dp usable)
        val h = EditorLayout.heights(850f, panelOpen = false,
            hasMusic = false, hasSubtitles = false, fullscreen = false)
        assertEquals(850f, h.total, 0.01f)
        assertEquals(68f, h.toolbar, 0.01f)
        assertTrue("preview ${h.preview}", h.preview >= 850f * 0.50f)
        assertTrue("preview ${h.preview}", h.preview <= 850f * 0.60f)
        assertTrue("middle ${h.middle}", h.middle >= 150f)
    }
    @Test fun panelOpenKeepsPreviewAndToolbar() {
        val h = EditorLayout.heights(850f, panelOpen = true,
            hasMusic = true, hasSubtitles = true, fullscreen = false)
        assertEquals(850f, h.total, 0.01f)
        assertEquals(68f, h.toolbar, 0.01f)
        assertTrue(h.preview >= 400f)
        assertTrue(h.middle >= 200f)
    }
    @Test fun shortScreenPreviewNeverCollapses() {
        for (screen in listOf(560f, 640f, 720f)) {
            val h = EditorLayout.heights(screen, panelOpen = true,
                hasMusic = true, hasSubtitles = true, fullscreen = false)
            assertEquals(screen, h.total, 0.01f)
            assertEquals(68f, h.toolbar, 0.01f)
            assertTrue("screen $screen preview ${h.preview}", h.preview >= 240f)
            assertTrue(h.middle >= EditorLayout.MIN_MIDDLE_DP)
        }
    }
    @Test fun fullscreenPreviewFills() {
        val h = EditorLayout.heights(850f, panelOpen = false,
            hasMusic = false, hasSubtitles = false, fullscreen = true)
        assertEquals(850f, h.total, 0.01f)
        assertTrue(h.preview > 700f)
        assertEquals(0f, h.toolbar, 0.01f)
    }
}

class GaplessPreviewTest {
    private fun clip(dur: Long, name: String = "c") = Clip("u-$name", name, false, dur)

    @Test fun locateInsideAndAtBoundary() {
        val clips = listOf(clip(10_000, "a"), clip(4_000, "b"))
        assertEquals(0 to 0L, Timeline.locate(clips, 0))
        assertEquals(0 to 9_999L, Timeline.locate(clips, 9_999))
        // Tepat di sambungan = awal klip berikutnya, bukan akhir klip lama.
        assertEquals(1 to 0L, Timeline.locate(clips, 10_000))
        assertEquals(1 to 4_000L, Timeline.locate(clips, 99_000))
        assertEquals(0 to 0L, Timeline.locate(emptyList(), 5_000))
    }
    @Test fun locateUsesSpeedAndTrim() {
        val a = clip(10_000, "a").copy(speed = 2f) // efektif 5 dtk
        val b = clip(10_000, "b").copy(trimStartMs = 2_000, trimEndMs = 8_000)
        val clips = listOf(a, b)
        assertEquals(0 to 6_000L, Timeline.locate(clips, 3_000))
        assertEquals(1 to 1_000L, Timeline.locate(clips, 6_000))
    }
    @Test fun playlistKeyIgnoresPreviewSettings() {
        val a = clip(10_000, "a")
        val edited = a.copy(filter = FilterPreset.HANGAT, speed = 2f, volume = 0.5f, fadeIn = true)
        assertEquals(Timeline.playlistKey(listOf(a)), Timeline.playlistKey(listOf(edited)))
        val trimmed = a.copy(trimEndMs = 8_000)
        assertTrue(Timeline.playlistKey(listOf(a)) != Timeline.playlistKey(listOf(trimmed)))
    }
    @Test fun settingsNotReappliedWhenUnchangedAtBoundary() {
        val applied = AppliedPreviewSettings()
        val next = clip(5_000, "b") // Normal, 1x, volume 1 — sama dengan sebelumnya
        assertTrue(!applied.needsFilter(next))
        assertTrue(!applied.needsSpeed(next))
        assertTrue(!applied.needsVolume(next))
        val filtered = next.copy(filter = FilterPreset.HITAM_PUTIH, speed = 1.5f, volume = 0.5f)
        assertTrue(applied.needsFilter(filtered))
        assertTrue(applied.needsSpeed(filtered))
        assertTrue(applied.needsVolume(filtered))
        val after = applied.afterApplying(filtered)
        assertTrue(!after.needsFilter(filtered) && !after.needsSpeed(filtered))
    }
}
