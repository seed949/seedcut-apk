# SeedCut 2.6 — ekspor tidak crash + proyek tersimpan

Laporan Seed 14 Des 21:45 WIB: waktu ekspor aplikasi keluar; keluar lalu
masuk lagi proyek hilang.

## Akar masalah (dicek dari kode + dokumentasi Media3)

1. Ekspor crash: `Exporter.export` membuat Transformer di main thread,
   lalu memanggil `transformer.getProgress()` dari `Thread` latar.
   Dokumentasi Media3: Transformer hanya boleh diakses dari satu thread
   aplikasi; `getProgress` dari thread lain melempar
   `IllegalStateException`. Exception di thread latar tidak tertangkap
   = proses mati = aplikasi keluar, setiap ekspor.
2. Proyek hilang: semua state editor hanya `remember {}` di memori.
   Tidak ada penyimpanan ke file sama sekali.

## Design-it-twice

Penyimpanan proyek:
- A) SharedPreferences berisi satu string — gampang, tapi formatnya
  tetap harus dibuat sendiri dan tulisannya tidak atomik per file.
- B) File di filesDir + codec murni teruji + tulis atomik
  (tulis .tmp lalu rename) — file rusak/setengah tertulis tidak
  merusak proyek terakhir. Dipilih B.

Ekspor:
- A) Bungkus thread progres dengan try/catch saja — crash hilang tapi
  progres tidak pernah jalan (tetap thread salah).
- B) Semua akses Transformer di main thread (Handler postDelayed),
  salin hasil ke Download di thread latar, kegagalan apa pun jadi
  pesan Bahasa Indonesia, bukan crash; gagal di resolusi tinggi
  dicoba ulang sekali di 720P. Dipilih B.

## Yang berubah

- ProjectStore: simpan otomatis (debounce + sebelum ekspor + saat
  aplikasi ditutup), dibuka lagi saat aplikasi mulai. Isi: klip,
  subtitle, musik, teks overlay, rasio, resolusi, posisi playhead.
- Exporter: progres di main thread, try/catch menyeluruh, file
  keluaran unik dan dibersihkan dulu, lebar kanvas selalu genap,
  klip tidak valid disaring, pratinjau di-pause sebelum ekspor
  (decoder tidak berebut dengan encoder).
