from __future__ import annotations

import json
import re
import struct
import zipfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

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

MAX_ZIP_ENTRIES = 80
MAX_ZIP_TOTAL_BYTES = 40 * 1024 * 1024
MAX_ZIP_SINGLE_FILE_BYTES = 12 * 1024 * 1024
MAX_SHEET_DIMENSION = 8192
MAX_EXT_CELL_DIM = 1024
SAFE_PET_ID_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,47}$")
SAFE_ANIM_FILE_RE = re.compile(r"^animations/[a-z0-9_-]{1,40}\.png$")


@dataclass(frozen=True)
class ExtendedFrame:
    index: int
    duration_ms: int


@dataclass(frozen=True)
class ExtendedStateAnim:
    state: str
    sheet_path: Path
    frame_count: int
    loop: bool
    still_frame: int
    total_duration_ms: int
    frames: Tuple[ExtendedFrame, ...]


@dataclass(frozen=True)
class ExtendedAnimationSet:
    format_version: int
    cell_width: int
    cell_height: int
    pixel_scale: int
    anchor_x: int
    anchor_y: int
    default_state: str
    states: Dict[str, ExtendedStateAnim]

    def has_state(self, state: str) -> bool:
        return state in self.states

    def state_names(self) -> List[str]:
        return list(self.states.keys())

    def frame_at(
        self,
        state: str,
        elapsed_ms: int,
        reduced_motion: bool = False,
    ) -> Tuple[Path, Tuple[int, int, int, int], int]:
        """Return (strip_png_path, (sx, sy, sw, sh), ms_until_next_frame)."""
        anim = self.states.get(state) or self.states.get(self.default_state) or next(iter(self.states.values()))
        if reduced_motion or not anim.frames:
            idx = max(0, min(anim.still_frame, anim.frame_count - 1))
            return (
                anim.sheet_path,
                (idx * self.cell_width, 0, self.cell_width, self.cell_height),
                60_000,
            )

        total = max(1, anim.total_duration_ms)
        if not anim.loop and elapsed_ms >= total:
            last = anim.frames[-1]
            idx = max(0, min(last.index, anim.frame_count - 1))
            return (
                anim.sheet_path,
                (idx * self.cell_width, 0, self.cell_width, self.cell_height),
                60_000,
            )

        t = (elapsed_ms % total) if anim.loop else max(0, elapsed_ms)
        cursor = 0
        for fr in anim.frames:
            end = cursor + fr.duration_ms
            if t < end:
                idx = max(0, min(fr.index, anim.frame_count - 1))
                return (
                    anim.sheet_path,
                    (idx * self.cell_width, 0, self.cell_width, self.cell_height),
                    max(16, end - t),
                )
            cursor = end

        last = anim.frames[-1]
        idx = max(0, min(last.index, anim.frame_count - 1))
        return (
            anim.sheet_path,
            (idx * self.cell_width, 0, self.cell_width, self.cell_height),
            60_000,
        )


@dataclass
class PetPack:
    id: str
    display_name: str
    description: str
    theme_color: str
    directory: Path
    spritesheet_path: Path
    short_name: str = ""
    species: str = "companion"
    walk_speed: int = 4
    thumbnail_path: Optional[Path] = None
    extended_animations_path: Optional[Path] = None
    extended_animations: Optional[ExtendedAnimationSet] = None
    personality: Dict[str, Any] = field(default_factory=dict)
    personality_si: Dict[str, Any] = field(default_factory=dict)
    attribution: Optional[Dict[str, Any]] = None

    @property
    def supports_extended_states(self) -> bool:
        return self.extended_animations is not None and len(self.extended_animations.states) > 0

    @property
    def is_pixel_art(self) -> bool:
        return self.extended_animations is not None and self.extended_animations.pixel_scale >= 1


def _safe_child_path(base_dir: Path, rel_path: str) -> Optional[Path]:
    """Resolve `rel_path` strictly inside `base_dir`, rejecting traversal and absolute paths."""
    if not rel_path or "\x00" in rel_path or rel_path.startswith(("/", "\\")):
        return None
    norm = rel_path.replace("\\", "/")
    if ".." in norm.split("/") or re.match(r"^[A-Za-z]:", norm):
        return None
    try:
        base_resolved = base_dir.resolve()
        candidate = (base_dir / norm).resolve()
        candidate.relative_to(base_resolved)
        return candidate
    except (OSError, ValueError):
        return None


def read_png_dimensions(png_path: Path) -> Optional[Tuple[int, int]]:
    """Read PNG width & height directly from IHDR without loading full pixel data."""
    try:
        with png_path.open("rb") as f:
            header = f.read(24)
        if len(header) < 24 or header[:8] != b"\x89PNG\r\n\x1a\n" or header[12:16] != b"IHDR":
            return None
        w, h = struct.unpack(">II", header[16:24])
        return (w, h)
    except OSError:
        return None


