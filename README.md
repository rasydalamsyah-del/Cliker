# Cliker

Game clicker Android (Kotlin). Karakter anime di tengah layar dibuat dari 22 layer PNG
yang digerakkan lewat kode: napas, kedip, rambut bergoyang, dan reaksi saat diketuk.

## Cara main
- Ketuk karakter untuk dapat koin. Akan muncul hati dan koin.
- Tombol **Upgrade Ketukan** di bawah menambah koin per ketukan.
- Progres tersimpan otomatis di HP.

## Cara dapat APK (tanpa PC)
1. Buka tab **Actions** di repo ini.
2. Pilih build **Build APK** paling atas yang bertanda centang hijau.
3. Di bagian **Artifacts**, unduh **Cliker-apk** (berupa .zip).
4. Buka zip itu di HP, lalu pasang `app-debug.apk`.

Setiap kali kode di branch `main` berubah, APK baru dibuat otomatis.
Build juga bisa dijalankan manual lewat tombol **Run workflow**.

## Struktur
- `app/src/main/java/com/rudi/cliker/GameView.kt` — gambar, animasi, dan logika game.
- `app/src/main/assets/layers/` — layer karakter (dipotong dari kanvas 1024x1024).
- `.github/workflows/build-apk.yml` — build APK di GitHub Actions.

## Lisensi gambar
Karakter berasal dari "Live2D VTuber Practice Model — 23-Layer PSD & Aligned PNG Pack"
(dipisah dengan Unmerge), berlisensi CC0 1.0 Public Domain.
