# Mochi AI Pet — Shared Sync & Pet Pack Protocol (v1.2)

## 1. Pet Pack Format (Antigravity Pet v3 + Optional Extended Animations)

Every pet pack directory (or `.zip`) MUST contain the standard Antigravity Pet v3 base files:
- `pet.json`: Manifest describing pet metadata, personality, voice, care labels, and optional extended assets.
- `spritesheet.png`: `1536 × 2288` RGBA PNG (`8 columns × 11 rows`, `192 × 208` per cell).

Optional extensions (fully backward-compatible; standard v3 packs without these work unchanged):
- `thumbnailPath` (e.g. `"thumbnail.png"`): Dedicated preview thumbnail RGBA PNG.
- `extendedAnimationsPath` (e.g. `"animations.json"`): Metadata file enabling all 33 rich activity states.
- `animations/<state>.png`: Per-state deduplicated horizontal frame strips (`frameCount * cellWidth × cellHeight` RGBA PNG, transparent background).
- `personalitySi`: Optional Sinhala interaction messages map alongside English `personality`.
- `attribution` and `NOTICE`: Third-party copyright, license, provenance, and modification notices.

### 1.1 Standard Antigravity Pet v3 Row Mapping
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

### 1.2 Optional Extended Animation Metadata (`animations.json`, formatVersion `1`)

```json
{
  "formatVersion": 1,
  "source": "codepuff",
  "sourceCharacterId": "fox",
  "cellWidth": 144,
  "cellHeight": 136,
  "pixelScale": 2,
  "anchorX": 72,
  "anchorY": 120,
  "defaultState": "idle",
  "states": {
    "coding": {
      "sheet": "animations/coding.png",
      "frameCount": 8,
      "loop": true,
      "stillFrame": 1,
      "totalDurationMs": 4380,
      "frames": [
        { "index": 0, "durationMs": 170 },
        { "index": 1, "durationMs": 170 }
      ]
    }
  }
}
```

- **Deduplicated strips**: `frames` entries index into `0 .. frameCount-1` of the state's horizontal strip PNG, preserving exact per-frame `durationMs` without duplicating identical pixel frames.
- **One-shot vs looping**: When `loop` is `false` (`petted`, `giggle`, `delighted`, `hurt`, `morning`, `afternoon`, `evening`, `night`, `stretch`), playback holds on the final frame once `elapsedMs >= totalDurationMs`.
- **Reduced motion**: Renderers hold on `stillFrame`.
- **Pixel-art scaling**: When `pixelScale >= 1`, renderers disable bilinear filtering (nearest-neighbor scaling) so pixel art remains crisp.

### 1.3 Safe Archive Import Validation

Both Linux (`desktop/src/sprite_loader.py`) and Android (`android/.../data/PetStore.kt`) enforce:
- Max archive entries: `80`; max single file: `12 MB`; max total uncompressed bytes: `40 MB`.
- Strict path allowlist (`pet.json`, `spritesheet.png`, `thumbnail.png`, `animations.json`, `NOTICE`, `LICENSE`, `animations/[a-z0-9_-]+.png`).
- Rejection of path traversal (`..`), absolute paths, drive letters, NUL bytes, and zip symlinks.
- PNG `IHDR` verification for `spritesheet.png` (divisible by `8 × 11`, max `8192 × 8192`) and every referenced extended strip (`width == frameCount * cellWidth` and `height == cellHeight`).

## 2. Cloud Sync REST API Contract

All `/v1/*` routes require:
- `Authorization: Bearer <PET_SYNC_TOKEN>`
- `X-Device-Id: <android-... | linux-...>` (optional, defaults to `unknown`)

**Privacy invariant**: Local device activity, foreground application categories, idle history, and AI coding agent hook events are **never** included in cloud sync payloads.

### Endpoints
- `GET /health` -> `{ ok: true, service: "mochi-ai-pet-backend", version: "1.0.0" }`
- `GET /v1/sync?since=<epochMs>` -> `{ state, messages, memories, customPets, serverTime }`
- `POST /v1/state` -> Updates `pet_state` (last-write-wins via `updatedAt`)
- `POST /v1/chat` -> `{ message, clientMessageId?, deviceId?, language? }` -> Saves user message, calls Gemini (or offline fallback), saves assistant reply + extracted memory, returns `{ userMessage, assistantMessage, state, memoryAdded? }`
- `POST /v1/memories` -> Add/update a memory fact
- `DELETE /v1/memories/:id` -> Delete a memory fact
- `POST /v1/pets/upload` -> Upload a `.zip` pet pack to R2 + metadata in D1
- `GET /v1/pets/:id/download` -> Download a `.zip` pet pack from R2
