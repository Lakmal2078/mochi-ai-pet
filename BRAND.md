# Mochi AI Pet brand guidelines

**Mochi AI Pet (මෝචි)** is a bilingual (Sinhala and English) multi-platform AI companion that lives on Linux desktops and Android devices with shared memory and mood sync. This document is the single source of truth for brand positioning, voice, mascot usage, and visual design tokens.

## Brand strategy

| Pillar | Definition |
| :--- | :--- |
| **Brand purpose** | Bring a warm, personal, bilingual AI companion to every screen so technical work and study feel less solitary. |
| **Brand values** | 1. **Warmth first**: friendly companionship over cold utility.<br>2. **Seamless continuity**: one pet, one memory, and one mood across Linux and Android.<br>3. **Privacy and choice**: user-controlled AI modes (Cloud Gemini, local Ollama, or offline fallback).<br>4. **Native language pride**: natural Sinhala, English, and Singlish conversation.<br>5. **Playful craft**: expressive sprite animations and uncluttered interfaces. |
| **Target audience** | Linux developers, students, bilingual Sinhala-English tech users, and Android users who enjoy cozy desktop and mobile companions. |
| **Positioning** | For Linux and Android users who want a personal AI companion across devices, Mochi AI Pet is a multi-platform AI pet system that speaks naturally in Sinhala and English. Unlike single-device desktop pets or text-only chat apps, Mochi syncs state, chat history, and memories via Cloudflare Workers, D1, and R2 while supporting local Ollama and offline fallback. |
| **Differentiation** | Cross-device continuity (Linux + Android), Hybrid AI (Gemini, Ollama, offline), native Sinhala and Singlish personality, and open Antigravity Pet v3 spritesheet pack support. |

## Brand storytelling

### Origin story

Long sessions in a Linux terminal or code editor often rely on AI tools trapped inside plain text boxes, and conversations reset the moment you switch to your phone. Mochi AI Pet was built to bridge that gap: a cheerful cream-and-pink anime cat that walks across your Linux desktop, cheers you on while coding, and follows you onto your Android screen with the same shared memories.

### Hero's journey (user as hero)

- **Hero**: The developer, student, or creator spending long hours across desktop and mobile screens.
- **Problem**: Repetitive screen time, fragmented AI chats across devices, and a lack of companions that speak natural Sinhala and English.
- **Inciting insight**: An AI companion does not need to stay inside a browser tab; it can be a lightweight, persistent presence that remembers you.
- **Mochi's role**: Guide and cheerleader, never the hero. Mochi encourages focus, reminds you to rest, and keeps the mood light.
- **Transformation**: A plain desktop and phone become a warm, personal workspace.

### Brand archetype

- **Primary**: **Caregiver** (warm, attentive, encouraging).
- **Secondary**: **Jester** (playful expressions like `Mrrp!`, `Nyaa!`, and `ฅ^•ﻌ•^ฅ`).

## Brand voice and tone

- **Voice**: Cozy, playful, warm, developer-friendly, and naturally bilingual (Sinhala and English).
- **Tone by context**:
  - **Pet chat and speech bubbles**: Short (1 to 3 sentences), friendly, expressive (`🐾`, `✨`, `💤`).
  - **Documentation and README**: Clear, direct, technically accurate, and welcoming.
  - **Offline and error states**: Reassuring and actionable (for example, explaining offline fallback instead of showing raw error codes).
- **Avoid**:
  - Corporate buzzwords: `revolutionize`, `synergy`, `enterprise-grade`, `streamline`, `disruptive`.
  - Cold robotic UI labels: `Executing query`, `User input processed`, `Database records`.
- **Preferred terms**:
  - Use **companion** or **යාළුවා** (instead of `bot` or `agent` in user-facing UI).
  - Use **memories** or **මතකයන්** (instead of `database records`).
  - Use **pet pack** (instead of `asset bundle`).
  - Use **Hybrid AI** when describing Cloud + Ollama + Offline support.

## Visual identity and design tokens

The **Sakura Mochi** palette is shared across the Linux PySide6 client (`desktop/src/chat_window.py`), the Android Jetpack Compose theme (`android/app/src/main/java/com/mochipet/MainActivity.kt`), and the default pet pack (`shared/pets/mochi-cat/pet.json`).

