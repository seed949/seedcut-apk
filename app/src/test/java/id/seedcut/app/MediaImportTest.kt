package id.seedcut.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Impor media: laporan Seed 14 Des 2026 "kadang ga kebaca pas masukin vidio".
 * Akar masalah lama: durasi 0/gagal dibaca -> klip dibuang diam-diam.
 * Logika murni di sini memastikan format umum dikenali walau MIME dari
 * penyedia file kosong/salah label, dan format tak didukung ditolak
 * dengan pesan jelas, bukan hilang tanpa kabar.
 */
class MediaImportTest {

    @Test fun mp4DikenaliDariMime() {
        assertEquals(MediaKind.VIDEO, MediaImportLogic.kind("video/mp4", "VID_001.mp4"))
    }

    @Test fun mkvOctetStreamDikenaliDariEkstensi() {
        // Penyedia file sering melabeli .mkv sebagai application/octet-stream,
        // sehingga tidak muncul/terbaca dengan filter video/* saja.
        assertEquals(MediaKind.VIDEO,
            MediaImportLogic.kind("application/octet-stream", "film.mkv"))
    }

    @Test fun mimeKosongJatuhKeEkstensi() {
        assertEquals(MediaKind.VIDEO, MediaImportLogic.kind(null, "rekaman.MOV"))
        assertEquals(MediaKind.VIDEO, MediaImportLogic.kind("", "klip.webm"))
        assertEquals(MediaKind.VIDEO, MediaImportLogic.kind(null, "video.3gp"))
        assertEquals(MediaKind.IMAGE, MediaImportLogic.kind(null, "foto.jpg"))
    }

    @Test fun aviDitolakWalauMimeVideo() {
        // ExoPlayer/Transformer tidak mendukung AVI/WMV; harus ditolak
        // terang-terangan, bukan diterima lalu gagal diam-diam.
        assertEquals(MediaKind.UNSUPPORTED,
            MediaImportLogic.kind("video/x-msvideo", "lama.avi"))
        assertEquals(MediaKind.UNSUPPORTED,
            MediaImportLogic.kind("video/x-ms-wmv", "lama.wmv"))
    }

    @Test fun fileBukanMediaDitolak() {
        assertEquals(MediaKind.UNSUPPORTED,
            MediaImportLogic.kind("application/pdf", "dokumen.pdf"))
        assertEquals(MediaKind.UNSUPPORTED, MediaImportLogic.kind(null, "tanpa-ekstensi"))
    }

    @Test fun pesanGagalMenyebutNamaDanFormat() {
        val msg = MediaImportLogic.failureMessage("lama.avi", "video/x-msvideo")
        assertTrue(msg.contains("lama.avi"))
        assertTrue(msg.contains("AVI"))
        assertTrue(msg.contains("MP4"))
    }

    @Test fun pickerMencakupOctetStream() {
        assertTrue(MediaImportLogic.PICKER_TYPES.contains("application/octet-stream"))
        assertTrue(MediaImportLogic.PICKER_TYPES.contains("video/*"))
        assertTrue(MediaImportLogic.PICKER_TYPES.contains("image/*"))
    }

    @Test fun namaFileSalinanAman() {
        assertEquals("video_saya_1_.mp4",
            MediaImportLogic.safeFileName("video saya (1).mp4"))
        assertEquals("klip", MediaImportLogic.safeFileName("///"))
    }
}
