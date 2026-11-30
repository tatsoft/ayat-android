# Ayat — Quran Android TV add-on

A Leanback module-card add-on for [CleanYourTV](https://cleanyour.tv): full Quran text,
configurable ayat rotation, Arabic + English gloss, and optional online audio from a
self-hosted `quran-audio` server.

## Features
- Full Quran (114 surahs) bundled in `app/src/main/assets/quran.json` — works offline
- Rotation by fixed timer, or by audio-clip length when online audio is enabled
- Switching ayat while audio plays stops the previous clip and starts the current one
- Remote keys: ‹/› ayat · CH± scroll · OK pause/resume · RED settings · BLUE audio

## Build
```sh
./gradlew assembleRelease
```
APK: `app/build/outputs/apk/release/app-release.apk`

## Local tafsir
See [docs/LOCAL_TAFSIR.md](docs/LOCAL_TAFSIR.md) for the offline Al-Amthal index, generation scripts and push instructions.

## Audio server
Default: `http://192.168.3.41:8100/ayatq/%04d/%03d.mp3` (see companion `quran-audio-web` repo).
