# SeedCut Native — desain Fase 1

Seed menolak WebView. Dua alternatif:
1. **Kotlin + Views klasik** — dependensi paling sedikit, tapi UI timeline/pratinjau jauh lebih banyak kode imperatif dan rawan bug state.
2. **Kotlin + Jetpack Compose + AndroidX Media3 (dipilih)** — UI deklaratif untuk timeline/trim/teks, ExoPlayer untuk pratinjau, Media3 Transformer untuk ekspor hardware-accelerated (MediaCodec). Kriteria: terasa native, ekspor cepat di Snapdragon 7s Gen 2, build andal di GitHub Actions.

Arsitektur: `Timeline.kt` logika murni (trim/move/durasi, teruji TDD), `MainActivity.kt` UI Compose + pratinjau, `Exporter.kt` komposisi Media3 (klip berurutan + overlay teks bitmap + musik latar + Presentation 720/1080p) ke folder Download via MediaStore.

Batas Fase 1: tanpa efek/transisi kompleks, caption AI, hapus latar — fase berikutnya.

## Fase 2 (12 Des 2026)

Design-it-twice:
1. **CompositionPlayer untuk preview** — preview persis komposisi ekspor (efek per klip, speed, overlay). Ditolak untuk fase ini: API eksperimental di Media3 1.4.1, risiko preview macet/blank di HP Seed dan sulit di-debug tanpa HP; kegagalan preview = fitur Fase 1 ikut rusak.
2. **ExoPlayer + setVideoEffects + polling posisi (dipilih)** — filter klip aktif diterapkan sebagai video effect ExoPlayer (objek Effect yang sama seperti ekspor), speed via playback speed per klip, subtitle/fade digambar Compose dari posisi playhead global. Ekspor tetap Transformer dengan efek per klip yang sebenarnya. Kriteria: stabilitas Fase 1 terjaga, preview cukup jujur, ekspor yang menentukan hasil akhir.

Keputusan lain:
- Transisi = fade ke/dari hitam per klip (overlay hitam alpha berubah di awal/akhir klip), BUKAN dissolve overlap. Overlap composition Media3 tidak stabil untuk diandalkan di fase ini; fade ini benar-benar terbakar di ekspor dan terlihat di preview.
- Kecepatan ekspor: `Effects.createExperimentalSpeedChangingEffect` (pasangan audio+video sinkron) untuk klip video; foto cukup durasinya dibagi speed.
- Volume: AudioProcessor gain PCM16 buatan sendiri (klip + musik latar terpisah). Format bukan PCM16 diteruskan apa adanya.
- Subtitle berwaktu: daftar global (mulai–selesai di timeline efektif), di ekspor dipotong per klip dan digambar BitmapOverlay dinamis; di preview digambar Compose.
- Undo/redo: snapshot state (klip+subtitle) di History murni, maks 50, debounce untuk slider.
- Ekspor 4K: Presentation 2160p sebagai pilihan; encoder HP bisa menolak — pesan gagal menyarankan 1080p. Belum terbukti di HP.
- Caption AI otomatis TIDAK dibuat di fase ini: SpeechRecognizer Android dirancang untuk mikrofon langsung, bukan file audio klip; ML Kit tidak menyediakan ASR umum; Whisper on-device butuh model besar + jalur native baru. Jalur Fase 3: ekstrak audio klip -> model ASR on-device kecil (mis. whisper.cpp tiny) atau layanan transkripsi, hasilnya masuk daftar subtitle berwaktu yang sudah ada.
- Hapus latar TIDAK dibuat di fase ini: butuh segmentasi per frame (ML Kit Selfie Segmentation/MediaPipe) yang diintegrasikan sebagai GlEffect Transformer — pekerjaan besar dan rawan lambat di G67. Jalur Fase 3: segmentasi selfie ML Kit per frame + latar warna/gambar, uji performa dulu di HP.
- Signing: Fase 1 memakai debug key CI yang acak per runner (fingerprint cert ec9c3e01...), jadi APK berikutnya TIDAK bisa menimpa Fase 1 bila Fase 1 sudah terinstall — harus uninstall Fase 1 sekali. Mulai Fase 2 memakai keystore stabil SeedCut (cert 2eb7cc84...) yang disimpan sebagai GitHub Actions secret, salinan lokal di `signing/` (tidak masuk repo publik). Semua versi setelah Fase 2 bisa install menimpa.

## Redesain UI ala CapCut (2.2-native, 12 Des 2026)

Seed: "Jauh bgt tampilannya sama capcut" (screenshot Fase 2: teks hitam di latar gelap, kontrol formulir vertikal, tanpa timeline visual/toolbar).

Design-it-twice:
1. **Timeline Canvas custom + playhead tetap di tengah** (scroll = scrub) — paling mirip CapCut, tapi gesture scroll/scrub/trim bertabrakan, thumbnail & teks harus digambar manual, risiko bug tanpa HP untuk debug.
2. **Timeline Compose horizontal-scroll + playhead bergerak (dipilih)** — trek klip berthumbnail (frame MediaMetadataRetriever / decode gambar diperkecil, cache per klip), penggaris waktu ketuk=seek, klip ketuk=pilih+seek, handle trim teal bisa ditarik, trek musik + trek subtitle, auto-scroll saat memutar. Geometri murni di `TimelineLayout` (lebar klip proporsional 22dp/dtk, clamp 64–440dp, offset↔ms, delta drag trim, ticks penggaris) teruji TDD. Kriteria: stabilitas mesin Fase 2 tidak disentuh (Exporter.kt utuh), semua tombol bekerja, kontras tema gelap benar.

Layout: bar atas ramping (✕ tutup proyek, undo/redo, Ekspor teal), pratinjau besar, transport (waktu, play/pause, fullscreen = sembunyikan timeline+panel), timeline visual, panel alat di atas toolbar bawah (Edit/Audio/Teks/Filter/Transisi/Tambah — ikon+label, geser horizontal), ekspor via dialog 720p/1080p/4K + progress. Keadaan kosong: tombol + besar di tengah pratinjau. Rasio kanvas TIDAK ditampilkan: mesin ekspor Presentation per tinggi mengikuti rasio sumber, belum ada kanvas rasio jujur. Stiker tidak dibuat (belum berfungsi = tombol pajangan dilarang).
Belum terbukti di HP: thumbnail timeline, drag handle trim, auto-scroll playhead, fullscreen.
