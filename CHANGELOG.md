# Changelog

All notable changes to **Mochi AI Pet** are documented in this file.

## [1.2.0] - 2027-01-02

### Added
- **Eight CodePuff Pixel-Art Companions** (`codepuff-classic`, `codepuff-alpha`, `codepuff-fox`, `codepuff-bot`, `codepuff-slime`, `codepuff-mage`, `codepuff-penny`, `codepuff-orange` / *Orange Critter*), keeping `mochi-cat` as the default companion and preserving all 9 existing pet packs.
- **Full 33-State Extended Animation Engine** across Linux Desktop and Android (264 visually distinct, multi-frame nearest-neighbor RGBA animations) alongside backward-compatible Antigravity Pet v3 `1536×2288` spritesheets and thumbnails.
- **Deterministic Asset-Generation Pipeline** (`scripts/generate_codepuff_packs.mjs`) reusing CodePuff's Apache-2.0 rendering APIs with pixel-perfect moving-part rotation and frame deduplication.
- **Shared-Architecture Pet State Machine** (`desktop/src/pet_state_machine.py` and `android/.../PetStateMachine.kt`) supporting priority tiers, persistent activity states, temporary reactions with restoration, tap escalation (`petted` → `giggle` → `delighted`), break reminders (`stretch`), configurable idle thresholds (`idle` → `bored` → `coffee` → `sleeping`), monotonic timing, and motion modes (`Full` / `Reduced` / `Disabled`).
- **Opt-In Local Activity Detection**:
  - Linux X11 (`xprop`/`xprintidle`) and Wayland (Hyprland/Sway with graceful degradation on restricted compositors), screen lock/unlock, battery/charging, and MPRIS media detection without root or keystroke/content capture.
  - Android persistent foreground app categorization (`coding`, `web`, `reading`, `coffee`, `waiting`, `running`) via opt-in Usage Access without Accessibility Service permissions.
- **Verified AI Coding Agent Hook Adapters**: Normalized `AgentEvent` interface and fail-open local hook bridge (`desktop/scripts/agent_hook.py`) supporting official lifecycle hooks for **Antigravity CLI (`agy`)**, **Claude Code**, and **OpenAI Codex**, plus local Android `ACTION_AGENT_EVENT` intent support.
- **33-State Animation Preview Gallery & Privacy Controls** in both Linux Desktop and Android Settings/Packs screens.
- **Hardened `.zip` Pet Pack Import/Export** validating entry count, byte limits, symlinks, path traversal, PNG `IHDR` headers, and extended animation strip dimensions.
- **Physical-Device Instrumentation Suite & GitHub Actions CI/Release Workflows** (`CodePuffDeviceTest.kt`, `scripts/run_physical_device_tests.sh`, `.github/workflows/ci.yml`, `.github/workflows/release.yml`).

### Security & Privacy
- Activity monitoring and AI coding agent hooks stay strictly on-device; prompts, file paths, commands, and outputs are never stored or synced to Firebase or Cloudflare Workers.
- Passive Android foreground app and device triggers never initiate cloud Firestore writes (`ActivityMapper.isLocalOnlyActivityTrigger`).
- Preserved full Apache License 2.0 text, upstream copyright, modification notices, and `NOTICE` disclosures for all CodePuff assets in `shared/pets/THIRD_PARTY_LICENSES.md` and per-pack `NOTICE` files.
