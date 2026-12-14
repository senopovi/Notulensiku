#!/usr/bin/env bash
# Menyiapkan semua yang dibutuhkan sebelum build:
#  1) clone whisper.cpp & llama.cpp (versi terkunci) ke third_party/
#  2) unduh model AI ke app/src/main/assets/models/
#  3) membuat Gradle wrapper (butuh Gradle terpasang, atau skrip mengunduhnya)
set -euo pipefail
cd "$(dirname "$0")/.."

WHISPER_TAG="v1.9.6"
LLAMA_TAG="b6000"
MODELS_DIR="app/src/main/assets/models"

clone() { # url tag dir
  if [ ! -d "$3/.git" ] && [ ! -f "$3/CMakeLists.txt" ]; then
    git clone --depth 1 --branch "$2" "$1" "$3"
  else
    echo "[skip] $3 sudah ada"
  fi
}
mkdir -p third_party "$MODELS_DIR"
clone https://github.com/ggml-org/whisper.cpp "$WHISPER_TAG" third_party/whisper.cpp
clone https://github.com/ggml-org/llama.cpp  "$LLAMA_TAG"   third_party/llama.cpp

download() { # url file
  if [ -s "$MODELS_DIR/$2" ]; then echo "[skip] $2 sudah ada"; return; fi
  curl -L --fail --retry 3 -C - -o "$MODELS_DIR/$2.part" "$1"
  mv "$MODELS_DIR/$2.part" "$MODELS_DIR/$2"
}
download "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin" ggml-small-q5_1.bin
download "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf" qwen2.5-1.5b-instruct-q4_k_m.gguf

if [ ! -f gradlew ]; then
  if command -v gradle >/dev/null 2>&1; then
    gradle wrapper --gradle-version 8.9
  else
    curl -L --fail -o /tmp/gradle-8.9-bin.zip https://services.gradle.org/distributions/gradle-8.9-bin.zip
    unzip -q -o /tmp/gradle-8.9-bin.zip -d /tmp
    /tmp/gradle-8.9/bin/gradle wrapper --gradle-version 8.9
  fi
fi

ls -lh "$MODELS_DIR"
echo "Selesai. Pastikan local.properties berisi sdk.dir=... lalu jalankan ./gradlew assembleDebug"
