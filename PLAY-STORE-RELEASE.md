# SetWaktu — Persiapan Google Play Store (v1.0.2)

## Perubahan dalam patch ini
- Menghapus plugin native yang mengunduh dan memulai pemasangan APK dari dalam aplikasi.
- Menghapus permission `REQUEST_INSTALL_PACKAGES`.
- Tombol pemeriksaan versi kini hanya menampilkan ketersediaan versi dan membuka halaman Google Play; tidak memasang APK dari sumber luar.
- `version.json` tidak lagi berisi URL APK; hanya versi dan URL listing Play Store.
- Workflow GitHub Actions membangun Android App Bundle (AAB) bertanda tangan dan APK release sebagai artefak.
- Identitas aplikasi `id.setwaktu.app`, desain, timer, dan layanan kontrol media dipertahankan.

## Sebelum mengunggah ke Play Console
1. Pastikan akun Play Console dan listing `id.setwaktu.app` sudah dibuat.
2. Pastikan signing key yang dikonfigurasi pada GitHub Actions adalah key yang benar. Jika memakai Play App Signing, ikuti alur upload key Google Play. Jangan mengganti key tanpa memahami konsekuensi migrasinya.
3. Pastikan `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, dan `ANDROID_KEY_PASSWORD` tersimpan sebagai GitHub Actions Secrets. Jangan memasukkan password ke repository.
4. Jalankan workflow dan ambil artefak `setwaktu-release-aab`. Upload AAB ke track Internal testing terlebih dahulu.
5. Uji instalasi dari Play Store Internal testing. Play Protect dapat memberi hasil berbeda untuk APK sideload dan instalasi dari Play Store.
6. Lengkapi deklarasi Data safety, App content, izin Notification Listener, dan deklarasi foreground service sesuai fungsi sebenarnya.

## Catatan penting
Patch ini menghapus jalur instalasi APK mandiri yang tidak sesuai dengan distribusi Google Play. Patch ini tidak menjamin Play Protect akan berhenti memberi peringatan. Google menyebut Notification Listener sebagai izin sensitif dalam konteks instalasi dari sumber internet; fitur kontrol media dipertahankan sesuai permintaan, sehingga perilaku izin tersebut harus dijelaskan secara transparan dan diminta dengan persetujuan pengguna.

Foreground service saat ini masih dideklarasikan sebagai `mediaPlayback`. Karena fungsi utamanya timer latihan, deklarasi tipe service perlu ditinjau dan diuji terhadap target SDK serta kebijakan Play Console sebelum produksi. Jangan mengubah tipe secara spekulatif tanpa uji perangkat.
