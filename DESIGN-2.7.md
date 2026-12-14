# SeedCut 2.7 — subtitle karaoke kata-per-kata

Perintah Seed 14 Des 21:55 WIB: lanjut fitur berikutnya.
Pilihan fitur dinilai dari kode 2.6: teks overlay sudah ada, rasio 9:16
sudah ada, ekspor 720P sudah ada. Yang paling menyakitkan buat video
affiliate/drama Seed: subtitle harus ditambah satu-satu manual, tiap
subtitle tetap 2 detik, tidak ada kata aktif berwarna. Padahal gaya
subtitle Seed: kata-per-kata, kata yang sedang dibaca berubah warna,
di bawah, terbaca tanpa suara.

## Design-it-twice

Tampilan karaoke:
- A) Satu kata tampil sendirian bergantian — gampang, tapi penonton
  kehilangan konteks kalimat dan teks berkedip kasar.
- B) Frasa maks 4 kata tampil utuh, kata aktif kuning, sisanya putih
  outline hitam — persis gaya subtitle Seed. Dipilih B.

Pembagian waktu:
- A) Rata per kata — kata panjang dan pendek sama lama, terasa kaku.
- B) Sebanding panjang kata (+ jeda ekstra setelah tanda baca) dari
  playhead sampai akhir timeline. Dipilih B. Ini perkiraan dari naskah,
  bukan dengar suara asli; Seed tetap bisa geser playhead ke awal
  narasi supaya titik mulainya pas.

## Yang berubah

- Karaoke.build (murni, teruji): naskah -> frasa maks 4 kata (putus
  lebih awal di akhir kalimat), satu Subtitle per kata dengan
  highlightWord = indeks kata aktif di frasanya.
- Subtitle.highlightWord (default -1 = subtitle biasa lama).
  ProjectCodec menyimpan field ke-5; file proyek lama (4 field)
  tetap terbaca.
- Panel Teks: tempel naskah, ketuk "Buat subtitle karaoke" —
  subtitle lama sebelum playhead dipertahankan, sesudah playhead
  diganti hasil karaoke sampai akhir timeline.
- Pratinjau + ekspor: kata aktif kuning, sisanya putih, outline
  hitam tebal, ukuran font menyusut sendiri bila frasa kepanjangan
  supaya tidak keluar layar.
- Daftar subtitle menampilkan awal frasa saja (bukan tiap kata);
  Hapus menghapus satu frasa utuh.
