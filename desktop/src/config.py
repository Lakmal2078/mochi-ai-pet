from __future__ import annotations

import json
import os
import uuid
from dataclasses import asdict, dataclass
from pathlib import Path

from .pet_state_machine import StateMachineConfig

CONFIG_DIR = Path.home() / ".config" / "mochi-ai-pet"
CONFIG_FILE = CONFIG_DIR / "config.json"
DB_FILE = CONFIG_DIR / "cache.sqlite"

VALID_ANIMATION_MODES = ("full", "reduced", "disabled")


@dataclass
class DesktopSettings:
    pet_name: str = "Mochi"
    active_pet_id: str = "mochi-cat"
    scale: float = 1.0
    always_on_top: bool = True
    auto_walk: bool = True
    ai_mode: str = "hybrid"  # hybrid | cloud | ollama | offline
    sync_server_url: str = ""
    sync_token: str = ""
    ollama_url: str = "http://127.0.0.1:11434/api/chat"
    ollama_model: str = "qwen2.5:3b"
    antigravity_pet_url: str = "http://127.0.0.1:47821"
    device_id: str = ""
    # Smart activity, AI agent reactions, motion, idle thresholds, and privacy (all local-only)
    smart_activity_reactions: bool = False
    ai_agent_reactions: bool = True
    break_reminder_enabled: bool = False
    break_reminder_minutes: int = 60
    animation_mode: str = "full"  # full | reduced | disabled
    idle_bored_minutes: int = 5
    idle_coffee_minutes: int = 10
    idle_sleeping_minutes: int = 15
    privacy_local_only_activity: bool = True

    def ensure_device_id(self) -> str:
        if not self.device_id:
            self.device_id = f"linux-{uuid.uuid4().hex[:8]}"
        return self.device_id

    def normalized(self) -> "DesktopSettings":
        self.scale = max(0.5, min(2.5, float(self.scale)))
        if self.animation_mode not in VALID_ANIMATION_MODES:
            self.animation_mode = "full"
        self.idle_bored_minutes = max(1, min(120, int(self.idle_bored_minutes)))
        self.idle_coffee_minutes = max(self.idle_bored_minutes + 1, min(180, int(self.idle_coffee_minutes)))
        self.idle_sleeping_minutes = max(self.idle_coffee_minutes + 1, min(240, int(self.idle_sleeping_minutes)))
        self.break_reminder_minutes = max(10, min(240, int(self.break_reminder_minutes)))
        # Activity data stays strictly local by design
        self.privacy_local_only_activity = True
        self.ensure_device_id()
        return self

    def to_state_machine_config(self) -> StateMachineConfig:
        self.normalized()
        return StateMachineConfig(
            bored_after_ms=self.idle_bored_minutes * 60_000,
            coffee_after_ms=self.idle_coffee_minutes * 60_000,
            sleeping_after_ms=self.idle_sleeping_minutes * 60_000,
            break_reminder_enabled=self.break_reminder_enabled,
            break_reminder_ms=self.break_reminder_minutes * 60_000,
            animation_mode=self.animation_mode,
            smart_activity_enabled=self.smart_activity_reactions,
            ai_agent_reactions_enabled=self.ai_agent_reactions,
        )


def load_settings(path: Path = CONFIG_FILE) -> DesktopSettings:
    if path.exists():
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            valid = {k: v for k, v in raw.items() if k in DesktopSettings.__dataclass_fields__}
            return DesktopSettings(**valid).normalized()
        except (OSError, json.JSONDecodeError, TypeError, ValueError):
            pass
    return DesktopSettings().normalized()


def save_settings(settings: DesktopSettings, path: Path = CONFIG_FILE) -> None:
    settings.normalized()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(asdict(settings), ensure_ascii=False, indent=2), encoding="utf-8")
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
