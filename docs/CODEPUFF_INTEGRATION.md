# CodePuff Characters & Real-Time Activity Engine Guide

This guide documents how Mochi AI Pet integrates all eight **CodePuff** pixel-art companions, 33 real-time activity animation states, opt-in local activity monitoring, and verified AI coding agent hooks across Linux Desktop and Android.

---

## 1. Integrated Characters

`mochi-cat` remains the default companion alongside the original 8 Antigravity Pet v3 packs. The 8 CodePuff packs live under `shared/pets/` with collision-safe IDs:

| Source ID | Mochi Pet ID | Display Name | Notes |
| --- | --- | --- | --- |
| `classic` | `codepuff-classic` | Classic | Fluffy lavender code cloud with headphones |
| `alpha` | `codepuff-alpha` | Alpha | Original sky-blue puff with sprout (drawn in code) |
| `fox` | `codepuff-fox` | Foxy | Explorer fox with goggles and floating 404 on errors |
| `bot` | `codepuff-bot` | Bot | Screen-faced robot with blinking antenna |
| `slime` | `codepuff-slime` | Slime | Glossy cobalt code slime with lucky star |
| `mage` | `codepuff-mage` | Mage | Tiny amethyst programming wizard with spellbook |
| `aquatic` | `codepuff-penny` | Penny | Deep-sea puffer with curly hair and swaying fin |
| `claude` | `codepuff-orange` | Orange Critter | Neutral name for unofficial fan pixel critter (not affiliated with Anthropic) |

Licensing, copyright, upstream `NOTICE`, and artwork provenance are documented in [shared/pets/THIRD_PARTY_LICENSES.md](../shared/pets/THIRD_PARTY_LICENSES.md).

---

## 2. Deterministic Asset-Generation Workflow

Assets are generated directly from CodePuff's Apache-2.0 rendering APIs (`animation()`, `frameAt()`, `drawScene()`, `buildPalette()`, `toRgba()`, `stageBounds()`, `partsOf()`) using zero external dependencies:

```bash
node scripts/generate_codepuff_packs.mjs \
  --source /root/external-repos/codepuff \
  --out shared/pets
```

What the generator produces for each character:
1. **`animations/<state>.png`** (33 files per character = 264 total):
   - Renders each frame on CodePuff's `72×68` pixel stage with transparent background.
   - Reproduces CodePuff's CSS moving-part rotations (`partsOf()`: Foxy's tail, Classic's curl, Bot's antenna, Mage's star, Penny's fin) using nearest-neighbor inverse rotation around each part's pivot.
   - Deduplicates identical frames via SHA-256 hash and scales by exact `2×` nearest-neighbor to `144×136` RGBA PNG horizontal strips (feet anchored at `(72, 120)`).
2. **`animations.json`**: Stores per-frame `index` + `durationMs`, `loop`, `stillFrame`, `cellWidth`, `cellHeight`, and anchor coordinates.
3. **`spritesheet.png`** (`1536×2288` RGBA PNG, 8×11 grid, `192×208` cells):
   - Full Antigravity Pet v3 compatibility including generated pixel-art walk-right/walk-left stride cycles (rows 1–2) and 16-way directional look poses (rows 9–10).
4. **`thumbnail.png`**: `144×136` RGBA PNG of the character's idle still frame.
5. **`pet.json` & `NOTICE`**: Distinct voice, special action, English `personality`, Sinhala `personalitySi`, and Apache-2.0 attribution/modification notice.

---

## 3. All 33 Animation States & v3 Fallbacks

| Category | States | Looping | v3 Fallback Action |
| --- | --- | :---: | --- |
| **Idle & Rest** | `idle`, `bored`, `coffee`, `sleeping` | Yes | `idle` |
| **AI & Dev Activities** | `thinking`, `planning`, `investigating` | Yes | `needs_input` |
| **AI & Dev Activities** | `reading`, `searching`, `coding`, `running`, `git`, `mcp`, `testing`, `web`, `delegating` | Yes | `running` |
| **Results & Status** | `success`, `finished` | Yes (timed window) | `ready` |
| **Results & Status** | `error`, `tired`, `sad` | Yes | `blocked` |
| **Results & Status** | `permission`, `waiting` | Yes | `needs_input` |
| **Results & Status** | `disconnected` | Yes | `idle` |
| **Interactions & Time** | `petted` | One-shot | `ready` |
| **Interactions & Time** | `giggle`, `delighted`, `stretch` | One-shot | `jump` |
| **Interactions & Time** | `morning`, `afternoon`, `evening` | One-shot | `wave` |
| **Interactions & Time** | `night` | One-shot | `idle` |
| **Interactions & Time** | `hurt` | One-shot | `blocked` |

### State Machine Priority Order (Linux & Android)

1. **Direct User Interactions** (`petted` → `giggle` → `delighted`, `hurt`) — temporary, returns to previous persistent activity on completion.
2. **Critical Agent Alerts** (`permission`, `error`) — verified approval waits and tool/test/model failures.
3. **Verified AI Agent Activities** (`testing`, `coding`, `git`, `mcp`, `investigating`, `reading`, `searching`, `running`, `web`, `delegating`, `planning`, `thinking`).
4. **Verified Agent Results** (`success` 4s, `finished` 5s).
5. **Greetings & Break Reminders** (`morning`, `afternoon`, `evening`, `night`, `stretch`).
6. **Local User Activity & Device Events** (coding editor, terminal, browser, doc reader, media, gaming, messaging, low battery, screen lock).
7. **Agent Waiting / Rest** (`waiting`, `tired`, `sad`).
8. **Configurable Idle Progression** (`0..5m` `idle` → `5..10m` `bored` → `10..15m` `coffee` → `>=15m` `sleeping`).
9. **Disconnected** (`disconnected`).

