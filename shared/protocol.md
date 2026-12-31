# Mochi AI Pet — Shared Sync & Pet Pack Protocol (v1.1)

## 1. Pet Pack Format (Antigravity Pet v3 Compatible)

Every pet pack directory (or `.zip`) contains:
- `pet.json`:
  ```json
  {
    "id": "mochi-cat",
    "displayName": "Mochi Cat (මෝචි)",
    "shortName": "Mochi",
    "species": "cat",
    "description": "Cheerful cream-and-pink anime desktop cat",
    "spriteVersionNumber": 3,
    "themeColor": "#F2B8C1",
    "walkSpeed": 4,
    "spritesheetPath": "spritesheet.png",
    "personality": {
      "role": "cheerful, gentle anime cat companion",
      "tap": ["Mrrp! ฅ^•ﻌ•^ฅ", "Nyaa~ හෙලෝ! ✨"],
      "pet": ["Purrr~ හරිම සතුටුයි! 💖"],
      "drag": ["Mew! මාව උස්සනවා! 🐾"],
      "dizzy": ["Mrrp... ඔළුව කැරකෙනවා! 😵‍💫"],
      "charging": ["චාජ් වෙනවා! ශක්තිය එනවා! ⚡"],
      "unplugged": ["චාජර් ගැලෙව්වා, යමු! 🔋"],
      "lowBattery": ["බැටරි අඩුයි! චාජ් කරන්න! 🪫"],
      "unlock": ["ආයුබෝවන්! නැවත ආවට සතුටුයි! ✨"],
      "music": ["සින්දු අහනවද? නියමයි! 🎵"],
      "coding": ["කෝඩ් කරනවද? ඔයාට පුළුවන්! 💻✨"],
      "gaming": ["Game time! දිනමු! 🎮✨"],
      "chatting": ["කාත් එක්කද chat කරන්නේ? 💬"],
      "offline": ["නෙට්වර්ක් නෑ වගේ 📡"],
      "online": ["නැවත Online! ✨"],
      "feed": ["රසයි! තව ඕනෙ! 🍙💖"],
      "sleep": ["Mmm... පොඩි නින්දක් 💤"]
    }
  }
  ```
  `shortName`, `species`, `walkSpeed`, and `personality` are optional extensions; standard Antigravity Pet v3 packs without them automatically fall back to defaults.
- `spritesheet.png`: `1536 × 2288` RGBA PNG (`8 columns × 11 rows`, `192 × 208` per cell).

### Animation Row Mapping
| Row | Action | Frames |
| :---: | :--- | :---: |
| 0 | `idle` | 6 |
| 1 | `walk_right` | 8 |
| 2 | `walk_left` | 8 |
| 3 | `wave` | 4 |
| 4 | `jump` | 5 |
| 5 | `blocked` / `dizzy` | 8 |
| 6 | `needs_input` | 6 |
| 7 | `running` / `working` | 6 |
| 8 | `ready` / `celebrate` | 6 |
| 9–10 | `look_directions` (16-way clockwise from East `0°`, `22.5°` per sector: sectors `0..7` on row 9, `8..15` on row 10) | 8 + 8 |

## 2. Cloud Sync REST API Contract

All `/v1/*` routes require:
- `Authorization: Bearer <PET_SYNC_TOKEN>`
- `X-Device-Id: <android-... | linux-...>` (optional, defaults to `unknown`)

### Endpoints
- `GET /health` -> `{ ok: true, service: "mochi-ai-pet-backend", version: "1.0.0" }`
- `GET /v1/sync?since=<epochMs>` -> `{ state, messages, memories, customPets, serverTime }`
- `POST /v1/state` -> Updates `pet_state` (last-write-wins via `updatedAt`)
- `POST /v1/chat` -> `{ message, clientMessageId?, deviceId?, language? }` -> Saves user message, calls Gemini (or offline fallback), saves assistant reply + extracted memory, returns `{ userMessage, assistantMessage, state, memoryAdded? }`
- `POST /v1/memories` -> Add/update a memory fact
- `DELETE /v1/memories/:id` -> Delete a memory fact
- `POST /v1/pets/upload` -> Upload a `.zip` pet pack to R2 + metadata in D1
- `GET /v1/pets/:id/download` -> Download a `.zip` pet pack from R2