def load_extended_animations(pack_dir: Path, manifest_rel: str) -> Optional[ExtendedAnimationSet]:
    """Parse and validate optional `animations.json` extended animation metadata."""
    anim_file = _safe_child_path(pack_dir, manifest_rel)
    if anim_file is None or not anim_file.is_file():
        return None
    try:
        data = json.loads(anim_file.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            return None
        fmt_ver = int(data.get("formatVersion", 0))
        cell_w = int(data.get("cellWidth", 0))
        cell_h = int(data.get("cellHeight", 0))
        if fmt_ver != 1 or not (16 <= cell_w <= MAX_EXT_CELL_DIM) or not (16 <= cell_h <= MAX_EXT_CELL_DIM):
            return None
        pixel_scale = max(1, min(8, int(data.get("pixelScale", 1))))
        anchor_x = int(data.get("anchorX", cell_w // 2))
        anchor_y = int(data.get("anchorY", cell_h))
        default_state = str(data.get("defaultState") or "idle")
        raw_states = data.get("states")
        if not isinstance(raw_states, dict) or not raw_states:
            return None

        parsed_states: Dict[str, ExtendedStateAnim] = {}
        for state_name, entry in raw_states.items():
            if not isinstance(state_name, str) or not isinstance(entry, dict):
                continue
            sheet_rel = str(entry.get("sheet") or "")
            sheet_path = _safe_child_path(pack_dir, sheet_rel)
            if sheet_path is None or not sheet_path.is_file():
                continue
            dims = read_png_dimensions(sheet_path)
            frame_count = int(entry.get("frameCount", 0))
            if dims is None or frame_count < 1:
                continue
            sw, sh = dims
            if sw != frame_count * cell_w or sh != cell_h or sw > MAX_SHEET_DIMENSION * 4:
                continue
            raw_frames = entry.get("frames")
            if not isinstance(raw_frames, list) or not raw_frames:
                continue
            frames: List[ExtendedFrame] = []
            valid_frames = True
            for fr in raw_frames:
                if not isinstance(fr, dict):
                    valid_frames = False
                    break
                idx = int(fr.get("index", -1))
                dur = int(fr.get("durationMs", 0))
                if not (0 <= idx < frame_count) or not (10 <= dur <= 60_000):
                    valid_frames = False
                    break
                frames.append(ExtendedFrame(index=idx, duration_ms=dur))
            if not valid_frames:
                continue
            still = int(entry.get("stillFrame", 0))
            if not (0 <= still < frame_count):
                still = 0
            total_ms = sum(f.duration_ms for f in frames)
            parsed_states[state_name] = ExtendedStateAnim(
                state=state_name,
                sheet_path=sheet_path,
                frame_count=frame_count,
                loop=bool(entry.get("loop", True)),
                still_frame=still,
                total_duration_ms=total_ms,
                frames=tuple(frames),
            )

        if not parsed_states:
            return None
        if default_state not in parsed_states:
            default_state = next(iter(parsed_states.keys()))
        return ExtendedAnimationSet(
            format_version=fmt_ver,
            cell_width=cell_w,
            cell_height=cell_h,
            pixel_scale=pixel_scale,
            anchor_x=anchor_x,
            anchor_y=anchor_y,
            default_state=default_state,
            states=parsed_states,
        )
    except (OSError, json.JSONDecodeError, TypeError, ValueError):
        return None


def default_pet_search_dirs() -> List[Path]:
    repo_shared = Path(__file__).resolve().parents[2] / "shared" / "pets"
    home_pets = Path.home() / ".antigravity-pet" / "pets"
    plugin_pets = Path.home() / ".gemini" / "config" / "plugins" / "antigravity-pet" / "pets"
    return [home_pets, repo_shared, plugin_pets]


def load_pet_pack(pack_dir: Path) -> Optional[PetPack]:
    manifest = pack_dir / "pet.json"
    if not manifest.is_file():
        return None
    try:
        data = json.loads(manifest.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            return None
        pet_id = str(data.get("id") or pack_dir.name).strip()
        if not pet_id:
            return None
        sheet_rel = str(data.get("spritesheetPath") or "spritesheet.png")
        sheet_path = _safe_child_path(pack_dir, sheet_rel)
        if sheet_path is None or not sheet_path.is_file():
            return None
        dims = read_png_dimensions(sheet_path)
        if dims is None or dims[0] < COLS or dims[1] < ROWS or dims[0] > MAX_SHEET_DIMENSION or dims[1] > MAX_SHEET_DIMENSION:
            return None

        thumb_rel = data.get("thumbnailPath")
        thumb_path = _safe_child_path(pack_dir, str(thumb_rel)) if isinstance(thumb_rel, str) else None
        if thumb_path is not None and not thumb_path.is_file():
            thumb_path = None

        ext_rel = data.get("extendedAnimationsPath")
        ext_path = _safe_child_path(pack_dir, str(ext_rel)) if isinstance(ext_rel, str) else None
        ext_anims = load_extended_animations(pack_dir, str(ext_rel)) if isinstance(ext_rel, str) else None
        if ext_anims is None:
            ext_path = None

        display_name = str(data.get("displayName") or pet_id)
        short_name = str(data.get("shortName") or display_name.split(" (")[0] or pet_id)
        return PetPack(
            id=pet_id,
            display_name=display_name,
            short_name=short_name,
            species=str(data.get("species") or "companion"),
            description=str(data.get("description") or ""),
            theme_color=str(data.get("themeColor") or "#F2B8C1"),
            walk_speed=max(2, min(9, int(data.get("walkSpeed", 4)))),
            directory=pack_dir,
            spritesheet_path=sheet_path,
            thumbnail_path=thumb_path,
            extended_animations_path=ext_path,
            extended_animations=ext_anims,
            personality=data.get("personality") if isinstance(data.get("personality"), dict) else {},
            personality_si=data.get("personalitySi") if isinstance(data.get("personalitySi"), dict) else {},
            attribution=data.get("attribution") if isinstance(data.get("attribution"), dict) else None,
        )
    except (OSError, json.JSONDecodeError, TypeError, ValueError):
        return None


def discover_pet_packs(search_dirs: Optional[List[Path]] = None) -> List[PetPack]:
    dirs = search_dirs if search_dirs is not None else default_pet_search_dirs()
    seen: Dict[str, PetPack] = {}
    for base in dirs:
        if not base.exists():
            continue
        for child in sorted(base.iterdir()):
            if not child.is_dir():
                continue
            pack = load_pet_pack(child)
            if pack is None or pack.id in seen:
                continue
            seen[pack.id] = pack
    # Keep mochi-cat first as default character, rest sorted by display name
    return sorted(seen.values(), key=lambda p: (0 if p.id == "mochi-cat" else 1, p.display_name.lower()))


def cell_rect(action: str, frame_index: int, sheet_width: int = COLS * CELL_W, sheet_height: int = ROWS * CELL_H) -> Tuple[int, int, int, int]:
    row, count = ACTION_ROWS.get(action, (0, 6))
    col = frame_index % count
    cw = sheet_width // COLS
    ch = sheet_height // ROWS
    return (col * cw, row * ch, cw, ch)


# ---- Safe custom pet pack import / export (standard v3 & extended format) ---------------------

def _normalize_zip_relpath(raw_name: str) -> Optional[str]:
    """Strip optional single top-level directory and validate strictly safe pack-relative paths."""
    if not raw_name or "\x00" in raw_name:
        return None
    norm = raw_name.replace("\\", "/").lstrip("./")
    if norm.startswith("/") or re.match(r"^[A-Za-z]:", norm):
        return None
    parts = [p for p in norm.split("/") if p]
    if not parts or any(p in (".", "..") for p in parts):
        return None
    allowed_top = {"pet.json", "spritesheet.png", "thumbnail.png", "animations.json", "NOTICE", "LICENSE"}
    if len(parts) == 1 and parts[0] in allowed_top:
        return parts[0]
    if len(parts) == 2 and parts[1] in allowed_top:
        return parts[1]
    if len(parts) == 2 and parts[0] == "animations":
        rel = f"animations/{parts[1]}"
        return rel if SAFE_ANIM_FILE_RE.match(rel) else None
    if len(parts) == 3 and parts[1] == "animations":
        rel = f"animations/{parts[2]}"
        return rel if SAFE_ANIM_FILE_RE.match(rel) else None
    return None


def import_pet_pack_zip(zip_path: Path, dest_root: Path) -> PetPack:
    """Safely validate and import a v3 or extended Mochi pet pack `.zip` archive."""
    if not zip_path.is_file():
        raise ValueError("Selected zip archive does not exist.")

    extracted: Dict[str, bytes] = {}
    total_bytes = 0

    with zipfile.ZipFile(zip_path, "r") as zf:
        infos = [info for info in zf.infolist() if not info.is_dir()]
        if len(infos) > MAX_ZIP_ENTRIES:
            raise ValueError(f"Archive contains too many entries ({len(infos)} > {MAX_ZIP_ENTRIES}).")

        for info in infos:
            # Reject symlinks stored in zip external_attr
            if (info.external_attr >> 16) & 0o170000 == 0o120000:
                raise ValueError(f"Archive contains disallowed symlink entry: {info.filename}")
            rel = _normalize_zip_relpath(info.filename)
            if rel is None:
                if ".." in info.filename or info.filename.startswith(("/", "\\")):
                    raise ValueError(f"Unsafe zip path detected: {info.filename}")
                continue
            if info.file_size > MAX_ZIP_SINGLE_FILE_BYTES:
                raise ValueError(f"Archive entry exceeds size limit: {rel}")
            data = zf.read(info.filename)
            if len(data) > MAX_ZIP_SINGLE_FILE_BYTES:
                raise ValueError(f"Uncompressed entry exceeds size limit: {rel}")
            total_bytes += len(data)
            if total_bytes > MAX_ZIP_TOTAL_BYTES:
                raise ValueError("Archive exceeds maximum uncompressed size limit.")
            extracted[rel] = data

    if "pet.json" not in extracted or "spritesheet.png" not in extracted:
        raise ValueError("Pet pack archive must include pet.json and spritesheet.png.")

    try:
        manifest_obj = json.loads(extracted["pet.json"].decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise ValueError(f"Invalid pet.json: {exc}") from exc
    if not isinstance(manifest_obj, dict):
        raise ValueError("pet.json must be a JSON object.")

    raw_id = str(manifest_obj.get("id") or "").strip().lower()
    pet_id = re.sub(r"[^a-z0-9_-]", "", raw_id)
    if not SAFE_PET_ID_RE.match(pet_id):
        raise ValueError("Invalid pet id in pet.json (must match ^[a-z0-9][a-z0-9_-]{0,47}$).")

    # Stage into a temporary directory under dest_root for full structural validation before commit
    dest_root.mkdir(parents=True, exist_ok=True)
    stage_dir = dest_root / f".staging-{pet_id}"
    if stage_dir.exists():
        for p in sorted(stage_dir.rglob("*"), reverse=True):
            p.unlink() if p.is_file() else p.rmdir()
        stage_dir.rmdir()
    stage_dir.mkdir(parents=True, exist_ok=True)

    try:
        for rel, content in extracted.items():
            out_path = _safe_child_path(stage_dir, rel)
            if out_path is None:
                raise ValueError(f"Unsafe target path: {rel}")
            out_path.parent.mkdir(parents=True, exist_ok=True)
            out_path.write_bytes(content)

        # Validate v3 spritesheet PNG header and dimensions
        dims = read_png_dimensions(stage_dir / "spritesheet.png")
        if dims is None or dims[0] < COLS or dims[1] < ROWS or dims[0] % COLS != 0 or dims[1] % ROWS != 0:
            raise ValueError("spritesheet.png must be a valid RGBA PNG with 8x11 grid dimensions.")
        if dims[0] > MAX_SHEET_DIMENSION or dims[1] > MAX_SHEET_DIMENSION:
            raise ValueError("spritesheet.png exceeds maximum allowed resolution.")

        # If extendedAnimationsPath is declared, validate it strictly
        ext_rel = manifest_obj.get("extendedAnimationsPath")
        if isinstance(ext_rel, str) and ext_rel.strip():
            ext = load_extended_animations(stage_dir, ext_rel.strip())
            if ext is None:
                raise ValueError("Invalid extended animations metadata or strip dimensions.")

        validated = load_pet_pack(stage_dir)
        if validated is None:
            raise ValueError("Pet pack failed manifest validation.")

        final_dir = dest_root / pet_id
        if final_dir.exists():
            for p in sorted(final_dir.rglob("*"), reverse=True):
                p.unlink() if p.is_file() else p.rmdir()
            final_dir.rmdir()
        stage_dir.rename(final_dir)
        loaded = load_pet_pack(final_dir)
        if loaded is None:
            raise ValueError("Failed to reload imported pet pack.")
        return loaded
    except Exception:
        if stage_dir.exists():
            for p in sorted(stage_dir.rglob("*"), reverse=True):
                p.unlink() if p.is_file() else p.rmdir()
            stage_dir.rmdir()
        raise


def export_pet_pack_zip(pack: PetPack, out_zip: Path) -> Path:
    """Export a v3 or extended pet pack cleanly to a `.zip` archive."""
    out_zip.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for fname in ("pet.json", "spritesheet.png", "thumbnail.png", "animations.json", "NOTICE", "LICENSE"):
            p = pack.directory / fname
            if p.is_file():
                zf.write(p, arcname=f"{pack.id}/{fname}")
        anim_dir = pack.directory / "animations"
        if anim_dir.is_dir():
            for png in sorted(anim_dir.glob("*.png")):
                zf.write(png, arcname=f"{pack.id}/animations/{png.name}")
    return out_zip
