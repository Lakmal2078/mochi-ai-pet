from __future__ import annotations

import html
from typing import Callable, Optional
from PySide6.QtCore import Qt
from PySide6.QtGui import QCloseEvent
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QDialog,
    QFormLayout,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QMessageBox,
    QPushButton,
    QTabWidget,
    QTextBrowser,
    QVBoxLayout,
    QWidget,
)

from .config import DesktopSettings, save_settings
from .sync_client import HybridSyncClient

# WCAG AA compliant palette tokens (>= 4.5:1 text contrast on light surfaces)
MOCHI_TOKENS = {
    "primary": "#B84266",
    "primary_hover": "#9E3354",
    "focus_ring": "#8B2748",
    "blossom": "#F2B8C1",
    "peach": "#E8B7A8",
    "bg": "#FFFAF7",
    "surface": "#FFFFFF",
    "surface_soft": "#FFF0EC",
    "text_primary": "#493642",
    "text_muted": "#7B5763",
    "success": "#2E7D57",
    "warning": "#9A5B13",
    "error": "#B83241",
}

AI_MODE_OPTIONS = [
    ("Hybrid", "hybrid"),
    ("Cloud", "cloud"),
    ("Ollama", "ollama"),
    ("Offline", "offline"),
]


class MochiChatSettingsWindow(QDialog):
    """Full Chat & Settings GUI window for the Linux Desktop Pet."""

    def __init__(
        self,
        settings: DesktopSettings,
        sync_client: HybridSyncClient,
        on_pet_reply: Callable[[str, str], None],
        on_settings_changed: Callable[[DesktopSettings], None],
        parent: Optional[QWidget] = None,
    ):
        super().__init__(parent)
        self.settings = settings
        self.sync = sync_client
        self.on_pet_reply = on_pet_reply
        self.on_settings_changed = on_settings_changed
        self._busy = False

        self.setWindowTitle(f"{settings.pet_name} AI Pet — Chat & Settings")
        self.resize(440, 520)
        self.setStyleSheet(
            f"""
            QDialog {{ background-color: {MOCHI_TOKENS['bg']}; color: {MOCHI_TOKENS['text_primary']}; }}
            QLabel, QCheckBox {{ color: {MOCHI_TOKENS['text_primary']}; }}
            QTextBrowser {{
                background-color: {MOCHI_TOKENS['surface']};
                color: {MOCHI_TOKENS['text_primary']};
                border: 1px solid {MOCHI_TOKENS['blossom']};
                border-radius: 10px;
                padding: 8px;
            }}
            QLineEdit, QComboBox {{
                background-color: {MOCHI_TOKENS['surface']};
                color: {MOCHI_TOKENS['text_primary']};
                border: 1px solid {MOCHI_TOKENS['peach']};
                border-radius: 8px;
                padding: 6px;
            }}
            QLineEdit:focus, QComboBox:focus {{
                border: 2px solid {MOCHI_TOKENS['focus_ring']};
            }}
            QComboBox QAbstractItemView {{
                background-color: {MOCHI_TOKENS['surface']};
                color: {MOCHI_TOKENS['text_primary']};
                selection-background-color: {MOCHI_TOKENS['surface_soft']};
                selection-color: {MOCHI_TOKENS['text_primary']};
            }}
            QPushButton {{
                background-color: {MOCHI_TOKENS['primary']};
                color: #FFFFFF;
                border: 2px solid transparent;
                border-radius: 8px;
                padding: 7px 14px;
                font-weight: bold;
            }}
            QPushButton:hover {{ background-color: {MOCHI_TOKENS['primary_hover']}; }}
            QPushButton:focus {{ border: 2px solid {MOCHI_TOKENS['focus_ring']}; }}
            QPushButton:disabled {{ background-color: {MOCHI_TOKENS['blossom']}; color: {MOCHI_TOKENS['text_primary']}; }}
            """
        )

        root = QVBoxLayout(self)
        self.tabs = QTabWidget()
        self.tabs.addTab(self._build_chat_tab(), "💬 Chat")
        self.tabs.addTab(self._build_settings_tab(), "⚙️ Settings & Sync")
        root.addWidget(self.tabs)
        self._refresh_history()

    def _build_chat_tab(self) -> QWidget:
        tab = QWidget()
        layout = QVBoxLayout(tab)

        header = QHBoxLayout()
        self.status_label = QLabel(f"🐾 {self.settings.pet_name} • Mode: {self.settings.ai_mode.title()}")
        self.status_label.setWordWrap(True)
        self.sync_btn = QPushButton("Sync Now")
        self.sync_btn.clicked.connect(self._on_sync_now)
        header.addWidget(self.status_label, 1)
        header.addWidget(self.sync_btn)
        layout.addLayout(header)

        self.chat_view = QTextBrowser()
        self.chat_view.setOpenExternalLinks(True)
        self.chat_view.setAccessibleName("Chat history")
        layout.addWidget(self.chat_view)

        row = QHBoxLayout()
        self.input_box = QLineEdit()
        self.input_box.setAccessibleName(f"Message {self.settings.pet_name}")
        self.input_box.setPlaceholderText("මෝචිට සිංහලෙන් හෝ English වලින් පණිවිඩයක් ලියන්න…")
        self.input_box.returnPressed.connect(self._on_send)
        self.send_btn = QPushButton("Send")
        self.send_btn.clicked.connect(self._on_send)
        row.addWidget(self.input_box)
        row.addWidget(self.send_btn)
        layout.addLayout(row)
        return tab

    def _build_settings_tab(self) -> QWidget:
        tab = QWidget()
        form = QFormLayout(tab)

        self.name_edit = QLineEdit(self.settings.pet_name)
        self.name_edit.setPlaceholderText("e.g., Mochi…")
        self.sync_url_edit = QLineEdit(self.settings.sync_server_url)
        self.sync_url_edit.setPlaceholderText("https://mochi-ai-pet-backend.example.workers.dev…")
        self.sync_token_edit = QLineEdit(self.settings.sync_token)
        self.sync_token_edit.setPlaceholderText("Paste bearer token…")
        self.sync_token_edit.setEchoMode(QLineEdit.EchoMode.Password)
        self.ollama_url_edit = QLineEdit(self.settings.ollama_url)
        self.ollama_url_edit.setPlaceholderText("http://127.0.0.1:11434…")
        self.ollama_model_edit = QLineEdit(self.settings.ollama_model)
        self.ollama_model_edit.setPlaceholderText("qwen2.5:3b…")

        self.mode_combo = QComboBox()
        for label, value in AI_MODE_OPTIONS:
            self.mode_combo.addItem(label, value)
        idx = self.mode_combo.findData(self.settings.ai_mode)
        if idx >= 0:
            self.mode_combo.setCurrentIndex(idx)

        self.auto_walk_cb = QCheckBox("Enable Auto-Walk Roaming")
        self.auto_walk_cb.setChecked(self.settings.auto_walk)

        self.save_btn = QPushButton("Save Settings")
        self.save_btn.clicked.connect(self._on_save_settings)

        form.addRow("Pet Name:", self.name_edit)
        form.addRow("AI Mode:", self.mode_combo)
        form.addRow("Sync Worker URL:", self.sync_url_edit)
        form.addRow("Sync Token:", self.sync_token_edit)
        form.addRow("Ollama URL:", self.ollama_url_edit)
        form.addRow("Ollama Model:", self.ollama_model_edit)
        form.addRow("", self.auto_walk_cb)
        form.addRow("", self.save_btn)
        return tab

    def _has_unsaved_settings(self) -> bool:
        return (
            (self.name_edit.text().strip() or "Mochi") != self.settings.pet_name
            or (self.mode_combo.currentData() or "hybrid") != self.settings.ai_mode
            or self.sync_url_edit.text().strip() != self.settings.sync_server_url
            or self.sync_token_edit.text().strip() != self.settings.sync_token
            or self.ollama_url_edit.text().strip() != self.settings.ollama_url
            or (self.ollama_model_edit.text().strip() or "qwen2.5:3b") != self.settings.ollama_model
            or self.auto_walk_cb.isChecked() != self.settings.auto_walk
        )

    def closeEvent(self, event: QCloseEvent) -> None:
        if self._has_unsaved_settings():
            choice = QMessageBox.question(
                self,
                "Unsaved Settings",
                "You have unsaved settings changes. Save before closing?",
                QMessageBox.StandardButton.Save
                | QMessageBox.StandardButton.Discard
                | QMessageBox.StandardButton.Cancel,
                QMessageBox.StandardButton.Save,
            )
            if choice == QMessageBox.StandardButton.Save:
                self._on_save_settings()
                event.accept()
                return
            if choice == QMessageBox.StandardButton.Cancel:
                event.ignore()
                return
        event.accept()

    def _refresh_history(self) -> None:
        msgs = self.sync.cache.list_messages(limit=60)
        safe_pet_name = html.escape(self.settings.pet_name)
        if not msgs:
            self.chat_view.setHtml(
                f"<p style='color:{MOCHI_TOKENS['text_muted']};'>{safe_pet_name} සමඟ කතා කරන්න! 🐾</p>"
            )
            return
        chunks = []
        for m in msgs:
            is_user = m["role"] == "user"
            align = "right" if is_user else "left"
            bg = MOCHI_TOKENS["primary"] if is_user else MOCHI_TOKENS["surface_soft"]
            fg = "#FFFFFF" if is_user else MOCHI_TOKENS["text_primary"]
            safe_text = html.escape(m["content"])
            chunks.append(
                f"<div style='text-align:{align}; margin:6px 0;'>"
                f"<span style='background:{bg}; color:{fg}; padding:6px 10px; border-radius:10px; "
                f"display:inline-block; overflow-wrap:break-word; word-wrap:break-word;'>"
                f"{safe_text}</span></div>"
            )
        self.chat_view.setHtml("".join(chunks))
        sb = self.chat_view.verticalScrollBar()
        sb.setValue(sb.maximum())

    def _set_status(self, text: str, tone: str = "info") -> None:
        tone_colors = {
            "info": MOCHI_TOKENS["text_primary"],
            "success": MOCHI_TOKENS["success"],
            "warning": MOCHI_TOKENS["warning"],
            "error": MOCHI_TOKENS["error"],
        }
        color = tone_colors.get(tone, MOCHI_TOKENS["text_primary"])
        self.status_label.setStyleSheet(f"color: {color}; font-weight: 600;")
        self.status_label.setText(text)

    def _set_busy(self, busy: bool, send_label: str = "Send", sync_label: str = "Sync Now") -> None:
        self._busy = busy
        self.send_btn.setEnabled(not busy)
        self.sync_btn.setEnabled(not busy)
        self.input_box.setEnabled(not busy)
        self.send_btn.setText(send_label)
        self.sync_btn.setText(sync_label)
        QApplication.processEvents()

    def _on_send(self) -> None:
        if self._busy:
            return
        text = self.input_box.text().strip()
        if not text:
            return
        self.input_box.clear()
        self._set_busy(True, send_label="Sending…")
        try:
            res = self.sync.chat(text)
            self._refresh_history()
            self._set_status(f"🐾 {self.settings.pet_name} • Provider: {res.provider}", "info")
            self.on_pet_reply(res.reply, "ready" if res.mood == "excited" else "wave")
        finally:
            self._set_busy(False)
            self.input_box.setFocus()

    def _on_sync_now(self) -> None:
        if self._busy:
            return
        self._set_busy(True, sync_label="Syncing…")
        try:
            self.sync.push_offline_messages()
            data = self.sync.pull_sync()
            self._refresh_history()
            if data:
                self._set_status("✨ Cloud Sync සාර්ථකයි!", "success")
            else:
                self._set_status(
                    "🐾 Offline mode — Settings & Sync ටැබයෙන් Sync Worker URL සහ Token වින්‍යාස කරන්න.",
                    "warning",
                )
        finally:
            self._set_busy(False)

    def _on_save_settings(self) -> None:
        self.settings.pet_name = self.name_edit.text().strip() or "Mochi"
        self.settings.ai_mode = str(self.mode_combo.currentData() or "hybrid")
        self.settings.sync_server_url = self.sync_url_edit.text().strip()
        self.settings.sync_token = self.sync_token_edit.text().strip()
        self.settings.ollama_url = self.ollama_url_edit.text().strip()
        self.settings.ollama_model = self.ollama_model_edit.text().strip() or "qwen2.5:3b"
        self.settings.auto_walk = self.auto_walk_cb.isChecked()
        save_settings(self.settings)
        self.setWindowTitle(f"{self.settings.pet_name} AI Pet — Chat & Settings")
        self.input_box.setAccessibleName(f"Message {self.settings.pet_name}")
        self.on_settings_changed(self.settings)
        self._set_status("✅ සැකසුම් සුරකින ලදී!", "success")
