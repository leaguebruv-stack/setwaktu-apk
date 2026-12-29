# SetWaktu — Audit & Incremental Improvements

## Ringkasan

Source yang diaudit adalah repository ZIP yang dikirim pengguna, dengan versi aplikasi `1.0.1`. Identitas visual, layout, navigasi, daftar template, dan alur utama aplikasi dipertahankan. Perubahan dibuat secara terbatas pada bagian yang memiliki risiko bug atau ketahanan rendah.

## Perbaikan yang diterapkan

1. **Pergantian bahasa tidak lagi membangun ulang antrean interval.** Sebelumnya `setLang()` memanggil `buildQueue(running, true)`, yang mengatur ulang indeks fase dan sisa waktu. Mengubah bahasa saat sesi berlangsung dapat mengembalikan timer ke awal. Kini hanya teks UI yang dirender ulang.
2. **Timer biasa menggunakan deadline waktu.** Penghitungan tidak lagi mengandalkan pengurangan satu detik per callback, sehingga lebih tahan terhadap callback WebView yang terlambat. Pause/resume juga mempertahankan sisa waktu, termasuk ketika sisa waktunya tepat 05:00.
3. **Stopwatch menggunakan jam monotonik (`performance.now()`).** Ini mengurangi akumulasi drift dari interval callback.
4. **Voice guidance dibuat non-blocking.** Error dari Speech Synthesis ditangani dan tidak seharusnya menghentikan alur UI/timer.
5. **Validasi data latihan kustom.** Nama dibatasi panjangnya dan durasi/putaran diberi batas aman.
6. **Data riwayat ditampilkan dengan escaping HTML.** Mengurangi risiko markup dari nama latihan tersimpan ditafsirkan sebagai HTML.
7. **Pemulihan data lokal.** Riwayat dan template kustom yang JSON-nya rusak tidak lagi langsung menggagalkan inisialisasi halaman.
8. **APK updater lebih defensif.** Memeriksa URL HTTPS dari GitHub, mencegah unduhan ganda, memakai tujuan unduhan app-specific yang sesuai, memeriksa status unduhan, memastikan file APK ada, dan mengembalikan error jika unduhan gagal.

## Temuan yang belum diubah (perlu tahap berikutnya)

### Prioritas tinggi — interval saat aplikasi di latar belakang

`TimerForegroundService` saat ini hanya menghitung mundur fase yang sedang aktif. Ketika mencapai nol, ticker berhenti dan service tidak memajukan antrean ke fase berikutnya. Perpindahan fase masih bergantung pada JavaScript di WebView. Jika Android menangguhkan WebView saat layar mati/aplikasi di latar belakang, transisi fase dan sesi lengkap belum dijamin berjalan.

**Rekomendasi:** pindahkan kepemilikan antrean fase (PREP/WORK/REST, putaran, pause/resume, dan penyelesaian sesi) ke satu state machine native. WebView menjadi UI/controller, bukan satu-satunya mesin waktu. Ini perlu dirancang dan diuji terpisah agar tidak mengubah perilaku timer yang sekarang sudah bekerja saat aplikasi terbuka.

### Prioritas menengah — akurasi interval saat WebView sibuk

Interval utama masih memakai `setInterval(..., 1000)` dan mengurangi sisa waktu satu detik per callback. Callback yang terlambat dapat membuat hitungan tertinggal. Ini tidak saya ubah dalam patch konservatif ini karena mesin interval adalah bagian yang sebelumnya dilaporkan stabil; perubahan timing perlu uji regresi khusus.

### Prioritas menengah — validasi sesi dan pengujian perangkat

Belum ada unit test untuk kombinasi PREP/WORK/REST, putaran satu/lebih, jeda, lanjut, skip fase, dan layar mati. Perlu uji manual pada beberapa versi Android dan perangkat dengan kebijakan battery optimization berbeda.

### Catatan build

ZIP ini tidak menyertakan folder `android/` atau Gradle wrapper; workflow GitHub Actions membuat platform Android saat pipeline berjalan. Karena itu build Gradle dan instalasi APK tidak dapat dikonfirmasi hanya dari pemeriksaan source lokal.

## Pemeriksaan yang dilakukan

- JavaScript inline: `node --check` lulus.
- File XML: parsing lulus.
- File JSON: parsing lulus.
- Build Gradle dan pengujian perangkat fisik: belum dilakukan.

## Batas perubahan

Tidak ada redesign UI, perubahan navigasi, penghapusan fitur, atau perubahan versi aplikasi pada manifest. Perubahan mesin interval utama dan service native sengaja ditunda sampai ada rencana migrasi state machine serta pengujian regresi yang memadai.