> **Honesty rule**: Passive OS application categorization (`source="user_activity"`) is rejected by the state machine if it attempts to emit verified agent-only states (`testing`, `success`, `error`, `permission`, `git`, `mcp`, `delegating`, `planning`, `investigating`, `finished`).

---

## 4. Activity Monitoring

### Linux Desktop (`desktop/src/activity_monitor.py`)
- **Opt-in** (`Smart Activity Reactions` toggle in Settings, off by default).
- **X11**: Queries active window `WM_CLASS` via `xprop` and idle duration via `xprintidle` / D-Bus.
- **Wayland**: Supports Hyprland (`hyprctl activewindow -j`) and Sway (`swaymsg -t get_tree`); on restricted compositors (e.g. GNOME/KDE Wayland), window detection is gracefully disabled while idle, screen lock, battery, media (MPRIS), and AI agent hooks continue working.
- **No root privileges**, **no keystroke logging**, **no screenshots**, **no window titles/contents**.

### Android (`overlay/AppUsageMonitor.kt`, `overlay/PetOverlayService.kt`)
- **Opt-in** via Android Usage Access (`UsageStatsManager`), no Accessibility Service permissions required.
- Categorizes foreground apps into `CODING`, `BROWSING`, `READING`, `MEDIA`, `GAMING`, and `MESSAGING` and keeps persistent context-aware states active while in the app.
- Reuses zero-permission device event listeners (charging, low battery, screen unlock greetings, headset/music, connectivity).

---

## 5. AI Coding Agent Adapter Configuration

Mochi provides a lightweight, fail-open local hook bridge (`desktop/scripts/agent_hook.py`) that reads official hook JSON on stdin, classifies tools strictly in memory (stripping prompts, commands, file paths, and outputs), appends a sanitized `AgentEvent` to `~/.config/mochi-ai-pet/agent-events.jsonl` (`0600`), and prints `{}` to stdout.

### Antigravity CLI (`agy`) — `.agents/hooks.json` or `~/.gemini/config/hooks.json`

```json
{
  "mochi-pet": {
    "SessionStart": [
      { "type": "command", "command": "python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent antigravity", "timeout": 5 }
    ],
    "PreInvocation": [
      { "type": "command", "command": "python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent antigravity", "timeout": 5 }
    ],
    "PreToolUse": [
      {
        "matcher": "*",
        "hooks": [
          { "type": "command", "command": "python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent antigravity", "timeout": 5 }
        ]
      }
    ],
    "PostToolUse": [
      {
        "matcher": "*",
        "hooks": [
          { "type": "command", "command": "python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent antigravity", "timeout": 5 }
        ]
      }
    ],
    "Stop": [
      { "type": "command", "command": "python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent antigravity", "timeout": 5 }
    ]
  }
}
```

### Claude Code — `~/.claude/settings.json` (`hooks`)

Configure `SessionStart`, `SessionEnd`, `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PostToolUseFailure`, `PermissionRequest`, `PermissionDenied`, `SubagentStart`, `SubagentStop`, `Stop`, and `StopFailure` to invoke:

```bash
python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent claude
```

### OpenAI Codex — `~/.codex/hooks.json`

Configure `SessionStart`, `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PermissionRequest`, `PreModelRequest`, `PostModelRequest`, `SubagentStart`, `SubagentStop`, `Stop`, `Interrupt`, and `SessionEnd` to invoke:

```bash
python3 /path/to/mochi-ai-pet/desktop/scripts/agent_hook.py --agent codex
```

*(In Codex, remember to review and trust hooks via `/hooks`.)*

### Android Local Agent Event Intent

Local on-device tools (e.g., Termux hook wrappers) can dispatch normalized JSON events directly to `PetOverlayService`:

```bash
am start-foreground-service -n com.mochipet/.overlay.PetOverlayService \
  -a com.mochipet.ACTION_AGENT_EVENT \
  --es extra_agent_event_json '{"agent":"claude","session_id":"s1","event_type":"tool_start","activity":"test"}'
```

---

## 6. Privacy Controls

- Device activity monitoring is **opt-in** and strictly **local-only**.
- AI agent hooks strip prompts, file paths, commands, and outputs in memory before writing opaque session IDs + activity categories to `~/.config/mochi-ai-pet/agent-events.jsonl` (`0600`).
- Neither Linux Desktop nor Android syncs raw activity history, app usage, paths, or agent events to Firebase or Cloudflare Workers.
- Use **Clear Local Activity State** in Settings (both Linux & Android) to wipe local activity state and the local event spool at any time.

---

## 7. Adding New Characters

1. Create a folder `shared/pets/<safe-id>/` (`^[a-z0-9][a-z0-9_-]{0,47}$`).
2. Add `pet.json` and an Antigravity Pet v3 compatible `spritesheet.png` (`1536×2288`, 8×11 grid).
3. Optionally add `thumbnail.png`, `animations.json`, and `animations/<state>.png` strips for any subset (or all 33) of the extended states.
4. Package into a `.zip` to import via the Desktop or Android UI, or commit under `shared/pets/` and add licensing details to `shared/pets/THIRD_PARTY_LICENSES.md`.
