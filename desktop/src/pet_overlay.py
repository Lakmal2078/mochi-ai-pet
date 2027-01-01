from __future__ import annotations

import sys
from typing import Tuple
from PySide6.QtCore import Qt, QTimer, QRect
from PySide6.QtGui import QColor, QFont, QFontMetrics, QIcon, QPainter, QPen, QPixmap
from PySide6.QtWidgets import QApplication, QMenu, QSystemTrayIcon, QWidget

from .chat_window import MochiChatSettingsWindow
from .config import load_settings, save_settings
from .sprite_loader import cell_rect, discover_pet_packs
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
        self.pixmap = QPixmap()
        self.action = "idle"
        self.frame = 0
        self.tick_counter = 0
        self.walk_dir = 1
        self.bubble = ""
        self.bubble_ticks = 0
        self.bubble_w = 0
        self.bubble_h = 0
        self.reaction_ticks = 0
        self.drag_offset = None
        self.animation_paused = False
        self.chat_win = None
        self.tray_icon = None
        self.toggle_vis_action = None

        self._load_active_pet()
        self._apply_scale()
        self._setup_tray()
        self.move(120, 120)

        self.timer = QTimer(self)
        self.timer.timeout.connect(self._tick)
        self.timer.start(130)
        self.show()

    def _setup_tray(self) -> None:
        if not QSystemTrayIcon.isSystemTrayAvailable():
            return
        tray = QSystemTrayIcon(self)
        if not self.pixmap.isNull():
            sx, sy, sw, sh = cell_rect("idle", 0, self.pixmap.width(), self.pixmap.height())
            tray.setIcon(QIcon(self.pixmap.copy(sx, sy, sw, sh)))
        tray.setToolTip(f"{self.settings.pet_name} AI Pet")
        menu = QMenu()
        menu.addAction("Open Chat & Settings", self._chat_dialog)
        self.toggle_vis_action = menu.addAction("Hide Pet", self._toggle_visibility)
        menu.addAction("Cloud Sync Now", self._sync_now)
        menu.addSeparator()
        menu.addAction("Quit", self.close)
        tray.setContextMenu(menu)
        tray.show()
        self.tray_icon = tray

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

    def _clamp_to_screen(self) -> None:
        sw, sh = self._screen_size()
        nx, ny = clamp_desktop_position(self.x(), self.y(), self.width(), self.height(), sw, sh)
        if nx != self.x() or ny != self.y():
            self.move(nx, ny)

    def _load_active_pet(self) -> None:
        pack = next((p for p in self.packs if p.id == self.settings.active_pet_id), None)
        if pack is None and self.packs:
            pack = self.packs[0]
        if pack:
            self.pixmap = QPixmap(str(pack.spritesheet_path))

    def _tick(self) -> None:
        if self.bubble_ticks > 0:
            self.bubble_ticks -= 1
            if self.bubble_ticks == 0:
                self.bubble = ""
                self._update_window_for_bubble()
        if self.animation_paused:
            self.update()
            return
        self.frame += 1
        self.tick_counter += 1
        if self.reaction_ticks > 0:
            self.reaction_ticks -= 1
            if self.reaction_ticks == 0:
                self.action = "idle"
        elif self.settings.auto_walk and self.drag_offset is None:
            cycle = self.tick_counter % 90
            if 60 <= cycle <= 84:
                self.action = "walk_right" if self.walk_dir > 0 else "walk_left"
                sw, sh = self._screen_size()
                target_x = self.x() + self.walk_dir * 4
                clamped_x, clamped_y = clamp_desktop_position(
                    target_x, self.y(), self.width(), self.height(), sw, sh
                )
                if clamped_x != target_x:
                    self.walk_dir = -self.walk_dir
                self.move(clamped_x, clamped_y)
            elif cycle == 85:
                self.walk_dir = -self.walk_dir
                self.action = "idle"
        self.update()

    def say(self, text: str, action: str = "wave") -> None:
        clean = " ".join(text.split()).strip()
        if len(clean) > 220:
            clean = clean[:219].rstrip() + "…"
        self.bubble = clean
        self.bubble_ticks = max(38, min(75, 36 + len(clean) // 4))
        self.action = action
        self.reaction_ticks = 16
        self._update_window_for_bubble()
        self.sync.notify_antigravity_pet(action)
        self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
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
            p.setPen(QPen(QColor("#f2b8c1"), 1.5))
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

        if not self.pixmap.isNull():
            sx, sy, sw, sh = cell_rect(self.action, self.frame, self.pixmap.width(), self.pixmap.height())
            dst = QRect(pet_x, pet_y, pet_w, pet_h)
            p.drawPixmap(dst, self.pixmap, QRect(sx, sy, sw, sh))

    def mousePressEvent(self, event) -> None:
        if event.button() == Qt.MouseButton.LeftButton:
            self.drag_offset = event.globalPosition().toPoint() - self.frameGeometry().topLeft()
            self.say("Mrrp! ฅ^•ﻌ•^ฅ", action="jump")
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
                on_settings_changed=lambda _s: self._apply_scale(),
                parent=self,
            )
        self.chat_win.show()
        self.chat_win.raise_()
        self.chat_win.activateWindow()

    def _show_menu(self, pos) -> None:
        menu = QMenu()
        chat_act = menu.addAction(f"Talk to {self.settings.pet_name}")
        sync_act = menu.addAction("Cloud Sync Now")
        walk_act = menu.addAction(f"Auto-Walk: {'On' if self.settings.auto_walk else 'Off'}")
        anim_act = menu.addAction("Resume Animation" if self.animation_paused else "Pause Animation")
        scale_menu = menu.addMenu("Scale")
        scale_actions = {scale_menu.addAction(f"{s}x"): s for s in (0.8, 1.0, 1.3, 1.5)}
        pet_menu = menu.addMenu("Switch Pet Pack")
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
            save_settings(self.settings)
            self._load_active_pet()
            self.say(f"Hi! I'm {selected.display_name}!", action="wave")
        elif chosen == quit_act:
            self.close()


def main() -> None:
    app = QApplication(sys.argv)
    _pet = DesktopPetOverlay()
    sys.exit(app.exec())
