from __future__ import annotations

from typing import Callable, Optional
from PySide6.QtCore import Qt
from PySide6.QtWidgets import (
    QCheckBox,
    QComboBox,
    QDialog,
    QFormLayout,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QPushButton,
    QTabWidget,
    QTextBrowser,
    QVBoxLayout,
    QWidget,
)

from .config import DesktopSettings, save_settings
from .sync_client import HybridSyncClient

MOCHI_TOKENS = {
    "primary": "#D96C8A",
    "primary_hover": "#C25775",
    "blossom": "#F2B8C1",
    "peach": "#E8B7A8",
    "bg": "#FFFAF7",
    "surface": "#FFFFFF",
    "surface_soft": "#FFF0EC",
    "text_primary": "#493642",
    "text_muted": "#8B6571",
    "success": "#5FA882",
    "warning": "#E09F5A",
    "error": "#D65A65",
}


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

        self.setWindowTitle(f"{settings.pet_name} AI Pet — Chat & Settings")
        self.resize(440, 520)
        self.setStyleSheet(
            """
            QDialog { background-color: #fffaf7; color: #493642; }
            QTextBrowser { background-color: #ffffff; border: 1px solid #f2b8c1; border-radius: 10px; padding: 8px; }
            QLineEdit, QComboBox { background-color: #ffffff; border: 1px solid #e8b7a8; border-radius: 8px; padding: 6px; }
            QPushButton { background-color: #d96c8a; color: white; border: none; border-radius: 8px; padding: 7px 14px; font-weight: bold; }
            QPushButton:hover { background-color: #c25775; }
            """
        )

        root = QVBoxLayout(self)
        tabs = QTabWidget()
        tabs.addTab(self._build_chat_tab(), "💬 Chat")
        tabs.addTab(self._build_settings_tab(), "⚙️ Settings & Sync")
        root.addWidget(tabs)
        self._refresh_history()

    def _build_chat_tab(self) -> QWidget:
        tab = QWidget()
        layout = QVBoxLayout(tab)

        header = QHBoxLayout()
        self.status_label = QLabel(f"🐾 {self.settings.pet_name} • Mode: {self.settings.ai_mode}")
        sync_btn = QPushButton("Sync Now")
        sync_btn.clicked.connect(self._on_sync_now)
        header.addWidget(self.status_label)
        header.addStretch()
        header.addWidget(sync_btn)
        layout.addLayout(header)

        self.chat_view = QTextBrowser()
        self.chat_view.setOpenExternalLinks(True)
        layout.addWidget(self.chat_view)

        row = QHBoxLayout()
        self.input_box = QLineEdit()
        self.input_box.setPlaceholderText("මෝචිට සිංහලෙන් හෝ English වලින් පණිවිඩයක් ලියන්න...")
        self.input_box.returnPressed.connect(self._on_send)
        send_btn = QPushButton("Send")
        send_btn.clicked.connect(self._on_send)
        row.addWidget(self.input_box)
        row.addWidget(send_btn)
        layout.addLayout(row)
        return tab

    def _build_settings_tab(self) -> QWidget:
        tab = QWidget()
        form = QFormLayout(tab)

        self.name_edit = QLineEdit(self.settings.pet_name)
        self.sync_url_edit = QLineEdit(self.settings.sync_server_url)
        self.sync_url_edit.setPlaceholderText("https://mochi-ai-pet-backend.<subdomain>.workers.dev")
        self.sync_token_edit = QLineEdit(self.settings.sync_token)
        self.sync_token_edit.setEchoMode(QLineEdit.EchoMode.Password)
        self.ollama_url_edit = QLineEdit(self.settings.ollama_url)
        self.ollama_model_edit = QLineEdit(self.settings.ollama_model)

        self.mode_combo = QComboBox()
        self.mode_combo.addItems(["hybrid", "cloud", "ollama", "offline"])
        idx = self.mode_combo.findText(self.settings.ai_mode)
        if idx >= 0:
            self.mode_combo.setCurrentIndex(idx)

        self.auto_walk_cb = QCheckBox("Enable Auto-Walk Roaming")
        self.auto_walk_cb.setChecked(self.settings.auto_walk)

        save_btn = QPushButton("Save Settings")
        save_btn.clicked.connect(self._on_save_settings)

        form.addRow("Pet Name:", self.name_edit)
        form.addRow("AI Mode:", self.mode_combo)
        form.addRow("Sync Worker URL:", self.sync_url_edit)
        form.addRow("Sync Token:", self.sync_token_edit)
        form.addRow("Ollama URL:", self.ollama_url_edit)
        form.addRow("Ollama Model:", self.ollama_model_edit)
        form.addRow("", self.auto_walk_cb)
        form.addRow("", save_btn)
        return tab

    def _refresh_history(self) -> None:
        msgs = self.sync.cache.list_messages(limit=60)
        if not msgs:
            self.chat_view.setHtml(
                f"<p style='color:#8b6571;'>{self.settings.pet_name} සමඟ කතා කරන්න! 🐾</p>"
            )
            return
        chunks = []
        for m in msgs:
            is_user = m["role"] == "user"
            align = "right" if is_user else "left"
            bg = "#d96c8a" if is_user else "#fff0ec"
            fg = "#ffffff" if is_user else "#493642"
            safe_text = (
                m["content"]
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
            )
            chunks.append(
                f"<div style='text-align:{align}; margin:6px 0;'>"
                f"<span style='background:{bg}; color:{fg}; padding:6px 10px; border-radius:10px; display:inline-block;'>"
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

    def _on_send(self) -> None:
        text = self.input_box.text().strip()
        if not text:
            return
        self.input_box.clear()
        res = self.sync.chat(text)
        self._refresh_history()
        self._set_status(f"🐾 {self.settings.pet_name} • Provider: {res.provider}", "info")
        self.on_pet_reply(res.reply, "ready" if res.mood == "excited" else "wave")

    def _on_sync_now(self) -> None:
        self.sync.push_offline_messages()
        data = self.sync.pull_sync()
        self._refresh_history()
        if data:
            self._set_status("✨ Cloud Sync සාර්ථකයි!", "success")
        else:
            self._set_status("🐾 Offline mode (Sync server වින්‍යාස කර නැත)", "warning")

    def _on_save_settings(self) -> None:
        self.settings.pet_name = self.name_edit.text().strip() or "Mochi"
        self.settings.ai_mode = self.mode_combo.currentText()
        self.settings.sync_server_url = self.sync_url_edit.text().strip()
        self.settings.sync_token = self.sync_token_edit.text().strip()
        self.settings.ollama_url = self.ollama_url_edit.text().strip()
        self.settings.ollama_model = self.ollama_model_edit.text().strip() or "qwen2.5:3b"
        self.settings.auto_walk = self.auto_walk_cb.isChecked()
        save_settings(self.settings)
        self.on_settings_changed(self.settings)
        self._set_status("✅ සැකසුම් සුරකින ලදී!", "success")
