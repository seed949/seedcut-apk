# SeedCut Native — desain Fase 1

Seed menolak WebView. Dua alternatif:
1. **Kotlin + Views klasik** — dependensi paling sedikit, tapi UI timeline/pratinjau jauh lebih banyak kode imperatif dan rawan bug state.
2. **Kotlin + Jetpack Compose + AndroidX Media3 (dipilih)** — UI deklaratif untuk timeline/trim/teks, ExoPlayer untuk pratinjau, Media3 Transformer untuk ekspor hardware-accelerated (MediaCodec). Kriteria: terasa native, ekspor cepat di Snapdragon 7s Gen 2, build andal di GitHub Actions.

Arsitektur: `Timeline.kt` logika murni (trim/move/durasi, teruji TDD), `MainActivity.kt` UI Compose + pratinjau, `Exporter.kt` komposisi Media3 (klip berurutan + overlay teks bitmap + musik latar + Presentation 720/1080p) ke folder Download via MediaStore.

Batas Fase 1: tanpa efek/transisi kompleks, caption AI, hapus latar — fase berikutnya.
