import io
import json
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

from src.activity_monitor import LinuxActivityMonitor, classify_app_name, detect_session_type
from src.agent_events import (
    AgentEventReducer,
    AgentEventSpool,
    classify_tool,
    normalize_antigravity_hook,
    normalize_claude_hook,
    normalize_codex_hook,
)
from src.config import DesktopSettings, load_settings, save_settings
from src.pet_state_machine import (
    ALL_33_STATES,
    ONE_SHOT_STATES,
    ActivityEvent,
    PetStateMachine,
    StateMachineConfig,
)
from src.sprite_loader import (
    discover_pet_packs,
    export_pet_pack_zip,
    import_pet_pack_zip,
    read_png_dimensions,
)

EXPECTED_EXISTING_PETS = {
    "mochi-cat",
    "shiba-dog",
    "cyber-fox",
    "pixel-dragon",
    "astro-bot",
    "byte-ghost",
    "shadow-cat",
    "android-bugdroid",
    "flutter-dash",
}

EXPECTED_CODEPUFF_PETS = {
    "codepuff-classic": "Classic",
    "codepuff-alpha": "Alpha",
    "codepuff-fox": "Foxy",
    "codepuff-bot": "Bot",
    "codepuff-slime": "Slime",
    "codepuff-mage": "Mage",
    "codepuff-penny": "Penny",
    "codepuff-orange": "Orange Critter",
}


