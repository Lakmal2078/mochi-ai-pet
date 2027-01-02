from __future__ import annotations

from collections import OrderedDict
import sys
import time
from pathlib import Path
from typing import Optional, Tuple
from PySide6.QtCore import Qt, QTimer, QRect
from PySide6.QtGui import QColor, QFont, QFontMetrics, QIcon, QPainter, QPen, QPixmap
from PySide6.QtWidgets import QApplication, QMenu, QSystemTrayIcon, QWidget

from .activity_monitor import LinuxActivityMonitor
from .agent_events import AgentEventReducer, AgentEventSpool
from .chat_window import MochiChatSettingsWindow
from .config import DesktopSettings, load_settings, save_settings
from .pet_state_machine import (
    ActivityEvent,
    PetStateMachine,
    StateSnapshot,
)
from .sprite_loader import PetPack, cell_rect, discover_pet_packs
from .sync_client import HybridSyncClient


def clamp_desktop_position(
    x: int,
    y: int,
    pet_w: int,
    pet_h: int,
    screen_w: int,
    screen_h: int,
) -> Tuple[int, int]:
    max_x = max(0, screen_w - pet_w)
    max_y = max(0, screen_h - pet_h)
    return (max(0, min(x, max_x)), max(0, min(y, max_y)))


def compute_desktop_bubble_geometry(
    pet_w: int,
    pet_h: int,
    cur_x: int,
    cur_y: int,
    cur_w: int,
    cur_h: int,
    screen_w: int,
    screen_h: int,
    text_w: int,
    text_h: int,
    pad_h: int = 20,
    pad_v: int = 14,
    min_bubble_w: int = 120,
    max_bubble_w: int = 300,
    min_bubble_h: int = 34,
    gap: int = 8,
    margin: int = 6,
) -> Tuple[int, int, int, int, int, int]:
    """Compute (win_x, win_y, win_w, win_h, bubble_w, bubble_h) preserving pet's bottom-center."""
    if text_w <= 0 or text_h <= 0:
        new_w, new_h, bubble_w, bubble_h = pet_w, pet_h, 0, 0
    else:
        bubble_w = max(min_bubble_w, min(text_w + pad_h, max_bubble_w))
        bubble_h = max(min_bubble_h, text_h + pad_v)
        new_w = max(pet_w, bubble_w + margin * 2)
        new_h = pet_h + bubble_h + gap + margin

    prev_cx = cur_x + cur_w // 2
    prev_bottom = cur_y + cur_h
    target_x = prev_cx - new_w // 2
    target_y = prev_bottom - new_h
    clamped_x, clamped_y = clamp_desktop_position(target_x, target_y, new_w, new_h, screen_w, screen_h)
    return (clamped_x, clamped_y, new_w, new_h, bubble_w, bubble_h)


