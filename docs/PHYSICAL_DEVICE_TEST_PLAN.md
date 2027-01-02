# Physical-Device & Pre-Release Verification Plan

Use this checklist and automated script to validate Mochi AI Pet `v1.2.0` on real hardware before publishing a release.

---

## 1. Automated Android Physical-Device Suite

Connect an Android device (`API 26+`) via USB with **USB Debugging** enabled, then run:

```bash
bash scripts/run_physical_device_tests.sh
```

What the script verifies automatically:
1. **`CodePuffDeviceTest` (`connectedDebugAndroidTest`)**:
   - Discovers all 17 bundled packs from APK assets (`mochi-cat` first).
   - Decodes real Android `Bitmap` thumbnails for all 17 packs.
   - Loads `ExtendedSpriteRenderer` and decodes real Android `Bitmap` frames across **all 264 character-state combinations**, asserting transparent backgrounds and distinct visual frames (`frame0 != nextFrame`).
   - Verifies `PetStore` settings round-trip and strict local-only privacy flags.
2. **Live Overlay & Agent Event Smoke Test**:
   - Installs `app-debug.apk`, starts `PetOverlayService`, dispatches real `ACTION_AGENT_EVENT` payloads (`coding`, `test`, `success`, `permission`, `disconnected`), and verifies `adb logcat` has zero crashes or unhandled exceptions.

---

## 2. Manual On-Device QA Checklist (Android)

- [ ] **Packs Tab**: Confirm all 17 companions render crisp thumbnails (`mochi-cat` default; CodePuff packs show `33 States` badge).
- [ ] **33-State Preview Gallery**: Select `Foxy` (`codepuff-fox`) and preview `coding`, `testing`, `error` (verify floating `404`), `delegating` (verify helpers), `coffee`, `sleeping`, `success`, `petted`, `stretch` — confirm smooth crisp nearest-neighbor pixel rendering.
- [ ] **Overlay Interactions**: Enable Floating Overlay, tap once (`petted`), tap rapidly (`giggle`/`delighted`), drag and shake (`hurt`/`dizzy`), long-press care menu.
- [ ] **Opt-In Smart Activity Reactions**: Enable Smart Activity Reactions in Settings → grant Usage Access → open Termux/Acode (`coding`), Chrome (`web`), Obsidian/Kindle (`reading`), Spotify (`coffee`) → confirm persistent animation stays active while in the app.
- [ ] **Motion & Privacy**: Switch Animation Mode to `Reduced` and `Disabled` and verify frame freezing; tap **Clear Local Activity State** and confirm overlay resets cleanly to idle.
- [ ] **Cloud Privacy Check**: Sign in to Firebase, switch foreground apps, and inspect Firestore `users/{uid}/pet/state` — confirm zero foreground app names, paths, commands, or activity telemetry exist.

---

## 3. Manual Linux Desktop QA Checklist

```bash
cd desktop
python3 -m pip install -r requirements.txt
python3 -m pytest -v
python3 run.py
```

- [ ] Verify all 17 companions appear in **Companions & Gallery** with thumbnails and working 33-state live preview.
- [ ] Test `.zip` export of `codepuff-fox` and re-import via **Import .zip**.
- [ ] Configure `desktop/scripts/agent_hook.py` in `.agents/hooks.json` (Antigravity CLI), Claude Code, or Codex, run a real test command (`python3 -m pytest`), and confirm `testing` → `success` transition.
- [ ] Inspect `~/.config/mochi-ai-pet/agent-events.jsonl` (`0600` perms) and confirm zero prompts, file paths, or command strings were stored.

---

## 4. Release Preparation

Once all CI checks and physical-device tests pass:
1. Review `git status` and commit changes cleanly.
2. Tag the release (e.g. `git tag v1.2.0`) and push the tag when ready — `.github/workflows/release.yml` runs the full CI suite first, builds the Android APK + Linux Desktop tarball + `SHA256SUMS.txt`, and creates a **draft** GitHub Release using `CHANGELOG.md`.