class CodePuffDesktopIntegrationTests(unittest.TestCase):
    def test_discover_all_17_packs_with_mochi_cat_default(self):
        repo_shared = Path(__file__).resolve().parents[2] / "shared" / "pets"
        packs = discover_pet_packs([repo_shared])
        self.assertEqual(len(packs), 17)
        self.assertEqual(packs[0].id, "mochi-cat")

        by_id = {p.id: p for p in packs}
        for existing_id in EXPECTED_EXISTING_PETS:
            self.assertIn(existing_id, by_id)
        for cp_id, expected_name in EXPECTED_CODEPUFF_PETS.items():
            self.assertIn(cp_id, by_id)
            self.assertEqual(by_id[cp_id].display_name, expected_name)
            self.assertIsNotNone(by_id[cp_id].thumbnail_path)
            self.assertTrue(by_id[cp_id].supports_extended_states)
            self.assertIsNotNone(by_id[cp_id].attribution)
            self.assertEqual(by_id[cp_id].attribution.get("license"), "Apache-2.0")
            self.assertTrue((by_id[cp_id].directory / "NOTICE").is_file())
            self.assertTrue(bool(by_id[cp_id].personality_si))

    def test_all_264_character_state_mappings_and_frame_timing(self):
        repo_shared = Path(__file__).resolve().parents[2] / "shared" / "pets"
        packs = {p.id: p for p in discover_pet_packs([repo_shared])}

        mapped_count = 0
        for cp_id in EXPECTED_CODEPUFF_PETS:
            pack = packs[cp_id]
            self.assertEqual(read_png_dimensions(pack.spritesheet_path), (1536, 2288))
            ext = pack.extended_animations
            self.assertIsNotNone(ext)
            self.assertEqual(len(ext.states), 33)

            for state in ALL_33_STATES:
                self.assertTrue(ext.has_state(state), f"{cp_id} missing {state}")
                st = ext.states[state]
                self.assertEqual(read_png_dimensions(st.sheet_path), (st.frame_count * ext.cell_width, ext.cell_height))

                # Normal stepping
                path0, rect0, delay0 = ext.frame_at(state, elapsed_ms=0, reduced_motion=False)
                self.assertEqual(path0, st.sheet_path)
                self.assertEqual(rect0[2:], (ext.cell_width, ext.cell_height))
                self.assertGreaterEqual(delay0, 16)

                # Reduced motion locks to stillFrame
                _, rect_still, _ = ext.frame_at(state, elapsed_ms=99999, reduced_motion=True)
                self.assertEqual(rect_still[0], st.still_frame * ext.cell_width)

                # One-shot holds final frame; looping wraps around
                if state in ONE_SHOT_STATES:
                    self.assertFalse(st.loop)
                    _, rect_end, _ = ext.frame_at(state, elapsed_ms=st.total_duration_ms + 5000, reduced_motion=False)
                    self.assertEqual(rect_end[0], st.frames[-1].index * ext.cell_width)
                else:
                    self.assertTrue(st.loop)
                    _, rect_wrap, _ = ext.frame_at(state, elapsed_ms=st.total_duration_ms, reduced_motion=False)
                    self.assertEqual(rect_wrap[0], st.frames[0].index * ext.cell_width)
                mapped_count += 1

        self.assertEqual(mapped_count, 264)

    def test_state_machine_priorities_idle_thresholds_break_and_honesty(self):
        cfg = StateMachineConfig(
            bored_after_ms=5 * 60_000,
            coffee_after_ms=10 * 60_000,
            sleeping_after_ms=15 * 60_000,
            break_reminder_enabled=True,
            break_reminder_ms=60 * 60_000,
            default_debounce_ms=0,
            smart_activity_enabled=True,
            ai_agent_reactions_enabled=True,
        )
        sm = PetStateMachine(cfg, now_ms=0)

        # Idle progression
        self.assertEqual(sm.evaluate(now_ms=60_000).state, "idle")
        self.assertEqual(sm.evaluate(now_ms=5 * 60_000).state, "bored")
        self.assertEqual(sm.evaluate(now_ms=10 * 60_000).state, "coffee")
        self.assertEqual(sm.evaluate(now_ms=15 * 60_000).state, "sleeping")

        # Return greeting
        greet = sm.notify_user_returned(hour_of_day=19, now_ms=16 * 60_000)
        self.assertEqual(greet.state, "evening")

        # Passive user_activity CANNOT fake verified agent states
        t = 17 * 60_000
        self.assertFalse(sm.push_event(ActivityEvent(state="success", source="user_activity"), now_ms=t))
        self.assertFalse(sm.push_event(ActivityEvent(state="testing", source="user_activity"), now_ms=t))
        self.assertFalse(sm.push_event(ActivityEvent(state="error", source="user_activity"), now_ms=t))

        # Persistent activity + interruption + return
        self.assertTrue(sm.push_event(ActivityEvent(state="coding", source="user_activity", persistent=True), now_ms=t))
        self.assertEqual(sm.evaluate(now_ms=t).state, "coding")

        # Interaction interrupts and escalates petted -> giggle -> delighted
        self.assertEqual(sm.record_user_interaction("pet", now_ms=t + 100).state, "petted")
        self.assertEqual(sm.record_user_interaction("pet", now_ms=t + 300).state, "giggle")
        for step in (500, 700, 900):
            snap = sm.record_user_interaction("pet", now_ms=t + step)
        self.assertEqual(snap.state, "delighted")

        # Returns to persistent coding after temporary reaction finishes
        self.assertEqual(sm.evaluate(now_ms=t + 4000).state, "coding")

        # Agent critical error overrides passive user_activity
        self.assertTrue(sm.push_event(ActivityEvent(state="error", source="agent", persistent=False, duration_ms=6000), now_ms=t + 5000))
        self.assertEqual(sm.evaluate(now_ms=t + 5000).state, "error")
        self.assertEqual(sm.evaluate(now_ms=t + 12000).state, "coding")

        # Break reminder fires after continuous active work (periodic activity prevents idle sleep)
        sm2 = PetStateMachine(cfg, now_ms=0)
        for minute in range(0, 61, 4):
            sm2.push_event(
                ActivityEvent(state="coding", source="user_activity", persistent=True),
                now_ms=minute * 60_000 + 1000,
            )
        self.assertEqual(sm2.evaluate(now_ms=60 * 60_000 + 2000).state, "stretch")

    def test_activity_monitor_classification_wayland_graceful_and_battery(self):
        self.assertEqual(classify_app_name("code"), ("ide", "coding"))
        self.assertEqual(classify_app_name("kitty"), ("terminal", "running"))
        self.assertEqual(classify_app_name("firefox"), ("browser", "web"))
        self.assertEqual(classify_app_name("okular"), ("docs", "reading"))
        self.assertEqual(classify_app_name("spotify"), ("media", "coffee"))
        self.assertEqual(classify_app_name("steam"), ("gaming", "running"))
        self.assertEqual(classify_app_name("TelegramDesktop"), ("messaging", "waiting"))
        self.assertIsNone(classify_app_name("mochi-ai-pet"))

        self.assertEqual(detect_session_type({"XDG_SESSION_TYPE": "wayland"}), "wayland")
        self.assertEqual(detect_session_type({"DISPLAY": ":0"}), "x11")
        self.assertEqual(detect_session_type({}), "headless")

        # Restricted Wayland session degrades gracefully without throwing
        with tempfile.TemporaryDirectory() as tmp:
            bat = Path(tmp) / "BAT0"
            bat.mkdir()
            (bat / "capacity").write_text("12", encoding="utf-8")
            (bat / "status").write_text("Discharging", encoding="utf-8")

            mon = LinuxActivityMonitor(
                env={"XDG_SESSION_TYPE": "wayland", "WAYLAND_DISPLAY": "wayland-0"},
                power_supply_dir=Path(tmp),
            )
            self.assertFalse(mon.capabilities.window_detection)
            self.assertTrue(mon.capabilities.battery_detection)
            self.assertIsNone(mon.get_active_app_class())
            events, _, _ = mon.poll_events(now_ms=1000)
            self.assertTrue(any(e.state == "tired" and e.source == "device" for e in events))

    def test_agent_adapters_antigravity_claude_codex_and_privacy_spool(self):
        # Antigravity CLI camelCase hooks
        agy_test_start = normalize_antigravity_hook(
            {
                "hookEventName": "PreToolUse",
                "conversationId": "conv-secret-123",
                "toolCall": {"id": "t1", "name": "run_command", "args": {"CommandLine": "python3 -m pytest /secret/path"}},
            },
            now_ms=1000,
        )
        self.assertEqual(agy_test_start.agent, "antigravity")
        self.assertEqual(agy_test_start.activity, "test")

        agy_test_pass = normalize_antigravity_hook(
            {
                "hookEventName": "PostToolUse",
                "conversationId": "conv-secret-123",
                "toolCall": {"id": "t1", "name": "run_command", "args": {"CommandLine": "python3 -m pytest /secret/path"}},
            },
            now_ms=2000,
        )
        self.assertEqual(agy_test_pass.test_verdict, "pass")

        # Piped test command must NOT report pass
        agy_piped = normalize_antigravity_hook(
            {
                "hookEventName": "PostToolUse",
                "conversationId": "conv-secret-123",
                "toolCall": {"id": "t2", "name": "run_command", "args": {"CommandLine": "pytest | tail -n 5"}},
            },
            now_ms=2500,
        )
        self.assertEqual(agy_piped.test_verdict, "unknown")

        # Claude Code hooks + failure + investigating + disconnect
        reducer = AgentEventReducer()
        cl_fail = normalize_claude_hook(
            {
                "hook_event_name": "PostToolUseFailure",
                "session_id": "s-claude",
                "tool_name": "Bash",
                "tool_input": {"command": "npm test"},
                "error": "exit code 1",
            },
            now_ms=3000,
        )
        self.assertEqual(cl_fail.test_verdict, "fail")
        ev_err = reducer.apply(cl_fail, now_ms=3000)
        self.assertEqual(ev_err.state, "error")

        cl_read = normalize_claude_hook(
            {
                "hook_event_name": "PreToolUse",
                "session_id": "s-claude",
                "tool_name": "Read",
                "tool_input": {"file_path": "/home/user/secret.py"},
            },
            now_ms=4000,
        )
        ev_inv = reducer.apply(cl_read, now_ms=4000)
        self.assertEqual(ev_inv.state, "investigating")

        # Codex hooks + SessionEnd -> disconnected
        cx_end = normalize_codex_hook(
            {"hook_event_name": "SessionEnd", "session_id": "s-codex"},
            now_ms=5000,
        )
        self.assertEqual(reducer.apply(cx_end, now_ms=5000).state, "disconnected")

        # Full state-machine flow: testing -> success (4s) -> waiting
        sm_agent = PetStateMachine(StateMachineConfig(ai_agent_reactions_enabled=True, default_debounce_ms=0), now_ms=0)
        sm_agent.push_event(reducer.apply(agy_test_start, now_ms=1000), now_ms=1000)
        self.assertEqual(sm_agent.evaluate(now_ms=1000).state, "testing")
        sm_agent.push_event(reducer.apply(agy_test_pass, now_ms=2000), now_ms=2000)
        self.assertEqual(sm_agent.evaluate(now_ms=2000).state, "success")
        self.assertEqual(sm_agent.evaluate(now_ms=6500).state, "waiting")

        # Wrapped shell command (`bash -lc "pytest"` / `bash -lc "git commit -m x"`) is classified accurately
        wrapped_test = classify_tool("run_command", {"CommandLine": "bash -lc 'python3 -m pytest'"})
        self.assertTrue(wrapped_test["test"])
        self.assertEqual(wrapped_test["act"], "test")
        wrapped_git = classify_tool("Bash", {"command": 'bash -lc "git commit -m fix"'})
        self.assertTrue(wrapped_git["commit"])
        self.assertEqual(wrapped_git["act"], "git")

    def test_264_animations_are_visually_distinct_and_animated(self):
        """Audit invariant: every one of the 264 character-state animations has >=2 distinct frames and zero collapsed states."""
        import hashlib
        from PIL import Image

        repo_shared = Path(__file__).resolve().parents[2] / "shared" / "pets"
        packs = {p.id: p for p in discover_pet_packs([repo_shared])}
        cross_char: dict[str, set[str]] = {st: set() for st in ALL_33_STATES}

        for cp_id in EXPECTED_CODEPUFF_PETS:
            ext = packs[cp_id].extended_animations
            self.assertIsNotNone(ext)
            per_char_digests: set[str] = set()
            for state in ALL_33_STATES:
                st = ext.states[state]
                img = Image.open(st.sheet_path).convert("RGBA")
                cw, ch = ext.cell_width, ext.cell_height
                distinct_frames = set()
                for i in range(st.frame_count):
                    frame_bytes = img.crop((i * cw, 0, (i + 1) * cw, ch)).tobytes()
                    distinct_frames.add(hashlib.sha256(frame_bytes).hexdigest())
                self.assertGreaterEqual(len(distinct_frames), 2, f"{cp_id}/{state} must animate (>=2 visual frames)")

                timeline_sig = hashlib.sha256(
                    img.tobytes() + json.dumps([(f.index, f.duration_ms) for f in st.frames]).encode() + str(st.loop).encode()
                ).hexdigest()
                self.assertNotIn(timeline_sig, per_char_digests, f"Collapsed duplicate state in {cp_id}: {state}")
                per_char_digests.add(timeline_sig)
                cross_char[state].add(timeline_sig)

        for state, digests in cross_char.items():
            self.assertEqual(len(digests), 8, f"Expected 8 distinct character visuals for state {state}")

    def test_cloud_sync_never_transmits_local_activity_or_agent_data(self):
        """Privacy audit: HybridSyncClient payloads contain only chat messages, never activity/agent telemetry."""
        from src.sync_client import HybridSyncClient, LocalCacheDB

        captured_payloads: list[dict] = []

        class _MockResp:
            status = 200
            def __enter__(self): return self
            def __exit__(self, *a): return False
            def read(self): return b"{}"

        def _fake_urlopen(req, timeout=10):
            if req.data:
                captured_payloads.append(json.loads(req.data.decode("utf-8")))
            return _MockResp()

        with tempfile.TemporaryDirectory() as tmp:
            import urllib.request
            settings = DesktopSettings(
                sync_server_url="https://example.workers.dev",
                sync_token="tok-test",
                smart_activity_reactions=True,
                ai_agent_reactions=True,
            )
            cache = LocalCacheDB(Path(tmp) / "cache.sqlite")
            cache.save_message("m1", "user", "hello", None, "linux-1")
            client = HybridSyncClient(settings, cache=cache)

            orig = urllib.request.urlopen
            urllib.request.urlopen = _fake_urlopen
            try:
                self.assertTrue(client.push_offline_messages())
            finally:
                urllib.request.urlopen = orig

            self.assertEqual(len(captured_payloads), 1)
            payload_str = json.dumps(captured_payloads[0]).lower()
            for forbidden in ("activity", "wm_class", "agent_event", "tool_name", "command", "file_path", "usage"):
                self.assertNotIn(forbidden, payload_str)

        # Privacy check on spool + agent_hook.py CLI
        with tempfile.TemporaryDirectory() as tmp:
            spool_path = Path(tmp) / "events.jsonl"
            hook_script = Path(__file__).resolve().parents[1] / "scripts" / "agent_hook.py"
            sentinel = "TOP_SECRET_PROMPT_OR_PATH_999"
            payload = json.dumps({
                "hookEventName": "PreToolUse",
                "conversationId": "c1",
                "lastUserInput": sentinel,
                "toolCall": {"id": "t1", "name": "edit_file", "args": {"Path": f"/tmp/{sentinel}.py"}},
            })
            proc = subprocess.run(
                [sys.executable, str(hook_script), "--agent", "antigravity", "--spool", str(spool_path)],
                input=payload,
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertEqual(proc.stdout.strip(), "{}")
            raw_spool = spool_path.read_text(encoding="utf-8")
            self.assertNotIn(sentinel, raw_spool)
            polled = AgentEventSpool(spool_path).poll_new()
            self.assertEqual(len(polled), 1)
            self.assertEqual(polled[0].activity, "edit")

    def test_zip_import_export_security_and_compatibility(self):
        repo_shared = Path(__file__).resolve().parents[2] / "shared" / "pets"
        packs = {p.id: p for p in discover_pet_packs([repo_shared])}

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)

            # 1. Export & re-import extended CodePuff pack
            fox_zip = export_pet_pack_zip(packs["codepuff-fox"], tmp_path / "fox.zip")
            imported_fox = import_pet_pack_zip(fox_zip, tmp_path / "imported")
            self.assertEqual(imported_fox.id, "codepuff-fox")
            self.assertTrue(imported_fox.supports_extended_states)
            self.assertEqual(len(imported_fox.extended_animations.states), 33)

            # 2. Export & re-import classic v3 pack (backward compatibility)
            mochi_zip = export_pet_pack_zip(packs["mochi-cat"], tmp_path / "mochi.zip")
            imported_mochi = import_pet_pack_zip(mochi_zip, tmp_path / "imported")
            self.assertEqual(imported_mochi.id, "mochi-cat")
            self.assertFalse(imported_mochi.supports_extended_states)

            # 3. Reject path traversal zip
            traversal_zip = tmp_path / "evil.zip"
            with zipfile.ZipFile(traversal_zip, "w") as zf:
                zf.writestr("../escape.txt", "bad")
            with self.assertRaises(ValueError):
                import_pet_pack_zip(traversal_zip, tmp_path / "imported")

            # 4. Reject invalid PNG header
            bad_png_zip = tmp_path / "bad_png.zip"
            with zipfile.ZipFile(bad_png_zip, "w") as zf:
                zf.writestr("pet.json", json.dumps({"id": "bad-pet"}))
                zf.writestr("spritesheet.png", b"NOT_A_PNG_FILE_AT_ALL")
            with self.assertRaises(ValueError):
                import_pet_pack_zip(bad_png_zip, tmp_path / "imported")

    def test_settings_roundtrip_and_idle_normalization(self):
        with tempfile.TemporaryDirectory() as tmp:
            cfg_file = Path(tmp) / "config.json"
            s = DesktopSettings(
                smart_activity_reactions=True,
                ai_agent_reactions=True,
                break_reminder_enabled=True,
                animation_mode="reduced",
                idle_bored_minutes=10,
                idle_coffee_minutes=5,  # invalid <= bored, should normalize
                idle_sleeping_minutes=3,
            )
            save_settings(s, cfg_file)
            loaded = load_settings(cfg_file)
            self.assertTrue(loaded.smart_activity_reactions)
            self.assertEqual(loaded.animation_mode, "reduced")
            self.assertGreater(loaded.idle_coffee_minutes, loaded.idle_bored_minutes)
            self.assertGreater(loaded.idle_sleeping_minutes, loaded.idle_coffee_minutes)


if __name__ == "__main__":
    unittest.main()
