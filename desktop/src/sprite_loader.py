from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Tuple

COLS = 8
ROWS = 11
CELL_W = 192
CELL_H = 208

ACTION_ROWS: Dict[str, Tuple[int, int]] = {
    "idle": (0, 6),
    "walk_right": (1, 8),
    "walk_left": (2, 8),
    "wave": (3, 4),
    "jump": (4, 5),
    "blocked": (5, 8),
    "needs_input": (6, 6),
    "running": (7, 6),
    "ready": (8, 6),
}


@dataclass
class PetPack:
    id: str
    display_name: str
    description: str
    theme_color: str
    directory: Path
    spritesheet_path: Path


def default_pet_search_dirs() -> List[Path]:
    repo_shared = Path(__file__).resolve().parents[2] / "shared" / "pets"
    home_pets = Path.home() / ".antigravity-pet" / "pets"
    plugin_pets = Path.home() / ".gemini" / "config" / "plugins" / "antigravity-pet" / "pets"
    return [home_pets, repo_shared, plugin_pets]


def discover_pet_packs(search_dirs: Optional[List[Path]] = None) -> List[PetPack]:
    dirs = search_dirs if search_dirs is not None else default_pet_search_dirs()
    seen: Dict[str, PetPack] = {}
    for base in dirs:
        if not base.exists():
            continue
        for child in sorted(base.iterdir()):
            if not child.is_dir():
                continue
            manifest = child / "pet.json"
            if not manifest.exists():
                continue
            try:
                data = json.loads(manifest.read_text(encoding="utf-8"))
                pet_id = str(data.get("id") or child.name)
                sheet_name = str(data.get("spritesheetPath") or "spritesheet.png")
                sheet_path = child / sheet_name
                if not sheet_path.exists() or pet_id in seen:
                    continue
                seen[pet_id] = PetPack(
                    id=pet_id,
                    display_name=str(data.get("displayName") or pet_id),
                    description=str(data.get("description") or ""),
                    theme_color=str(data.get("themeColor") or "#F2B8C1"),
                    directory=child,
                    spritesheet_path=sheet_path,
                )
            except (OSError, json.JSONDecodeError):
                continue
    return list(seen.values())


def cell_rect(action: str, frame_index: int, sheet_width: int = COLS * CELL_W, sheet_height: int = ROWS * CELL_H) -> Tuple[int, int, int, int]:
    row, count = ACTION_ROWS.get(action, (0, 6))
    col = frame_index % count
    cw = sheet_width // COLS
    ch = sheet_height // ROWS
    return (col * cw, row * ch, cw, ch)