### Color tokens

| Token | Role | HEX | RGB |
| :--- | :--- | :--- | :--- |
| `--mochi-primary` | Primary CTA, user chat bubble, active tab | `#D96C8A` | `217, 108, 138` |
| `--mochi-primary-hover` | Button hover and pressed state | `#C25775` | `194, 87, 117` |
| `--mochi-blossom` | Mascot theme accent, primary border | `#F2B8C1` | `242, 184, 193` |
| `--mochi-peach` | Input border, warm secondary accent | `#E8B7A8` | `232, 183, 168` |
| `--mochi-bg` | Window and page background | `#FFFAF7` | `255, 250, 247` |
| `--mochi-surface` | Cards, chat view, input fields | `#FFFFFF` | `255, 255, 255` |
| `--mochi-surface-soft` | Pet chat bubble, soft badges, icon background | `#FFF0EC` | `255, 240, 236` |
| `--mochi-text-primary` | Primary headings and body text | `#493642` | `73, 54, 66` |
| `--mochi-text-muted` | Secondary labels, timestamps, placeholders | `#8B6571` | `139, 101, 113` |
| `--mochi-success` | Cloud sync succeeded, ready status | `#5FA882` | `95, 168, 130` |
| `--mochi-warning` | Offline mode, sleepy or low energy state | `#E09F5A` | `224, 159, 90` |
| `--mochi-error` | Sync failure, missing overlay permission | `#D65A65` | `214, 90, 101` |

### Typography tokens

| Role | Primary font | Sinhala fallback | Size and weight |
| :--- | :--- | :--- | :--- |
| **Display and wordmark** | `Fredoka` or `Quicksand` | `Noto Sans Sinhala` | `28-36px`, `700` |
| **Headings (H1-H3)** | `Plus Jakarta Sans` or `Nunito` | `Noto Sans Sinhala` | `18-24px`, `600-700` |
| **Body and chat** | `Inter` or system UI sans | `Noto Sans Sinhala` | `14-15px`, `400`, line-height `1.5` |
| **Code and protocol** | `JetBrains Mono` | None | `13px`, `500` |

### Spacing and corner radius

- **Base spacing unit**: `4px` (`4`, `8`, `12`, `16`, `24`, `32px`).
- **Border radius**:
  - Inputs and buttons: `8-10px`
  - Cards and chat bubbles: `12-16px`
  - Status pills and badges: `999px`

### Mascot and logo rules

- **Default mascot**: `mochi-cat` (`Mochi Cat (මෝචි)`), a cream-and-pink anime cat defined in `shared/pets/mochi-cat/pet.json` using the Antigravity Pet v3 spritesheet format (`1536x2288`, 8x11 grid). See `shared/protocol.md` for animation row mappings.
- **Primary lockup**: `mochi-cat` `idle` or `wave` frame paired with the rounded wordmark **Mochi AI Pet**.
- **Clear space**: Keep at least `25%` of the logo height clear on all sides.
- **Minimum size**: `24x24px` for face-only app icons and favicons; `48x48px` for full-body mascot placement.
- **Background pairing**: Place dark text (`#493642`) on `#FFFAF7` or `#FFFFFF` surfaces. Place white text (`#FFFFFF`) on `#D96C8A` or `#C25775` buttons.
- **Generated brand assets**:
  - App icon (`512x512`): `assets/brand/mochi-icon.png` (exported to Android `mipmap-*` launcher icons in `android/app/src/main/res/`).
  - GitHub social preview and README banner (`1280x640`): `assets/brand/social-banner.png`.

## Applying tokens across surfaces

- **Android (Jetpack Compose)**: Map `--mochi-primary`, `--mochi-text-muted`, `--mochi-bg`, `--mochi-surface`, and `--mochi-surface-soft` into `MochiAppTheme` in `android/app/src/main/java/com/mochipet/MainActivity.kt`.
- **Linux Desktop (PySide6)**: Apply the same palette in `desktop/src/chat_window.py` Qt stylesheets for dialog background, chat bubbles, borders, and primary buttons.
- **Slides and documents**: Use `#FFFAF7` as slide background, `#493642` for titles and body copy, `#D96C8A` for section accents, and `#FFF0EC` for callout boxes.
