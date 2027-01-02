from __future__ import annotations

"""Opt-in local Linux activity monitor (X11 + Wayland safe, zero root, privacy-preserving).

Monitors ONLY high-level local signals:
- Active application class/ID (NEVER window titles, window contents, keystrokes, or screenshots)
- User idle duration (when supported by the desktop session)
- Screen lock / unlock state
- Battery charging / low-battery state from /sys/class/power_supply
- Local MPRIS media playback state
"""

from dataclasses import dataclass
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from typing import Dict, Optional, Tuple

from .pet_state_machine import ActivityEvent

APP_CATEGORY_RULES: Tuple[Tuple[str, str, Tuple[str, ...]], ...] = (
    (
        "ide",
        "coding",
        (
            "code", "vscode", "codium", "cursor", "windsurf", "pycharm", "idea",
            "intellij", "webstorm", "clion", "goland", "android-studio", "studio",
            "zed", "neovim", "nvim", "vim", "gvim", "emacs", "sublime_text",
            "kate", "geany", "eclipse", "netbeans", "fleet", "lapce", "helix",
        ),
    ),
    (
        "terminal",
        "running",
        (
            "kitty", "alacritty", "wezterm", "gnome-terminal", "konsole", "foot",
            "ghostty", "tilix", "terminator", "xfce4-terminal", "mate-terminal",
            "lxterminal", "xterm", "urxvt", "st", "sakura", "guake", "yakuake",
            "warp", "hyper", "rio", "ptyxis",
        ),
    ),
    (
        "browser",
        "web",
        (
            "firefox", "chromium", "chrome", "google-chrome", "brave", "zen",
            "vivaldi", "opera", "microsoft-edge", "edge", "librewolf", "epiphany",
            "falkon", "qutebrowser", "floorp", "waterfox",
        ),
    ),
    (
        "docs",
        "reading",
        (
            "evince", "okular", "zathura", "mupdf", "calibre", "foliate",
            "obsidian", "logseq", "libreoffice", "soffice", "abiword",
            "marktext", "typora", "xournal", "atril",
        ),
    ),
    (
        "media",
        "coffee",
        (
            "spotify", "vlc", "mpv", "rhythmbox", "amberol", "audacious",
            "elisa", "clementine", "strawberry", "celluloid", "totem", "kodi",
        ),
    ),
    (
        "gaming",
        "running",
        (
            "steam", "lutris", "heroic", "retroarch", "minecraft", "prismlauncher",
            "bottles", "dolphin-emu", "pcsx2", "rpcs3", "yuzu", "ryujinx",
            "gamescope", "wine",
        ),
    ),
    (
        "messaging",
        "waiting",
        (
            "telegram", "discord", "vesktop", "slack", "signal", "element",
            "thunderbird", "whatsapp", "teams", "zoom", "viber", "ferdium",
            "hexchat", "fractal",
        ),
    ),
)

CATEGORY_LABELS: Dict[str, str] = {
    "ide": "Coding in editor",
    "terminal": "Working in terminal",
    "browser": "Browsing the web",
    "docs": "Reading documents",
    "media": "Enjoying media",
    "gaming": "Gaming time",
    "messaging": "Chatting",
}


def classify_app_name(app_name: Optional[str]) -> Optional[Tuple[str, str]]:
    """Map an application class/id to (category, pet_state) without keeping raw names."""
    if not app_name:
        return None
    cleaned = app_name.strip().lower()
    if not cleaned or "mochi" in cleaned:
        return None
    # Split desktop-file / WM_CLASS tokens
    tokens = [tok for tok in re.split(r"[^a-z0-9_-]+", cleaned) if tok]
    for category, pet_state, keywords in APP_CATEGORY_RULES:
        for kw in keywords:
            if cleaned == kw or kw in tokens or (len(kw) >= 4 and kw in cleaned):
                return (category, pet_state)
    return None


def detect_session_type(env: Optional[Dict[str, str]] = None) -> str:
    e = os.environ if env is None else env
    st = e.get("XDG_SESSION_TYPE", "").strip().lower()
    if st in ("x11", "wayland"):
        return st
    if e.get("WAYLAND_DISPLAY"):
        return "wayland"
    if e.get("DISPLAY"):
        return "x11"
    return "headless"


def _run_safe(cmd: list[str], timeout: float = 0.7) -> Optional[str]:
    try:
        res = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )
        if res.returncode == 0:
            return res.stdout.strip()
    except (OSError, subprocess.SubprocessError):
        pass
    return None


@dataclass(frozen=True)
class MonitorCapabilities:
    session_type: str
    window_detection: bool
    idle_detection: bool
    screen_lock_detection: bool
    battery_detection: bool
    media_detection: bool
    notes: str = ""


@dataclass(frozen=True)
class PowerStatus:
    charging: bool
    percent: int


