from __future__ import annotations

import sys
from typing import Tuple
from PySide6.QtCore import Qt, QTimer, QRect
from PySide6.QtGui import QColor, QFont, QIcon, QPainter, QPen, QPixmap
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


class DesktopPetOverlay(QWidget):
    def __init__(self):
        self.settings = load_settings()
        flags = Qt.WindowType.FramelessWindowHint | Qt.WindowType.Tool
        if self.settings.always_on_top:
            flags |= Qt.WindowType.WindowStaysOnTopHint
        super().__init__(None, flags)

        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
        self.setAttribute(Qt.WidgetAttribute.WA_NoSystemBackground)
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
        self.reaction_ticks = 0
        self.drag_offset = None
        self.chat_win = None
        self.tray_icon = None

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
        menu.addAction("Show / Hide Pet", lambda: self.setVisible(not self.isVisible()))
        menu.addAction("Cloud Sync Now", self._sync_now)
        menu.addSeparator()
        menu.addAction("Quit", self.close)
        tray.setContextMenu(menu)
        tray.show()
        self.tray_icon = tray

    def _sync_now(self) -> None:
        self.sync.push_offline_messages()
        data = self.sync.pull_sync()
        self.say("Synced! ✨" if data else "Offline mode active 🐾", action="ready")

    def _apply_scale(self) -> None:
        w = int(192 * self.settings.scale)
        h = int(248 * self.settings.scale)
        self.resize(w, h)
        self._clamp_to_screen()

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
        self.frame += 1
        self.tick_counter += 1
        if self.bubble_ticks > 0:
            self.bubble_ticks -= 1
            if self.bubble_ticks == 0:
                self.bubble = ""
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
        self.bubble = text[:110]
        self.bubble_ticks = 45
        self.action = action
        self.reaction_ticks = 16
        self.sync.notify_antigravity_pet(action)
        self.update()

    def paintEvent(self, event) -> None:
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
        top_pad = int(40 * self.settings.scale)

        if self.bubble:
            p.setPen(QPen(QColor("#f2b8c1"), 1.5))
            p.setBrush(QColor(255, 250, 247, 240))
            p.drawRoundedRect(4, 2, self.width() - 8, top_pad - 4, 12, 12)
            p.setPen(QColor("#493642"))
            p.setFont(QFont("Sans", max(8, int(8 * self.settings.scale))))
            p.drawText(10, 4, self.width() - 20, top_pad - 8, Qt.TextFlag.TextWordWrap, self.bubble)

        if not self.pixmap.isNull():
            sx, sy, sw, sh = cell_rect(self.action, self.frame, self.pixmap.width(), self.pixmap.height())
            dst = QRect(0, top_pad, self.width(), self.height() - top_pad)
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
        walk_act = menu.addAction(f"Auto-Walk: {'ON' if self.settings.auto_walk else 'OFF'}")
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
