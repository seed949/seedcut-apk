package id.seedcut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeTest {

    @Test fun frasaMaksEmpatKataDanHighlightBerurutan() {
        val subs = Karaoke.build("satu dua tiga empat lima enam", 0, 6_000, 100)
        assertEquals(6, subs.size)
        assertEquals("satu dua tiga empat", subs[0].text)
        assertEquals(listOf(0, 1, 2, 3), subs.take(4).map { it.highlightWord })
        assertEquals("lima enam", subs[4].text)
        assertEquals(listOf(0, 1), subs.drop(4).map { it.highlightWord })
        assertEquals((100L..105L).toList(), subs.map { it.id })
    }

    @Test fun waktuBerurutanTanpaCelahSampaiAkhir() {
        val subs = Karaoke.build("halo dunia ini karaoke seedcut", 1_000, 9_000, 1)
        assertEquals(1_000L, subs.first().startMs)
        assertEquals(9_000L, subs.last().endMs)
        subs.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        subs.forEach { assertTrue(it.endMs > it.startMs) }
    }

    @Test fun kataPanjangDapatWaktuLebihLama() {
        val subs = Karaoke.build("a internasionalisasi", 0, 10_000, 1)
        val pendek = subs[0].endMs - subs[0].startMs
        val panjang = subs[1].endMs - subs[1].startMs
        assertTrue(panjang > pendek * 3)
    }

    @Test fun akhirKalimatMemutusFrasa() {
        val subs = Karaoke.build("sudah selesai. lanjut lagi sekarang", 0, 8_000, 1)
        assertEquals("sudah selesai.", subs[0].text)
        assertEquals("lanjut lagi sekarang", subs[2].text)
    }

    @Test fun naskahKosongAtauWaktuHabisKosong() {
        assertTrue(Karaoke.build("   ", 0, 5_000, 1).isEmpty())
        assertTrue(Karaoke.build("halo", 5_000, 5_000, 1).isEmpty())
        assertTrue(Karaoke.build("halo", 6_000, 5_000, 1).isEmpty())
    }

    @Test fun codecSimpanHighlightDanFormatLamaTetapTerbaca() {
        val p = ProjectData(subtitles = listOf(
            Subtitle(7, "halo dunia", 0, 500, highlightWord = 1),
            Subtitle(8, "biasa saja", 500, 1_000)
        ))
        val back = ProjectCodec.decode(ProjectCodec.encode(p))!!
        assertEquals(1, back.subtitles[0].highlightWord)
        assertEquals(-1, back.subtitles[1].highlightWord)

        val lama = "SEEDCUT-PROJECT-1\nsub=3|halo%20dunia|0|900\n"
        val decoded = ProjectCodec.decode(lama)!!
        assertEquals(1, decoded.subtitles.size)
        assertEquals(-1, decoded.subtitles[0].highlightWord)
    }
}
