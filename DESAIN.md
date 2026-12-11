# SeedCut APK — desain

Dua alternatif:
1. **TWA** memuat https://seed949.github.io/seedcut/ — selalu versi terbaru, ekspor blob ditangani Chrome. Kekurangan: butuh internet, butuh Digital Asset Links agar fullscreen, ikon/identitas bergantung Chrome.
2. **WebView bundel (dipilih)** — dist SeedCut dibundel di assets, disajikan lewat domain lokal `https://seedcut.local/` (secure context untuk OPFS/mikrofon/worker), jembatan JS→Android untuk unduhan blob ekspor ke folder Download, file chooser native, izin mikrofon. Offline untuk editor; caption otomatis/hapus latar tetap mengunduh model dari CDN saat pertama dipakai. Kekurangan: update SeedCut = build APK baru; codec ekspor bergantung WebView HP (mesin Chrome yang sama).

Kriteria: ekspor jalan, impor file jalan, ikon sendiri, gratis, build GitHub Actions.
