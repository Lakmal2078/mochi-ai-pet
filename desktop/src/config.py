from __future__ import annotations

import json
import os
import uuid
from dataclasses import asdict, dataclass
from pathlib import Path

CONFIG_DIR = Path.home() / ".config" / "mochi-ai-pet"
CONFIG_FILE = CONFIG_DIR / "config.json"
DB_FILE = CONFIG_DIR / "cache.sqlite"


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

    def ensure_device_id(self) -> str:
        if not self.device_id:
            self.device_id = f"linux-{uuid.uuid4().hex[:8]}"
        return self.device_id


def load_settings(path: Path = CONFIG_FILE) -> DesktopSettings:
    if path.exists():
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            valid = {k: v for k, v in raw.items() if k in DesktopSettings.__dataclass_fields__}
            settings = DesktopSettings(**valid)
            settings.ensure_device_id()
            return settings
        except (OSError, json.JSONDecodeError, TypeError):
            pass
    settings = DesktopSettings()
    settings.ensure_device_id()
    return settings


def save_settings(settings: DesktopSettings, path: Path = CONFIG_FILE) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(asdict(settings), ensure_ascii=False, indent=2), encoding="utf-8")
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
