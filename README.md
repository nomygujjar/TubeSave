# TubeSave — Simple Android YouTube Video Downloader

A clean, Material 3 Jetpack Compose Android phone app to download YouTube videos or MP3 audio from a YouTube link.

## Features
- **Paste or Share Link**: Paste any `youtube.com` / `youtu.be` / Shorts URL, or tap **Share → TubeSave** directly from the YouTube app.
- **Video Preview**: Fetches thumbnail, title, channel name, and video duration before downloading.
- **Format & Quality Presets**: Best MP4, 1080p, 720p, 480p, or Audio Only (MP3).
- **Live Progress & Cancel**: Displays real-time download progress, ETA, and a one-tap Cancel button.
- **Scoped Storage**: Saves downloads directly to `Downloads/TubeSave` via `MediaStore` (no storage permission prompts needed on Android 10+).
- **Built-in `yt-dlp` Updater**: Tap the update icon in the top bar to keep `yt-dlp` up to date.

## Requirements
- Android Studio (Ladybug / 2024.2+ recommended) with JDK 17 and Android SDK 35
- Android phone or emulator running Android 8.0 (API 26) or newer

## How to Build & Run
1. Open this folder (`YouTubeDownloader`) in **Android Studio**.
2. Let Gradle sync download dependencies (`youtubedl-android`, `ffmpeg`, Compose, Coil).
3. Connect an Android phone (USB debugging enabled) or start an Android Emulator.
4. Click **Run ▶** in Android Studio to install and launch **TubeSave**.
