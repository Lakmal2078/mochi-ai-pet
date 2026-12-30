from __future__ import annotations

import sys
from PySide6.QtCore import Qt, QTimer, QRect
from PySide6.QtGui import QColor, QFont, QPainter, QPen, QPixmap
from PySide6.QtWidgets import QApplication, QInputDialog, QMenu, QWidget

from .config import load_settings, save_settings
from .sprite_loader import cell_rect, discover_pet_packs
from .sync_client import HybridSyncClient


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
        self.bubble = ""
        self.bubble_ticks = 0
        self.reaction_ticks = 0
        self.drag_offset = None

        self._load_active_pet()
        w = int(192 * self.settings.scale)
        h = int(248 * self.settings.scale)
        self.resize(w, h)
        self.move(120, 120)

        self.timer = QTimer(self)
        self.timer.timeout.connect(self._tick)
        self.timer.start(130)
        self.show()

    def _load_active_pet(self) -> None:
        pack = next((p for p in self.packs if p.id == self.settings.active_pet_id), None)
        if pack is None and self.packs:
            pack = self.packs[0]
        if pack:
            self.pixmap = QPixmap(str(pack.spritesheet_path))

    def _tick(self) -> None:
        self.frame += 1
        if self.bubble_ticks > 0:
            self.bubble_ticks -= 1
            if self.bubble_ticks == 0:
                self.bubble = ""
        if self.reaction_ticks > 0:
            self.reaction_ticks -= 1
            if self.reaction_ticks == 0:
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
            self.move(event.globalPosition().toPoint() - self.drag_offset)

    def mouseReleaseEvent(self, event) -> None:
        self.drag_offset = None

    def mouseDoubleClickEvent(self, event) -> None:
        self._chat_dialog()

    def _chat_dialog(self) -> None:
        msg, ok = QInputDialog.getText(self, f"Talk to {self.settings.pet_name}", "You:")
        if ok and msg.strip():
            res = self.sync.chat(msg.strip())
            self.say(res.reply, action="ready" if res.mood == "excited" else "wave")

    def _show_menu(self, pos) -> None:
        menu = QMenu()
        chat_act = menu.addAction(f"Talk to {self.settings.pet_name}")
        sync_act = menu.addAction("Cloud Sync Now")
        pet_menu = menu.addMenu("Switch Pet Pack")
        pack_actions = {pet_menu.addAction(p.display_name): p for p in self.packs}
        menu.addSeparator()
        quit_act = menu.addAction("Quit")

        chosen = menu.exec(pos)
        if chosen == chat_act:
            self._chat_dialog()
        elif chosen == sync_act:
            data = self.sync.pull_sync()
            self.say("Synced! ✨" if data else "Offline mode active 🐾", action="ready")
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
