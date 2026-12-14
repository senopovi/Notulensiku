# Notulensi AI

Aplikasi Android notulensi rapat otomatis (Speech-to-Text + AI Summarizer) berbahasa Indonesia.
Kotlin 2.0 + Jetpack Compose (Material 3), Room, mode **Hybrid** (Online / 100% Offline).

| Fungsi | Online | Offline (dibundel di APK) |
|---|---|---|
| Speech-to-Text | Gemini `gemini-2.5-flash` (dengan diarisasi) atau OpenAI `whisper-1` | whisper.cpp + `ggml-small-q5_1.bin`, `language=id` |
| Rangkuman | Gemini `gemini-2.5-flash` atau OpenAI `gpt-4o-mini` | llama.cpp + `qwen2.5-1.5b-instruct-q4_k_m.gguf` |

## Struktur
```
app/        UI Compose, Room, repository hybrid, recorder service, exporter
whisper/    modul library: JNI whisper.cpp  (CMake terpisah)
llama/      modul library: JNI llama.cpp    (CMake terpisah)
third_party/  whisper.cpp & llama.cpp (diisi scripts/setup.sh)
```
whisper.cpp dan llama.cpp memakai salinan `ggml` masing-masing, sehingga dibangun sebagai
dua modul/`.so` terpisah dengan simbol ggml disembunyikan agar tidak bentrok.

## Build APK
Prasyarat: JDK 17, Android SDK (platform 35, build-tools, **NDK 27.0.12077973**, **CMake 3.22.1**), `git`, `curl`, ±6 GB disk.

```bash
export ANDROID_HOME=$HOME/Android/Sdk
yes | sdkmanager --licenses
sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
echo "sdk.dir=$ANDROID_HOME" > local.properties

./scripts/setup.sh                 # clone whisper.cpp/llama.cpp, unduh model (~1,3 GB), buat gradlew
./gradlew assembleDebug            # -> app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease          # -> app/build/outputs/apk/release/app-release.apk (ditandatangani kunci debug)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Catatan:
- APK ±1,4 GB (model tanpa kompresi via `androidResources.noCompress`). Hanya untuk sideload, bukan Google Play.
- Saat pertama dibuka, model disalin ke `filesDir/models` (butuh ±1,4 GB ruang tambahan).
- ABI: hanya `arm64-v8a`. Untuk emulator x86_64 tambahkan ABI di `abiFilters` ketiga `build.gradle.kts`.
- Rilis publik: ganti `signingConfig` release dengan keystore sendiri.
- API key diisi di **Pengaturan** (tersimpan terenkripsi).
- Konversi audio eksternal memakai `MediaExtractor`/`MediaCodec` bawaan Android (streaming, memori konstan);
  `ffmpeg-kit` sudah dihentikan pengembangannya sehingga sengaja tidak dipakai.
- Transkripsi dipotong per 5 menit agar aman dari OutOfMemoryError.