class LinuxActivityMonitor:
    """Battery-efficient local OS activity probe for Linux Desktop (X11 & Wayland)."""

    def __init__(
        self,
        env: Optional[Dict[str, str]] = None,
        power_supply_dir: Path = Path("/sys/class/power_supply"),
    ) -> None:
        self._env = dict(os.environ) if env is None else dict(env)
        self._power_dir = power_supply_dir
        self.session_type = detect_session_type(self._env)
        self._last_charging: Optional[bool] = None
        self._last_low_battery: bool = False
        self._last_locked: Optional[bool] = None
        self.capabilities = self._probe_capabilities()

    def _probe_capabilities(self) -> MonitorCapabilities:
        has_gdbus = shutil.which("gdbus") is not None
        has_xprop = shutil.which("xprop") is not None
        has_xprintidle = shutil.which("xprintidle") is not None
        has_hyprctl = shutil.which("hyprctl") is not None and bool(self._env.get("HYPRLAND_INSTANCE_SIGNATURE"))
        has_swaymsg = shutil.which("swaymsg") is not None and bool(self._env.get("SWAYSOCK"))
        has_battery = self.read_power_status() is not None

        window_ok = False
        note = ""
        if self.session_type == "x11":
            window_ok = has_xprop
            if not window_ok:
                note = "Install xprop (x11-utils) to enable active app detection on X11."
        elif self.session_type == "wayland":
            window_ok = has_hyprctl or has_swaymsg
            if not window_ok:
                note = "Active window detection is restricted by this Wayland compositor; idle/battery/media/agent monitoring still work."
        else:
            note = "Headless session detected; window detection disabled."

        idle_ok = (self.session_type == "x11" and has_xprintidle) or has_gdbus
        lock_ok = has_gdbus or shutil.which("loginctl") is not None
        return MonitorCapabilities(
            session_type=self.session_type,
            window_detection=window_ok,
            idle_detection=idle_ok,
            screen_lock_detection=lock_ok,
            battery_detection=has_battery,
            media_detection=has_gdbus,
            notes=note,
        )

    def get_active_app_class(self) -> Optional[str]:
        """Return only the active application class/id (never window content or keystrokes)."""
        if not self.capabilities.window_detection:
            return None
        if self.session_type == "x11":
            root_out = _run_safe(["xprop", "-root", "_NET_ACTIVE_WINDOW"])
            if not root_out:
                return None
            match = re.search(r"0x[0-9a-fA-F]+", root_out)
            if not match or match.group(0) == "0x0":
                return None
            win_out = _run_safe(["xprop", "-id", match.group(0), "WM_CLASS"])
            if not win_out:
                return None
            quoted = re.findall(r'"([^"]+)"', win_out)
            return quoted[-1] if quoted else None

        if self.session_type == "wayland":
            if self._env.get("HYPRLAND_INSTANCE_SIGNATURE") and shutil.which("hyprctl"):
                raw = _run_safe(["hyprctl", "activewindow", "-j"])
                if raw:
                    try:
                        data = json.loads(raw)
                        return str(data.get("class") or data.get("initialClass") or "").strip() or None
                    except json.JSONDecodeError:
                        return None
            if self._env.get("SWAYSOCK") and shutil.which("swaymsg"):
                raw = _run_safe(["swaymsg", "-t", "get_tree"])
                if raw:
                    try:
                        return self._find_sway_focused_app(json.loads(raw))
                    except json.JSONDecodeError:
                        return None
        return None

    @classmethod
    def _find_sway_focused_app(cls, node: dict) -> Optional[str]:
        if node.get("focused"):
            app_id = node.get("app_id")
            if app_id:
                return str(app_id)
            props = node.get("window_properties") or {}
            return str(props.get("class") or props.get("instance") or "") or None
        for child in node.get("nodes", []) + node.get("floating_nodes", []):
            found = cls._find_sway_focused_app(child)
            if found:
                return found
        return None

    def get_idle_ms(self) -> Optional[int]:
        if self.session_type == "x11" and shutil.which("xprintidle"):
            out = _run_safe(["xprintidle"])
            if out and out.isdigit():
                return int(out)
        if shutil.which("gdbus"):
            # GNOME Mutter IdleMonitor
            out = _run_safe([
                "gdbus", "call", "--session",
                "--dest", "org.gnome.Mutter.IdleMonitor",
                "--object-path", "/org/gnome/Mutter/IdleMonitor/Core",
                "--method", "org.gnome.Mutter.IdleMonitor.GetIdletime",
            ])
            if out:
                m = re.search(r"(\d+)", out)
                if m:
                    return int(m.group(1))
            # Freedesktop ScreenSaver fallback (returns seconds)
            out = _run_safe([
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.ScreenSaver",
                "--object-path", "/org/freedesktop/ScreenSaver",
                "--method", "org.freedesktop.ScreenSaver.GetSessionIdleTime",
            ])
            if out:
                m = re.search(r"(\d+)", out)
                if m:
                    val = int(m.group(1))
                    # Some desktops report seconds, others milliseconds
                    return val if val > 10_000 else val * 1000
        return None

    def is_screen_locked(self) -> Optional[bool]:
        if shutil.which("gdbus"):
            out = _run_safe([
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.ScreenSaver",
                "--object-path", "/org/freedesktop/ScreenSaver",
                "--method", "org.freedesktop.ScreenSaver.GetActive",
            ])
            if out:
                low = out.lower()
                if "true" in low:
                    return True
                if "false" in low:
                    return False
        if shutil.which("loginctl") and self._env.get("XDG_SESSION_ID"):
            out = _run_safe([
                "loginctl", "show-session", self._env["XDG_SESSION_ID"],
                "-p", "LockedHint", "--value",
            ])
            if out in ("yes", "no"):
                return out == "yes"
        return None

    def read_power_status(self) -> Optional[PowerStatus]:
        if not self._power_dir.exists():
            return None
        try:
            for entry in sorted(self._power_dir.iterdir()):
                if not entry.name.startswith("BAT"):
                    continue
                cap_file = entry / "capacity"
                status_file = entry / "status"
                if not cap_file.exists() or not status_file.exists():
                    continue
                cap_raw = cap_file.read_text(encoding="utf-8").strip()
                status_raw = status_file.read_text(encoding="utf-8").strip().lower()
                if cap_raw.isdigit():
                    return PowerStatus(
                        charging=status_raw in ("charging", "full", "not charging"),
                        percent=max(0, min(100, int(cap_raw))),
                    )
        except OSError:
            return None
        return None

    def is_media_playing(self) -> bool:
        if not shutil.which("gdbus"):
            return False
        names_raw = _run_safe([
            "gdbus", "call", "--session",
            "--dest", "org.freedesktop.DBus",
            "--object-path", "/org/freedesktop/DBus",
            "--method", "org.freedesktop.DBus.ListNames",
        ])
        if not names_raw:
            return False
        players = re.findall(r"org\.mpris\.MediaPlayer2\.[A-Za-z0-9_.-]+", names_raw)
        for bus in players[:4]:
            status = _run_safe([
                "gdbus", "call", "--session",
                "--dest", bus,
                "--object-path", "/org/mpris/MediaPlayer2",
                "--method", "org.freedesktop.DBus.Properties.Get",
                "org.mpris.MediaPlayer2.Player", "PlaybackStatus",
            ])
            if status and "playing" in status.lower():
                return True
        return False

    def poll_events(self, now_ms: int) -> Tuple[list[ActivityEvent], Optional[int], Optional[bool]]:
        """Poll local sensors and return (events, os_idle_ms, lock_changed_to)."""
        events: list[ActivityEvent] = []
        os_idle_ms = self.get_idle_ms()

        locked = self.is_screen_locked()
        lock_transition: Optional[bool] = None
        if locked is not None and locked != self._last_locked:
            if self._last_locked is not None or locked:
                lock_transition = locked
            self._last_locked = locked

        # Battery / charging transitions
        power = self.read_power_status()
        if power is not None:
            if self._last_charging is not None and power.charging != self._last_charging:
                if power.charging:
                    events.append(
                        ActivityEvent(
                            state="delighted",
                            source="device",
                            persistent=False,
                            duration_ms=2200,
                            label=f"Charging ({power.percent}%)",
                            cooldown_key="power_charging",
                            cooldown_ms=10_000,
                            timestamp_ms=now_ms,
                        )
                    )
            self._last_charging = power.charging
            is_low = (not power.charging) and power.percent <= 15
            if is_low and not self._last_low_battery:
                events.append(
                    ActivityEvent(
                        state="tired",
                        source="device",
                        persistent=True,
                        duration_ms=5 * 60_000,
                        label=f"Low battery ({power.percent}%)",
                        cooldown_key="power_low",
                        cooldown_ms=60_000,
                        timestamp_ms=now_ms,
                    )
                )
            self._last_low_battery = is_low

        # Active application categorization (only when unlocked)
        if not locked:
            app_class = self.get_active_app_class()
            classified = classify_app_name(app_class)
            if classified is not None:
                category, state = classified
                events.append(
                    ActivityEvent(
                        state=state,
                        source="user_activity",
                        persistent=True,
                        label=CATEGORY_LABELS.get(category, "Active"),
                        timestamp_ms=now_ms,
                    )
                )
            elif self.is_media_playing():
                events.append(
                    ActivityEvent(
                        state="coffee",
                        source="user_activity",
                        persistent=True,
                        label="Enjoying music",
                        timestamp_ms=now_ms,
                    )
                )

        return (events, os_idle_ms, lock_transition)