class DesktopPetOverlay(QWidget):
    def __init__(self):
        self.settings = load_settings()
        flags = Qt.WindowType.FramelessWindowHint | Qt.WindowType.Tool
        if self.settings.always_on_top:
            flags |= Qt.WindowType.WindowStaysOnTopHint
        super().__init__(None, flags)

        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
        self.setAttribute(Qt.WidgetAttribute.WA_NoSystemBackground)
        self.setFocusPolicy(Qt.FocusPolicy.StrongFocus)
        self.setAccessibleName(f"{self.settings.pet_name} AI Pet")
        self.setWindowTitle(f"{self.settings.pet_name} AI Pet")

        self.sync = HybridSyncClient(self.settings)
        self.packs = discover_pet_packs()
        self.active_pack: Optional[PetPack] = None
        self.pixmap = QPixmap()
        self._strip_cache: OrderedDict[Path, QPixmap] = OrderedDict()

        self.state_machine = PetStateMachine(self.settings.to_state_machine_config())
        self.activity_monitor = LinuxActivityMonitor()
        self.agent_spool = AgentEventSpool()
        self.agent_reducer = AgentEventReducer()
        self._last_snapshot: StateSnapshot = self.state_machine.evaluate()
        self._last_os_idle_ms: Optional[int] = None

        self.action = "idle"
        self.frame = 0
        self.tick_counter = 0
        self.walk_dir = 1
        self._is_walking = False
        self.bubble = ""
        self.bubble_ticks = 0
        self.bubble_w = 0
        self.bubble_h = 0
        self.drag_offset = None
        self.animation_paused = False
        self.chat_win = None
        self.tray_icon = None
        self.toggle_vis_action = None

        self._load_active_pet()
        self._apply_scale()
        self._setup_tray()
        self.move(120, 120)

        # Main animation tick (100ms for responsive extended frame durations)
        self.timer = QTimer(self)
        self.timer.timeout.connect(self._tick)
        self.timer.start(100)

        # Agent hook spool poll (500ms, lightweight stat check)
        self.agent_timer = QTimer(self)
        self.agent_timer.timeout.connect(self._poll_agent_events)
        self.agent_timer.start(500)

        # Battery-efficient local activity monitor poll (4s, opt-in)
        self.activity_timer = QTimer(self)
        self.activity_timer.timeout.connect(self._poll_local_activity)
        self.activity_timer.start(4000)

        self.show()

    def _monotonic_ms(self) -> int:
        return int(time.monotonic() * 1000)

    def _get_strip_pixmap(self, path: Path) -> QPixmap:
        cached = self._strip_cache.get(path)
        if cached is not None:
            self._strip_cache.move_to_end(path)
            return cached
        pm = QPixmap(str(path))
        self._strip_cache[path] = pm
        while len(self._strip_cache) > 10:
            self._strip_cache.popitem(last=False)
        return pm

    def _setup_tray(self) -> None:
        if not QSystemTrayIcon.isSystemTrayAvailable():
            return
        tray = QSystemTrayIcon(self)
        self._update_tray_icon(tray)
        tray.setToolTip(f"{self.settings.pet_name} AI Pet")
        menu = QMenu()
        menu.addAction("Open Chat, Companions & Settings", self._chat_dialog)
        self.toggle_vis_action = menu.addAction("Hide Pet", self._toggle_visibility)
        menu.addAction("Cloud Sync Now", self._sync_now)
        menu.addSeparator()
        menu.addAction("Quit", self.close)
        tray.setContextMenu(menu)
        tray.show()
        self.tray_icon = tray

    def _update_tray_icon(self, tray: Optional[QSystemTrayIcon] = None) -> None:
        target = tray or self.tray_icon
        if target is None:
            return
        if self.active_pack and self.active_pack.thumbnail_path and self.active_pack.thumbnail_path.exists():
            target.setIcon(QIcon(str(self.active_pack.thumbnail_path)))
        elif not self.pixmap.isNull():
            sx, sy, sw, sh = cell_rect("idle", 0, self.pixmap.width(), self.pixmap.height())
            target.setIcon(QIcon(self.pixmap.copy(sx, sy, sw, sh)))

    def _toggle_visibility(self) -> None:
        next_visible = not self.isVisible()
        self.setVisible(next_visible)
        if self.toggle_vis_action is not None:
            self.toggle_vis_action.setText("Hide Pet" if next_visible else "Show Pet")

    def _sync_now(self) -> None:
        self.sync.push_offline_messages()
        data = self.sync.pull_sync()
        self.say("Synced! ✨" if data else "Offline mode active 🐾", action="ready")

    def _pet_size(self) -> Tuple[int, int]:
        return (int(192 * self.settings.scale), int(208 * self.settings.scale))

    def _bubble_font(self) -> QFont:
        return QFont("Sans", max(9, int(9.5 * self.settings.scale)))

    def _apply_scale(self) -> None:
        self._update_window_for_bubble()

    def _on_settings_updated(self, updated: DesktopSettings) -> None:
        self.settings = updated
        self.packs = discover_pet_packs()
        self.state_machine.update_config(updated.to_state_machine_config())
        self._load_active_pet()
        self._apply_scale()
        self.setAccessibleName(f"{self.settings.pet_name} AI Pet")
        self.setWindowTitle(f"{self.settings.pet_name} AI Pet")
        if self.tray_icon:
            self.tray_icon.setToolTip(f"{self.settings.pet_name} AI Pet")
            self._update_tray_icon()

    def _on_clear_privacy_data(self) -> None:
        self.state_machine.clear_local_activity(now_ms=self._monotonic_ms())
        self.agent_spool.clear()
        self._last_os_idle_ms = None
        self.say("Local activity cleared 🔒", action="idle")

    def _update_window_for_bubble(self) -> None:
        pet_w, pet_h = self._pet_size()
        sw, sh = self._screen_size()
        pad_h = int(20 * self.settings.scale)
        pad_v = int(14 * self.settings.scale)
        gap = int(8 * self.settings.scale)
        margin = int(6 * self.settings.scale)
        min_bw = max(int(120 * self.settings.scale), int(pet_w * 0.75))
        max_bw = max(min_bw, min(int(300 * self.settings.scale), int(sw * 0.6)))
        min_bh = int(34 * self.settings.scale)

        text_w = 0
        text_h = 0
        if self.bubble:
            fm = QFontMetrics(self._bubble_font())
            max_text_w = max(60, max_bw - pad_h)
            bounds = fm.boundingRect(
                QRect(0, 0, max_text_w, 1000),
                int(Qt.TextFlag.TextWordWrap | Qt.AlignmentFlag.AlignCenter),
                self.bubble,
            )
            text_w = bounds.width() + 4
            text_h = bounds.height() + 4

        cur_w = self.width() if self.width() > 0 else pet_w
        cur_h = self.height() if self.height() > 0 else pet_h
        nx, ny, nw, nh, bw, bh = compute_desktop_bubble_geometry(
            pet_w=pet_w,
            pet_h=pet_h,
            cur_x=self.x(),
            cur_y=self.y(),
            cur_w=cur_w,
            cur_h=cur_h,
            screen_w=sw,
            screen_h=sh,
            text_w=text_w,
            text_h=text_h,
            pad_h=pad_h,
            pad_v=pad_v,
            min_bubble_w=min_bw,
            max_bubble_w=max_bw,
            min_bubble_h=min_bh,
            gap=gap,
            margin=margin,
        )
        self.bubble_w = bw
        self.bubble_h = bh
        if self.width() != nw or self.height() != nh:
            self.resize(nw, nh)
        if self.x() != nx or self.y() != ny:
            self.move(nx, ny)

    def _screen_size(self) -> Tuple[int, int]:
        screen = QApplication.primaryScreen()
        if screen is not None:
            geo = screen.availableGeometry()
            return (geo.width(), geo.height())
        return (1280, 720)

    def _load_active_pet(self) -> None:
        pack = next((p for p in self.packs if p.id == self.settings.active_pet_id), None)
        if pack is None and self.packs:
            pack = self.packs[0]
        if pack:
            self.active_pack = pack
            self.pixmap = QPixmap(str(pack.spritesheet_path))
            self._strip_cache.clear()
            self._update_tray_icon()

    def _poll_agent_events(self) -> None:
        if not self.settings.ai_agent_reactions:
            return
        now_ms = self._monotonic_ms()
        events = self.agent_spool.poll_new()
        for ev in events:
            act_ev = self.agent_reducer.apply(ev, now_ms=now_ms)
            if act_ev is not None:
                self.state_machine.push_event(act_ev, now_ms=now_ms)

    def _poll_local_activity(self) -> None:
        if not self.settings.smart_activity_reactions:
            return
        now_ms = self._monotonic_ms()
        events, os_idle_ms, lock_change = self.activity_monitor.poll_events(now_ms=now_ms)
        self._last_os_idle_ms = os_idle_ms
        if lock_change is not None:
            self.state_machine.notify_screen_locked(
                locked=lock_change,
                hour_of_day=time.localtime().tm_hour,
                now_ms=now_ms,
            )
        for ev in events:
            self.state_machine.push_event(ev, now_ms=now_ms)

    def _tick(self) -> None:
        if self.bubble_ticks > 0:
            self.bubble_ticks -= 1
            if self.bubble_ticks == 0:
                self.bubble = ""
                self._update_window_for_bubble()

        now_ms = self._monotonic_ms()
        snap = self.state_machine.evaluate(
            now_ms=now_ms,
            os_idle_ms=self._last_os_idle_ms,
            hour_of_day=time.localtime().tm_hour,
        )
        self._last_snapshot = snap

        if self.animation_paused or self.settings.animation_mode == "disabled":
            self._is_walking = False
            self.update()
            return

        self.frame += 1
        self.tick_counter += 1

        # Auto-walk only when idle and in full motion mode
        can_roam = (
            self.settings.auto_walk
            and self.settings.animation_mode == "full"
            and self.drag_offset is None
            and snap.state == "idle"
            and not snap.is_temporary
        )
        if can_roam:
            cycle = self.tick_counter % 110
            if 70 <= cycle <= 98:
                self._is_walking = True
                self.action = "walk_right" if self.walk_dir > 0 else "walk_left"
                sw, sh = self._screen_size()
                step = self.active_pack.walk_speed if self.active_pack else 4
                target_x = self.x() + self.walk_dir * step
                clamped_x, clamped_y = clamp_desktop_position(
                    target_x, self.y(), self.width(), self.height(), sw, sh
                )
                if clamped_x != target_x:
                    self.walk_dir = -self.walk_dir
                self.move(clamped_x, clamped_y)
            else:
                if cycle == 99:
                    self.walk_dir = -self.walk_dir
                self._is_walking = False
                self.action = snap.v3_action
        else:
            self._is_walking = False
            self.action = snap.v3_action

        self.update()

    def _pick_personality_line(self, key: str, fallback: str) -> str:
        if self.active_pack and self.active_pack.personality:
            val = self.active_pack.personality.get(key)
            if isinstance(val, list) and val:
                return str(val[self.tick_counter % len(val)])
            if isinstance(val, str) and val.strip():
                return val.strip()
        return fallback

    def say(self, text: str, action: str = "wave") -> None:
        clean = " ".join(text.split()).strip()
        if len(clean) > 220:
            clean = clean[:219].rstrip() + "…"
        self.bubble = clean
        self.bubble_ticks = max(42, min(85, 40 + len(clean) // 4))
        mapped_state = {
            "wave": "petted",
            "jump": "delighted",
            "ready": "success",
            "blocked": "error",
            "needs_input": "permission",
            "running": "coding",
        }.get(action, action)
        now_ms = self._monotonic_ms()
        if mapped_state in ("petted", "giggle", "delighted", "success", "error", "permission", "coding", "idle"):
            self.state_machine.push_event(
                ActivityEvent(
                    state=mapped_state,
                    source="interaction",
                    persistent=False,
                    duration_ms=2200,
                    label=clean[:32],
                    timestamp_ms=now_ms,
                ),
                now_ms=now_ms,
            )
        self.action = action
        self._update_window_for_bubble()
        self.sync.notify_antigravity_pet(action)
        self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        pet_w, pet_h = self._pet_size()
        pet_x = (self.width() - pet_w) // 2
        pet_y = max(0, self.height() - pet_h)

        if self.bubble and self.bubble_w > 0 and self.bubble_h > 0:
            margin = int(6 * self.settings.scale)
            gap = int(8 * self.settings.scale)
            pad_h = int(20 * self.settings.scale)
            pad_v = int(14 * self.settings.scale)
            bx = (self.width() - self.bubble_w) // 2
            by = max(margin, pet_y - gap - self.bubble_h)
            border_hex = self.active_pack.theme_color if self.active_pack else "#f2b8c1"
            p.setPen(QPen(QColor(border_hex), 1.5))
            p.setBrush(QColor(255, 250, 247, 244))
            p.drawRoundedRect(bx, by, self.bubble_w, self.bubble_h, 14, 14)
            p.setPen(QColor("#493642"))
            p.setFont(self._bubble_font())
            text_rect = QRect(
                bx + pad_h // 2,
                by + pad_v // 2,
                max(20, self.bubble_w - pad_h),
                max(16, self.bubble_h - pad_v),
            )
            p.drawText(
                text_rect,
                int(Qt.TextFlag.TextWordWrap | Qt.AlignmentFlag.AlignCenter),
                self.bubble,
            )

        snap = self._last_snapshot
        use_extended = (
            not self._is_walking
            and self.active_pack is not None
            and self.active_pack.extended_animations is not None
            and self.active_pack.extended_animations.has_state(snap.state)
        )

        dst = QRect(pet_x, pet_y, pet_w, pet_h)
        if use_extended and self.active_pack and self.active_pack.extended_animations:
            # Crisp nearest-neighbor scaling for pixel-art extended animations
            p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, False)
            elapsed = max(0, self._monotonic_ms() - snap.since_ms)
            reduced = self.animation_paused or snap.reduced_motion
            strip_path, (sx, sy, sw, sh), _ = self.active_pack.extended_animations.frame_at(
                snap.state, elapsed_ms=elapsed, reduced_motion=reduced
            )
            strip_pm = self._get_strip_pixmap(strip_path)
            if not strip_pm.isNull():
                # Keep consistent aspect ratio centered and bottom-anchored inside pet rect
                scale_factor = min(pet_w / max(1, sw), pet_h / max(1, sh))
                draw_w = int(sw * scale_factor)
                draw_h = int(sh * scale_factor)
                draw_x = pet_x + (pet_w - draw_w) // 2
                draw_y = pet_y + (pet_h - draw_h)
                p.drawPixmap(QRect(draw_x, draw_y, draw_w, draw_h), strip_pm, QRect(sx, sy, sw, sh))
                return

        if not self.pixmap.isNull():
            is_pixel = self.active_pack.is_pixel_art if self.active_pack else False
            p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform, not is_pixel)
            v3_frame = 0 if (self.animation_paused or snap.reduced_motion) else self.frame
            sx, sy, sw, sh = cell_rect(self.action, v3_frame, self.pixmap.width(), self.pixmap.height())
            p.drawPixmap(dst, self.pixmap, QRect(sx, sy, sw, sh))

    def mousePressEvent(self, event) -> None:
        if event.button() == Qt.MouseButton.LeftButton:
            self.drag_offset = event.globalPosition().toPoint() - self.frameGeometry().topLeft()
            snap = self.state_machine.record_user_interaction("pet", now_ms=self._monotonic_ms())
            self._last_snapshot = snap
            line = self._pick_personality_line("pet" if snap.state != "petted" else "tap", "Mrrp! ฅ^•ﻌ•^ฅ")
            self.bubble = line
            self.bubble_ticks = 48
            self._update_window_for_bubble()
            self.update()
        elif event.button() == Qt.MouseButton.RightButton:
            self._show_menu(event.globalPosition().toPoint())

    def mouseMoveEvent(self, event) -> None:
        if self.drag_offset and event.buttons() & Qt.MouseButton.LeftButton:
            pos = event.globalPosition().toPoint() - self.drag_offset
            sw, sh = self._screen_size()
            cx, cy = clamp_desktop_position(pos.x(), pos.y(), self.width(), self.height(), sw, sh)
            self.move(cx, cy)

    def mouseReleaseEvent(self, event) -> None:
        self.drag_offset = None

    def mouseDoubleClickEvent(self, event) -> None:
        self._chat_dialog()

    def keyPressEvent(self, event) -> None:
        key = event.key()
        step = 16
        sw, sh = self._screen_size()
        if key in (Qt.Key.Key_Return, Qt.Key.Key_Enter, Qt.Key.Key_Space):
            self._chat_dialog()
        elif key in (Qt.Key.Key_M, Qt.Key.Key_Menu):
            self._show_menu(self.mapToGlobal(self.rect().center()))
        elif key == Qt.Key.Key_Left:
            cx, cy = clamp_desktop_position(self.x() - step, self.y(), self.width(), self.height(), sw, sh)
            self.move(cx, cy)
        elif key == Qt.Key.Key_Right:
            cx, cy = clamp_desktop_position(self.x() + step, self.y(), self.width(), self.height(), sw, sh)
            self.move(cx, cy)
        elif key == Qt.Key.Key_Up:
            cx, cy = clamp_desktop_position(self.x(), self.y() - step, self.width(), self.height(), sw, sh)
            self.move(cx, cy)
        elif key == Qt.Key.Key_Down:
            cx, cy = clamp_desktop_position(self.x(), self.y() + step, self.width(), self.height(), sw, sh)
            self.move(cx, cy)
        elif key == Qt.Key.Key_P:
            self.animation_paused = not self.animation_paused
            self.say("Animation paused" if self.animation_paused else "Animation resumed ✨", action="idle")
        elif key == Qt.Key.Key_Escape:
            self._toggle_visibility()
        else:
            super().keyPressEvent(event)

    def _chat_dialog(self) -> None:
        if self.chat_win is None:
            self.chat_win = MochiChatSettingsWindow(
                settings=self.settings,
                sync_client=self.sync,
                on_pet_reply=lambda text, act: self.say(text, action=act),
                on_settings_changed=self._on_settings_updated,
                on_clear_privacy=self._on_clear_privacy_data,
                activity_capabilities=self.activity_monitor.capabilities,
                parent=self,
            )
        self.chat_win.show()
        self.chat_win.raise_()
        self.chat_win.activateWindow()

    def _show_menu(self, pos) -> None:
        menu = QMenu()
        chat_act = menu.addAction(f"Talk & Companions ({self.settings.pet_name})")
        sync_act = menu.addAction("Cloud Sync Now")
        walk_act = menu.addAction(f"Auto-Walk: {'On' if self.settings.auto_walk else 'Off'}")
        anim_act = menu.addAction("Resume Animation" if self.animation_paused else "Pause Animation")
        scale_menu = menu.addMenu("Scale")
        scale_actions = {scale_menu.addAction(f"{s}x"): s for s in (0.8, 1.0, 1.3, 1.5)}
        pet_menu = menu.addMenu("Switch Pet Pack")
        self.packs = discover_pet_packs()
        pack_actions = {pet_menu.addAction(p.display_name): p for p in self.packs}
        menu.addSeparator()
        quit_act = menu.addAction("Quit")

        chosen = menu.exec(pos)
        if chosen == chat_act:
            self._chat_dialog()
        elif chosen == sync_act:
            self._sync_now()
        elif chosen == walk_act:
            self.settings.auto_walk = not self.settings.auto_walk
            save_settings(self.settings)
            self.say("Auto-walk ON 🐾" if self.settings.auto_walk else "Staying still!", action="idle")
        elif chosen == anim_act:
            self.animation_paused = not self.animation_paused
            self.say("Animation paused" if self.animation_paused else "Animation resumed ✨", action="idle")
        elif chosen in scale_actions:
            self.settings.scale = scale_actions[chosen]
            save_settings(self.settings)
            self._apply_scale()
            self.say(f"Scale {self.settings.scale}x ✨", action="wave")
        elif chosen in pack_actions:
            selected = pack_actions[chosen]
            self.settings.active_pet_id = selected.id
            self.settings.pet_name = selected.short_name or selected.display_name
            save_settings(self.settings)
            self._load_active_pet()
            intro = selected.personality.get("intro") or f"Hi! I'm {selected.display_name}!"
            self.say(str(intro), action="wave")
        elif chosen == quit_act:
            self.close()


def main() -> None:
    app = QApplication(sys.argv)
    _pet = DesktopPetOverlay()
    sys.exit(app.exec())
