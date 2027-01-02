from __future__ import annotations

import html
from pathlib import Path
import time
from typing import Callable, Optional
from PySide6.QtCore import QSize, Qt, QTimer
from PySide6.QtGui import QCloseEvent, QIcon, QPixmap
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QDialog,
    QFileDialog,
    QFormLayout,
    QGroupBox,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMessageBox,
    QPushButton,
    QScrollArea,
    QSpinBox,
    QTabWidget,
    QTextBrowser,
    QVBoxLayout,
    QWidget,
)

from .activity_monitor import MonitorCapabilities
from .config import DesktopSettings, save_settings
from .pet_state_machine import ALL_33_STATES, EXTENDED_TO_V3_ACTION
from .sprite_loader import (
    PetPack,
    cell_rect,
    discover_pet_packs,
    export_pet_pack_zip,
    import_pet_pack_zip,
)
from .sync_client import HybridSyncClient

# WCAG AA compliant Sakura Mochi palette tokens (>= 4.5:1 text contrast on light surfaces)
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

ANIMATION_MODE_OPTIONS = [
    ("Full Motion", "full"),
    ("Reduced Motion", "reduced"),
    ("Disabled (Still Frame)", "disabled"),
]


class MochiChatSettingsWindow(QDialog):
    """Full Chat, Companion Selector + 33-State Preview Gallery, and Settings GUI for Linux Desktop."""

    def __init__(
        self,
        settings: DesktopSettings,
        sync_client: HybridSyncClient,
        on_pet_reply: Callable[[str, str], None],
        on_settings_changed: Callable[[DesktopSettings], None],
        on_clear_privacy: Optional[Callable[[], None]] = None,
        activity_capabilities: Optional[MonitorCapabilities] = None,
        parent: Optional[QWidget] = None,
    ):
        super().__init__(parent)
        self.settings = settings
        self.sync = sync_client
        self.on_pet_reply = on_pet_reply
        self.on_settings_changed = on_settings_changed
        self.on_clear_privacy = on_clear_privacy
        self.activity_capabilities = activity_capabilities
        self._busy = False
        self._packs: list[PetPack] = discover_pet_packs()
        self._preview_pack: Optional[PetPack] = None
        self._preview_state: str = "idle"
        self._preview_start_ms: int = int(time.monotonic() * 1000)
        self._preview_frame_idx: int = 0
        self._preview_sheet_cache: dict[Path, QPixmap] = {}

        self.setWindowTitle(f"{settings.pet_name} AI Pet — Chat, Companions & Settings")
        self.resize(540, 620)
        self.setStyleSheet(
            f"""
            QDialog {{ background-color: {MOCHI_TOKENS['bg']}; color: {MOCHI_TOKENS['text_primary']}; }}
            QLabel, QCheckBox, QGroupBox {{ color: {MOCHI_TOKENS['text_primary']}; }}
            QGroupBox {{
                border: 1px solid {MOCHI_TOKENS['blossom']};
                border-radius: 10px;
                margin-top: 10px;
                padding: 10px 8px 8px 8px;
                font-weight: 600;
            }}
            QGroupBox::title {{ subcontrol-origin: margin; left: 10px; padding: 0 4px; }}
            QTextBrowser, QListWidget {{
                background-color: {MOCHI_TOKENS['surface']};
                color: {MOCHI_TOKENS['text_primary']};
                border: 1px solid {MOCHI_TOKENS['blossom']};
                border-radius: 10px;
                padding: 6px;
            }}
            QLineEdit, QComboBox, QSpinBox {{
                background-color: {MOCHI_TOKENS['surface']};
                color: {MOCHI_TOKENS['text_primary']};
                border: 1px solid {MOCHI_TOKENS['peach']};
                border-radius: 8px;
                padding: 6px;
            }}
            QLineEdit:focus, QComboBox:focus, QSpinBox:focus {{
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
        self.tabs.addTab(self._build_companions_tab(), "🐾 Companions & Gallery")
        self.tabs.addTab(self._build_settings_tab(), "⚙️ Settings & Privacy")
        root.addWidget(self.tabs)
        self._refresh_history()

        self._preview_timer = QTimer(self)
        self._preview_timer.timeout.connect(self._tick_preview)
        self._preview_timer.start(110)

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

    def _build_companions_tab(self) -> QWidget:
        tab = QWidget()
        layout = QVBoxLayout(tab)

        top_bar = QHBoxLayout()
        self.pack_count_label = QLabel(f"Companions ({len(self._packs)})")
        self.pack_count_label.setStyleSheet("font-weight: bold;")
        import_btn = QPushButton("Import .zip")
        import_btn.clicked.connect(self._on_import_zip)
        export_btn = QPushButton("Export Selected")
        export_btn.clicked.connect(self._on_export_zip)
        top_bar.addWidget(self.pack_count_label, 1)
        top_bar.addWidget(import_btn)
        top_bar.addWidget(export_btn)
        layout.addLayout(top_bar)

        self.pet_list = QListWidget()
        self.pet_list.setIconSize(QSize(44, 44))
        self.pet_list.currentRowChanged.connect(self._on_preview_pack_changed)
        layout.addWidget(self.pet_list, 2)

        # Animation Preview Gallery Card
        gallery_box = QGroupBox("Animation Preview Gallery (33 States)")
        g_layout = QHBoxLayout(gallery_box)

        left_col = QVBoxLayout()
        self.preview_canvas = QLabel()
        self.preview_canvas.setFixedSize(144, 144)
        self.preview_canvas.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.preview_canvas.setStyleSheet(
            f"background-color: {MOCHI_TOKENS['surface_soft']}; border: 1px solid {MOCHI_TOKENS['blossom']}; border-radius: 12px;"
        )
        self.preview_meta_label = QLabel("")
        self.preview_meta_label.setWordWrap(True)
        self.preview_meta_label.setStyleSheet(f"color: {MOCHI_TOKENS['text_muted']}; font-size: 11px;")
        self.activate_pet_btn = QPushButton("Use This Companion")
        self.activate_pet_btn.clicked.connect(self._on_activate_selected_pet)
        left_col.addWidget(self.preview_canvas, alignment=Qt.AlignmentFlag.AlignCenter)
        left_col.addWidget(self.preview_meta_label)
        left_col.addWidget(self.activate_pet_btn)
        g_layout.addLayout(left_col, 1)

        right_col = QVBoxLayout()
        right_col.addWidget(QLabel("Select State to Preview:"))
        self.state_list = QListWidget()
        for st in ALL_33_STATES:
            self.state_list.addItem(st)
        self.state_list.setCurrentRow(0)
        self.state_list.currentTextChanged.connect(self._on_preview_state_changed)
        right_col.addWidget(self.state_list)
        g_layout.addLayout(right_col, 1)

        layout.addWidget(gallery_box, 2)
        self._populate_pet_list()
        return tab

    def _populate_pet_list(self) -> None:
        self._packs = discover_pet_packs()
        self.pack_count_label.setText(f"Companions ({len(self._packs)})")
        self.pet_list.clear()
        active_row = 0
        for idx, pack in enumerate(self._packs):
            badge = " • 33-State" if pack.supports_extended_states else " • v3"
            active_tag = " [Active]" if pack.id == self.settings.active_pet_id else ""
            item = QListWidgetItem(f"{pack.display_name}{badge}{active_tag}\n{pack.description[:70]}")
            thumb = self._pack_thumb_pixmap(pack)
            if thumb is not None and not thumb.isNull():
                item.setIcon(QIcon(thumb))
            self.pet_list.addItem(item)
            if pack.id == self.settings.active_pet_id:
                active_row = idx
        if self._packs:
            self.pet_list.setCurrentRow(active_row)

    def _pack_thumb_pixmap(self, pack: PetPack) -> Optional[QPixmap]:
        if pack.thumbnail_path and pack.thumbnail_path.is_file():
            return QPixmap(str(pack.thumbnail_path))
        pm = QPixmap(str(pack.spritesheet_path))
        if pm.isNull():
            return None
        sx, sy, sw, sh = cell_rect("idle", 0, pm.width(), pm.height())
        return pm.copy(sx, sy, sw, sh)

    def _on_preview_pack_changed(self, row: int) -> None:
        if 0 <= row < len(self._packs):
            self._preview_pack = self._packs[row]
            self._preview_sheet_cache.clear()
            self._preview_start_ms = int(time.monotonic() * 1000)
            self._preview_frame_idx = 0
            pack = self._preview_pack
            ext_info = (
                f"{len(pack.extended_animations.states)} animated states"
                if pack.extended_animations
                else "v3 standard grid"
            )
            self.preview_meta_label.setText(f"{pack.display_name} ({pack.species}) • {ext_info}")
            self._tick_preview()

    def _on_preview_state_changed(self, state_name: str) -> None:
        if state_name:
            self._preview_state = state_name
            self._preview_start_ms = int(time.monotonic() * 1000)
            self._preview_frame_idx = 0
            self._tick_preview()

    def _tick_preview(self) -> None:
        pack = self._preview_pack
        if pack is None or not self.isVisible():
            return
        self._preview_frame_idx += 1
        reduced = self.settings.animation_mode != "full"
        if pack.extended_animations and pack.extended_animations.has_state(self._preview_state):
            elapsed = max(0, int(time.monotonic() * 1000) - self._preview_start_ms)
            strip_path, (sx, sy, sw, sh), _ = pack.extended_animations.frame_at(
                self._preview_state, elapsed_ms=elapsed, reduced_motion=reduced
            )
            pm = self._preview_sheet_cache.get(strip_path)
            if pm is None:
                pm = QPixmap(str(strip_path))
                self._preview_sheet_cache[strip_path] = pm
            if not pm.isNull():
                frame = pm.copy(sx, sy, sw, sh).scaled(
                    136,
                    136,
                    Qt.AspectRatioMode.KeepAspectRatio,
                    Qt.TransformationMode.FastTransformation,
                )
                self.preview_canvas.setPixmap(frame)
                return

        pm = self._preview_sheet_cache.get(pack.spritesheet_path)
        if pm is None:
            pm = QPixmap(str(pack.spritesheet_path))
            self._preview_sheet_cache[pack.spritesheet_path] = pm
        if not pm.isNull():
            v3_act = EXTENDED_TO_V3_ACTION.get(self._preview_state, "idle")
            sx, sy, sw, sh = cell_rect(v3_act, 0 if reduced else self._preview_frame_idx, pm.width(), pm.height())
            mode = Qt.TransformationMode.FastTransformation if pack.is_pixel_art else Qt.TransformationMode.SmoothTransformation
            frame = pm.copy(sx, sy, sw, sh).scaled(136, 136, Qt.AspectRatioMode.KeepAspectRatio, mode)
            self.preview_canvas.setPixmap(frame)

    def _on_activate_selected_pet(self) -> None:
        if self._preview_pack is None:
            return
        pack = self._preview_pack
        self.settings.active_pet_id = pack.id
        self.settings.pet_name = pack.short_name or pack.display_name
        self.name_edit.setText(self.settings.pet_name)
        save_settings(self.settings)
        self.on_settings_changed(self.settings)
        self._populate_pet_list()
        intro = str(pack.personality.get("intro") or f"Hi! I'm {pack.display_name}!")
        self.on_pet_reply(intro, "wave")
        self._set_status(f"✨ Switched companion to {pack.display_name}!", "success")

    def _on_import_zip(self) -> None:
        chosen, _ = QFileDialog.getOpenFileName(self, "Import Pet Pack (.zip)", "", "Pet Pack Zip (*.zip)")
        if not chosen:
            return
        dest = Path.home() / ".antigravity-pet" / "pets"
        try:
            imported = import_pet_pack_zip(Path(chosen), dest)
            self._populate_pet_list()
            QMessageBox.information(self, "Import Complete", f"Imported '{imported.display_name}' successfully!")
        except ValueError as err:
            QMessageBox.warning(self, "Invalid Pet Pack", str(err))

    def _on_export_zip(self) -> None:
        if self._preview_pack is None:
            return
        default_name = f"{self._preview_pack.id}.zip"
        out_path, _ = QFileDialog.getSaveFileName(self, "Export Pet Pack (.zip)", default_name, "Pet Pack Zip (*.zip)")
        if not out_path:
            return
        try:
            export_pet_pack_zip(self._preview_pack, Path(out_path))
            QMessageBox.information(self, "Export Complete", f"Exported to {out_path}")
        except OSError as err:
            QMessageBox.warning(self, "Export Error", str(err))

    def _build_settings_tab(self) -> QWidget:
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        inner = QWidget()
        layout = QVBoxLayout(inner)

        # Smart Activity & AI Agent Reactions
        activity_box = QGroupBox("Smart Activity & AI Agent Reactions (Local-Only)")
        act_form = QFormLayout(activity_box)

        self.smart_activity_cb = QCheckBox("Enable Smart Activity Reactions (opt-in local app/idle/power monitoring)")
        self.smart_activity_cb.setChecked(self.settings.smart_activity_reactions)

        self.ai_agent_cb = QCheckBox("Enable AI Agent Reactions (Antigravity CLI, Claude Code, Codex hooks)")
        self.ai_agent_cb.setChecked(self.settings.ai_agent_reactions)

        self.break_reminder_cb = QCheckBox("Enable Break Reminder (stretch animation)")
        self.break_reminder_cb.setChecked(self.settings.break_reminder_enabled)

        self.break_mins_spin = QSpinBox()
        self.break_mins_spin.setRange(10, 240)
        self.break_mins_spin.setSuffix(" min")
        self.break_mins_spin.setValue(self.settings.break_reminder_minutes)

        self.anim_mode_combo = QComboBox()
        for label, value in ANIMATION_MODE_OPTIONS:
            self.anim_mode_combo.addItem(label, value)
        a_idx = self.anim_mode_combo.findData(self.settings.animation_mode)
        if a_idx >= 0:
            self.anim_mode_combo.setCurrentIndex(a_idx)

        self.bored_spin = QSpinBox()
        self.bored_spin.setRange(1, 120)
        self.bored_spin.setSuffix(" min")
        self.bored_spin.setValue(self.settings.idle_bored_minutes)

        self.coffee_spin = QSpinBox()
        self.coffee_spin.setRange(2, 180)
        self.coffee_spin.setSuffix(" min")
        self.coffee_spin.setValue(self.settings.idle_coffee_minutes)

        self.sleep_spin = QSpinBox()
        self.sleep_spin.setRange(3, 240)
        self.sleep_spin.setSuffix(" min")
        self.sleep_spin.setValue(self.settings.idle_sleeping_minutes)

        act_form.addRow("", self.smart_activity_cb)
        if self.activity_capabilities and self.activity_capabilities.notes:
            cap_lbl = QLabel(f"Session ({self.activity_capabilities.session_type}): {self.activity_capabilities.notes}")
            cap_lbl.setWordWrap(True)
            cap_lbl.setStyleSheet(f"color: {MOCHI_TOKENS['text_muted']}; font-size: 11px;")
            act_form.addRow("", cap_lbl)
        act_form.addRow("", self.ai_agent_cb)
        act_form.addRow("", self.break_reminder_cb)
        act_form.addRow("Break Interval:", self.break_mins_spin)
        act_form.addRow("Animation Mode:", self.anim_mode_combo)
        act_form.addRow("Idle → Bored:", self.bored_spin)
        act_form.addRow("Idle → Coffee:", self.coffee_spin)
        act_form.addRow("Idle → Sleeping:", self.sleep_spin)
        layout.addWidget(activity_box)

        # Privacy Controls
        privacy_box = QGroupBox("Privacy Controls")
        priv_layout = QVBoxLayout(privacy_box)
        priv_note = QLabel(
            "Device activity and AI agent events stay 100% local on this computer. "
            "No raw app usage, window titles, keystrokes, file paths, or commands are ever synced to cloud services."
        )
        priv_note.setWordWrap(True)
        priv_note.setStyleSheet(f"color: {MOCHI_TOKENS['text_muted']}; font-size: 11px;")
        clear_btn = QPushButton("Clear Local Activity & Agent State")
        clear_btn.clicked.connect(self._on_clear_privacy_clicked)
        priv_layout.addWidget(priv_note)
        priv_layout.addWidget(clear_btn)
        layout.addWidget(privacy_box)

        # Companion & Sync Settings
        general_box = QGroupBox("Companion, AI & Cloud Sync")
        form = QFormLayout(general_box)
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

        form.addRow("Pet Name:", self.name_edit)
        form.addRow("AI Mode:", self.mode_combo)
        form.addRow("Sync Worker URL:", self.sync_url_edit)
        form.addRow("Sync Token:", self.sync_token_edit)
        form.addRow("Ollama URL:", self.ollama_url_edit)
        form.addRow("Ollama Model:", self.ollama_model_edit)
        form.addRow("", self.auto_walk_cb)
        layout.addWidget(general_box)

        self.save_btn = QPushButton("Save Settings")
        self.save_btn.clicked.connect(self._on_save_settings)
        layout.addWidget(self.save_btn)

        scroll.setWidget(inner)
        return scroll

    def _on_clear_privacy_clicked(self) -> None:
        if self.on_clear_privacy:
            self.on_clear_privacy()
        self._set_status("🔒 Local activity history cleared.", "success")

    def _has_unsaved_settings(self) -> bool:
        return (
            (self.name_edit.text().strip() or "Mochi") != self.settings.pet_name
            or (self.mode_combo.currentData() or "hybrid") != self.settings.ai_mode
            or self.sync_url_edit.text().strip() != self.settings.sync_server_url
            or self.sync_token_edit.text().strip() != self.settings.sync_token
            or self.ollama_url_edit.text().strip() != self.settings.ollama_url
            or (self.ollama_model_edit.text().strip() or "qwen2.5:3b") != self.settings.ollama_model
            or self.auto_walk_cb.isChecked() != self.settings.auto_walk
            or self.smart_activity_cb.isChecked() != self.settings.smart_activity_reactions
            or self.ai_agent_cb.isChecked() != self.settings.ai_agent_reactions
            or self.break_reminder_cb.isChecked() != self.settings.break_reminder_enabled
            or self.break_mins_spin.value() != self.settings.break_reminder_minutes
            or (self.anim_mode_combo.currentData() or "full") != self.settings.animation_mode
            or self.bored_spin.value() != self.settings.idle_bored_minutes
            or self.coffee_spin.value() != self.settings.idle_coffee_minutes
            or self.sleep_spin.value() != self.settings.idle_sleeping_minutes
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
                    "🐾 Offline mode — Settings ටැබයෙන් Sync Worker URL සහ Token වින්‍යාස කරන්න.",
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
        self.settings.smart_activity_reactions = self.smart_activity_cb.isChecked()
        self.settings.ai_agent_reactions = self.ai_agent_cb.isChecked()
        self.settings.break_reminder_enabled = self.break_reminder_cb.isChecked()
        self.settings.break_reminder_minutes = self.break_mins_spin.value()
        self.settings.animation_mode = str(self.anim_mode_combo.currentData() or "full")
        self.settings.idle_bored_minutes = self.bored_spin.value()
        self.settings.idle_coffee_minutes = self.coffee_spin.value()
        self.settings.idle_sleeping_minutes = self.sleep_spin.value()
        self.settings.normalized()
        self.bored_spin.setValue(self.settings.idle_bored_minutes)
        self.coffee_spin.setValue(self.settings.idle_coffee_minutes)
        self.sleep_spin.setValue(self.settings.idle_sleeping_minutes)
        save_settings(self.settings)
        self.setWindowTitle(f"{self.settings.pet_name} AI Pet — Chat, Companions & Settings")
        self.input_box.setAccessibleName(f"Message {self.settings.pet_name}")
        self.on_settings_changed(self.settings)
        self._set_status("✅ සැකසුම් සුරකින ලදී!", "success")
