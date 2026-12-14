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

### Pemetaan replica -> native (skill cloning dipakai eksplisit)
Sumber: `~/workspace/replica-capcut/replica/` (recon 21 layar/15 alur, design/tokens.json+components.md 28 komponen, features.csv) + skill replica-design & replica-diff. Seed mempertanyakan gunanya skill itu 12 Des — bagian ini buktinya di kerjaan nyata.

Dipindahkan ke native 2.2:
- **Token editor terukur** (tokens.json): bg #0a0a0a, surface #1a1a1a, surface-2 #232323, text #f5f5f5, text-muted #a3a3a3, accent-text #7fb3e0, success #4ade80 (blok audio), warning #fbbf24 (blok teks). Kontras diverifikasi ulang: contrast.py = 29 pasangan, 0 gagal AA. Aksen = placeholder netral replica #2b6cb0, BUKAN teal khas CapCut (aturan replica-design: warna merek tidak diambil).
- **S03 Editor mobile** (recon): pratinjau atas, toolbar bawah ikon+label, timeline bawah, Export kanan atas, undo/redo — persis struktur layar native.
- **S04–S13 panel alat -> bottom sheet** (components #4): header 48dp judul tengah + tombol ✓ kanan untuk menutup panel; isi per alat (Edit/Audio/Teks/Filter/Transisi/Tambah).
- **Timeline/BlokKlip/Playhead/HandleTrim** (#8–11): ruler tanda waktu, track video 48dp (token layout mobile) berthumbnail+label durasi, outline putih 2dp saat terpilih, handle trim putih di ujung klip, playhead garis putih 2dp + handle ▼ di ruler, trek audio hijau + trek teks kuning.
- **IkonTransisi** (#12): ikon ⇄ 24dp di sambungan antar klip, penuh bila ada fade, ketuk membuka panel Transisi.
- **GridOpsi** (#6) untuk filter: sel 72dp, terpilih border aksen 2dp + ✓. **StripChip** (#7) kecepatan/posisi teks. **TombolExport** (#15) + dialog S15 (720p/1080p/4K + progress #16). **EmptyState** (#27) tombol + besar. **ModalKonfirmasi** (#23) tutup proyek. Radius sm6/md10/pill, skala teks 12/14/16, spasi kelipatan 4 (token).

Belum dipindahkan (jujur, dari features.csv/recon): daftar proyek tersimpan + auto-save, rasio kanvas, zoom timeline, drag susun ulang klip (sementara tombol geser), stiker, efek (bukan filter), animasi In/Out/Combo, cutout/hapus latar, auto caption, keyframe, reverse/freeze/crop, pisah audio, voiceover, template, panel Adjust slider, transisi dissolve + durasi + apply-to-all, ekspor frame-rate/format. Alasan sama seperti Fase 2/3: mesin native belum mendukungnya secara jujur; tombol pajangan dilarang. Skor paritas replica-diff tidak dihitung ulang untuk native karena features.csv kolom clone masih milik web M6 — jangan klaim angka.

### Revisi patokan tutorial CapCut (12 Des 2026, perintah Seed)
Seed: "Kamu nonton YouTube sana, di dalam aplikasi capcut itu seperti apa" dan
"Minimal pas editing video sama lah, ga kaya webview". Layout layar editing
mengikuti tutorial/interface CapCut mobile yang ditonton (Primal Video guide +
Creators College interface breakdown), 4 area:
1. Bar atas: X kiri, pilihan resolusi (1080P) + tombol Export kanan.
2. Pratinjau besar paruh atas; baris kontrol kecil di bawahnya:
   play/pause, waktu berjalan/total, undo/redo panah melengkung, fullscreen
   (+ tombol zoom timeline −/+ pengganti pinch, yang bekerja).
3. Timeline strip tengah: klip thumbnail berurutan, garis playhead putih
   tipis TETAP DI TENGAH dan timeline bergerak di bawahnya saat digeser
   (geser = scrub ke waktu di garis tengah), + di ujung trek utama, kotak
   putih kecil di antara dua klip untuk transisi fade, trek musik hijau dan
   trek teks kuning di bawah trek utama.
4. Toolbar bawah ikon+label geser samping: Edit, Audio, Teks, Overlay,
   Filter, Transisi, Tambah (hanya yang berfungsi; Rasio/stiker/efek tidak
   ditampilkan karena mesin belum mendukung — bukan pajangan).
Perilaku kunci: ketuk klip -> bingkai putih -> toolbar berubah jadi alat klip
(← Kembali, Bagi di playhead, Kecepatan, Volume, Duplikat, Hapus, Filter,
Fade, Trim); ketuk area kosong timeline -> toolbar utama. Trim seret handle
putih di ujung klip terpilih. Ini menggantikan pilihan "playhead bergerak"
di design-it-twice di atas. Belum terbukti di HP: scrub geser timeline,
playhead tengah saat memutar, zoom +/-, thumbnail, drag trim.

### Perbaikan darurat 2.3-native (12 Des 2026, screenshot Seed 05:31)
2.2 rusak di HP: pratinjau tidak tampil, toolbar hilang, playhead sepanjang
layar, klip hitam. Akar masalah dari kode: Box timeline tanpa tinggi
eksplisit berisi playhead fillMaxHeight() -> di Compose timeline mengembang
ke tinggi maksimum Column, pratinjau weight(1f) kolaps ke 0, toolbar
terdorong keluar layar. Perbaikan: geometri vertikal eksplisit
EditorLayout.heights() (diuji unit test): bar atas 56dp, pratinjau ~58%
layar, kontrol 40dp, area timeline/panel sisa terukur, toolbar 68dp selalu
terlihat; jumlah persis tinggi layar. Status/progress jadi overlay pratinjau
supaya tidak mengubah geometri. Filmstrip sekarang 6 frame asli tersebar di
rentang trim (bukan frame 0 yang sering hitam), label kecil di atasnya.
Belum terbukti di HP Seed sampai screenshot berikutnya.

## 2.4-native (12 Des 2026) — sambungan klip macet + kaku
Laporan Seed: pratinjau 2.3 tampil, tapi antar klip macet sebentar dan masih kaku.
Akar masalah dari kode: playlist ExoPlayer sudah satu (ClippingConfiguration),
tetapi di setiap batas klip `setVideoEffects()` + `setPlaybackSpeed()` dipasang
ulang (walau sama-sama Normal/1x) lewat polling 150ms — rebuild rantai efek =
macet; polling 150ms juga membuat timeline melompat kaku. Edit filter/kecepatan
ikut memicu setMediaItems+prepare ulang. Scrub menghajar seek eksak tiap piksel.
Perbaikan: setelan hanya dipasang bila berubah (AppliedPreviewSettings) via
Player.Listener onMediaItemTransition; playlist hanya dibangun ulang bila
struktur klip berubah (Timeline.playlistKey); buffer LoadControl diperbesar
(30/60 dtk) supaya klip berikut ter-preload; playhead per frame ~30x/detik;
scrub seek keyframe terdekat + throttle, eksak saat lepas; animasi panel/
toolbar 180-220ms; play/pause optimistis. Vonis kelancaran di HP Seed.
