# Mochi AI Pet — Multi-Platform AI Companion (Linux Desktop + Android)

A multi-platform AI desktop & mobile pet system featuring **Mochi Cat** (`mochi-cat`) with:
- **Shared Antigravity Pet v3 Spritesheet Format** (`1536×2288`, 8×11 grid)
- **Cloudflare Workers + D1 + R2 Backend** (`backend/`) for cross-device sync & Gemini AI chat
- **Native Android App + Floating Overlay** (`android/`) in Kotlin + Jetpack Compose
- **Linux Desktop Client + Antigravity Pet Bridge** (`desktop/`) in Python + PySide6

## Quick Start

### 1. Backend (Cloudflare Workers)
```bash
cd backend
npm install
npm test
npx wrangler dev
```

### 2. Android App (Kotlin + Jetpack Compose)
```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```
APK output: `android/app/build/outputs/apk/debug/app-debug.apk`

### 3. Linux Desktop Client (Python PySide6)
```bash
cd desktop
python3 -m pytest
python3 run.py
```
