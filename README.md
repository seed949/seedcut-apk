# SeedCut Native

Editor video native Android (Kotlin + Compose + Media3), bukan WebView.
Package `id.seedcut.app`, Android 8.0+.

- Fase 1 (2.0-native): impor video/foto, timeline trim/geser/hapus, preview,
  teks overlay, musik latar, ekspor 720p/1080p ke Download.
- Fase 2 (2.1-native): potong di playhead, duplikat, kecepatan 0.5–2x,
  filter warna per klip, fade masuk/keluar, undo/redo, subtitle berwaktu,
  volume klip & musik, ekspor 4K (tergantung encoder HP).

Belum ada: caption AI otomatis dan hapus latar (alasan + jalur di DESAIN.md).
Install: timpa versi lama, jangan uninstall dulu.
Build: GitHub Actions `.github/workflows/build-native.yml` (unit test + APK debug).
- 2.2-native: redesain UI ala editor HP — pratinjau besar, timeline visual
  berthumbnail + handle trim + trek musik/subtitle, toolbar bawah
  (Edit/Audio/Teks/Filter/Transisi/Tambah), dialog ekspor. Mesin sama.
- 2.5-native: perbaikan impor video (laporan Seed: kadang tidak terbaca) —
  klasifikasi format dari MIME+ekstensi (MKV octet-stream ikut terpilih),
  probe durasi retriever+extractor, salin ke penyimpanan aplikasi bila URI
  gagal di-probe, pesan gagal Bahasa Indonesia menyebut format, impor di
  background dengan status yang terlihat walau timeline kosong.
- 2.6-native: perbaikan laporan Seed 14 Des malam — ekspor tidak lagi
  membuat aplikasi keluar (progres Transformer dicek dari thread yang
  salah di 2.5; sekarang semua di main thread, kegagalan jadi pesan,
  gagal resolusi tinggi dicoba ulang 720P) dan proyek tersimpan
  otomatis, dibuka lagi setelah aplikasi ditutup.
- 2.7-native: subtitle karaoke kata-per-kata — tempel naskah di panel
  Teks, ketuk "Buat subtitle karaoke", waktu tiap kata dibagi otomatis
  dari playhead sampai akhir video, kata aktif kuning di pratinjau dan
  ekspor (outline hitam, font menyusut sendiri). Subtitle manual lama
  tetap bisa; proyek lama tetap terbaca.
