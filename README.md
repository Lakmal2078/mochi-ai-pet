# Mochi AI Pet (මෝචි)

![Mochi AI Pet Banner](assets/brand/social-banner.png)

**Your warm, bilingual AI companion across Linux Desktop and Android.**

![Platform: Linux & Android](https://img.shields.io/badge/Platform-Linux%20%2B%20Android-D96C8A?style=flat-square)
![Backend: Cloudflare Workers](https://img.shields.io/badge/Backend-Cloudflare%20Workers%20%2B%20D1%20%2B%20R2-F2B8C1?style=flat-square&labelColor=493642)
![AI: Hybrid Gemini + Ollama](https://img.shields.io/badge/AI-Gemini%20%7C%20Ollama%20%7C%20Offline-FFF0EC?style=flat-square&labelColor=8B6571)
![Languages: Sinhala & English](https://img.shields.io/badge/Languages-Sinhala%20%2B%20English-5FA882?style=flat-square)

Mochi AI Pet is a multi-platform desktop and mobile companion featuring **Mochi Cat** (`mochi-cat`, default) plus 16 additional built-in companions — including 8 classic Antigravity Pet v3 characters and all **8 CodePuff pixel-art characters** (`Classic`, `Alpha`, `Foxy`, `Bot`, `Slime`, `Mage`, `Penny`, and `Orange Critter`) with full **33-state real-time activity animations**.

## Key features

- **17 Built-in Companions + 33-State Extended Animations**: Preserves all 9 existing Mochi/Antigravity Pet v3 packs and adds all 8 CodePuff pixel-art characters with 264 character-state animations (`idle`, `bored`, `coffee`, `sleeping`, `thinking`, `reading`, `searching`, `investigating`, `coding`, `running`, `git`, `mcp`, `testing`, `web`, `delegating`, `planning`, `success`, `error`, `permission`, `waiting`, `finished`, `tired`, `sad`, `disconnected`, `petted`, `giggle`, `delighted`, `morning`, `afternoon`, `evening`, `night`, `stretch`, `hurt`).
- **Smart Local Activity & AI Coding Agent Reactions**: Opt-in, local-only activity monitoring on Linux (X11/Wayland safe, zero root) and Android (`UsageStatsManager`), plus verified AI coding agent hook adapters for **Antigravity CLI (`agy`)**, **Claude Code**, and **OpenAI Codex**.
- **Cross-device continuity**: Shared pet state, conversation history, and memories powered by Firebase Firestore and Cloudflare Workers, D1, and R2 (`backend/`). Device activity and agent hook events stay 100% local.
- **Hybrid AI engine**: Supports Gemini cloud chat, Firebase AI Logic, local Ollama models, and built-in offline fallback replies in Sinhala, English, and Singlish.
- **Native Android app and floating overlay**: Built with Kotlin and Jetpack Compose, including a floating pet overlay, 33-state animation preview gallery, and quick mini-chat (`android/`).
- **Linux desktop companion**: Built with Python and PySide6, with desktop overlay roaming, companion selector & 33-state preview gallery, chat/settings window, and Antigravity Pet bridge (`desktop/`).
- **Open pet pack format**: Backward-compatible with Antigravity Pet v3 (`1536×2288`, 8×11 grid) plus optional `animations.json` extended strips, with hardened `.zip` import/export validation.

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
gradle testDebugUnitTest assembleDebug
```

APK output: `android/app/build/outputs/apk/debug/app-debug.apk`

### 3. Linux desktop client (Python + PySide6)

```bash
cd desktop
python3 -m pytest # or: python3 -m unittest discover -s tests -v
python3 run.py
```

### 4. Regenerating CodePuff pet packs

```bash
node scripts/generate_codepuff_packs.mjs --source /path/to/codepuff --out shared/pets
```

## Documentation

- [CodePuff Integration, Activity Monitoring & Agent Hooks](docs/CODEPUFF_INTEGRATION.md) - asset pipeline, 33-state mapping, X11/Wayland & Android activity detection, Antigravity/Claude/Codex hooks, privacy controls, and adding new characters.
- [Shared sync and pet pack protocol](shared/protocol.md) - Antigravity Pet v3 spritesheet layout, optional extended `animations.json` format, safe zip import rules, and Cloud Sync REST API contract.
- [Third-party licenses and attributions](shared/pets/THIRD_PARTY_LICENSES.md) - MIT (Antigravity Pet) and Apache 2.0 + NOTICE (CodePuff) disclosures.
- [Brand guidelines and design tokens](BRAND.md) - positioning, voice and tone, Sakura Mochi color tokens, typography, and mascot rules.
