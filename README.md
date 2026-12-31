# Mochi AI Pet (මෝචි)

![Mochi AI Pet Banner](assets/brand/social-banner.png)

**Your warm, bilingual AI companion across Linux Desktop and Android.**

![Platform: Linux & Android](https://img.shields.io/badge/Platform-Linux%20%2B%20Android-D96C8A?style=flat-square)
![Backend: Cloudflare Workers](https://img.shields.io/badge/Backend-Cloudflare%20Workers%20%2B%20D1%20%2B%20R2-F2B8C1?style=flat-square&labelColor=493642)
![AI: Hybrid Gemini + Ollama](https://img.shields.io/badge/AI-Gemini%20%7C%20Ollama%20%7C%20Offline-FFF0EC?style=flat-square&labelColor=8B6571)
![Languages: Sinhala & English](https://img.shields.io/badge/Languages-Sinhala%20%2B%20English-5FA882?style=flat-square)

Mochi AI Pet is a multi-platform desktop and mobile companion featuring **Mochi Cat** (`mochi-cat`). Mochi walks across your Linux desktop and Android screen, chats naturally in Sinhala, English, or Singlish, and syncs mood, chat history, and personal memories across devices.

## Key features

- **Cross-device continuity**: Shared pet state, conversation history, and memories powered by Cloudflare Workers, D1, and R2 (`backend/`).
- **Hybrid AI engine**: Supports Gemini cloud chat, local Ollama models, and built-in offline fallback replies (`backend/src/personality.ts`).
- **Native Android app and floating overlay**: Built with Kotlin and Jetpack Compose, including a floating pet overlay and quick mini-chat (`android/`).
- **Linux desktop companion**: Built with Python and PySide6, with desktop overlay roaming, chat/settings window, and Antigravity Pet bridge (`desktop/`).
- **Open pet pack format**: Uses the Antigravity Pet v3 spritesheet format (`1536x2288`, 8x11 grid) in `shared/pets/mochi-cat/`.

## Quick start

### 1. Backend (Cloudflare Workers)

```bash
cd backend
npm install
npm test
npx wrangler dev
```

### 2. Android app (Kotlin + Jetpack Compose)

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

APK output: `android/app/build/outputs/apk/debug/app-debug.apk`

### 3. Linux desktop client (Python + PySide6)

```bash
cd desktop
python3 -m pytest
python3 run.py
```

## Documentation

- [Brand guidelines and design tokens](BRAND.md) - positioning, voice and tone, Sakura Mochi color tokens, typography, and mascot rules.
- [Shared sync and pet pack protocol](shared/protocol.md) - Antigravity Pet v3 spritesheet layout and Cloud Sync REST API contract.
- [Security notes](SECURITY.md) - Current authentication boundary, secret handling, and multi-user production requirements.
