from __future__ import annotations

import json
import sqlite3
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from .config import DB_FILE, DesktopSettings


def local_sinhala_reply(message: str, pet_name: str = "Mochi") -> Tuple[str, str]:
    text = message.lower()
    if any(w in text for w in ("hello", "hi", "hey", "ආයුබෝවන්", "හායි", "හෙලෝ")):
        return (f"Mrrp! Hello! I'm {pet_name}. What are we up to today? ฅ^•ﻌ•^ฅ", "happy")
    if any(w in text for w in ("sleep", "tired", "නිදි", "නිදා", "මහන්සි")):
        return ("Mmm... I'm feeling sleepy too. Shall we take a quick break? 💤", "sleepy")
    if any(w in text for w in ("work", "code", "coding", "වැඩ", "කෝඩ්", "build")):
        return ("You've got this! I'm cheering you on from right here. Nyaa! ✨", "working")
    if any(w in text for w in ("name", "නම")):
        return (f"My name is {pet_name}! Your little AI companion on Linux and Android. 🐾", "happy")
    if any(w in text for w in ("love", "cute", "හොඳයි", "ලස්සන", "ආදරෙයි")):
        return ("Purrr~ Thank you! You're the best! 💖🐾", "excited")
    return ("Nyaa~ Tell me more! I love listening to you. 🐾", "idle")


@dataclass
class ChatResult:
    reply: str
    mood: str
    provider: str
    synced: bool


class LocalCacheDB:
    def __init__(self, db_path: Path = DB_FILE):
        db_path.parent.mkdir(parents=True, exist_ok=True)
        self.conn = sqlite3.connect(str(db_path), check_same_thread=False)
        self.conn.execute(
            """
            CREATE TABLE IF NOT EXISTS messages (
                id TEXT PRIMARY KEY,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                mood_tag TEXT,
                device_id TEXT,
                created_at INTEGER NOT NULL
            )
            """
        )
        self.conn.commit()

    def save_message(self, msg_id: str, role: str, content: str, mood_tag: Optional[str], device_id: str, created_at: Optional[int] = None) -> None:
        ts = created_at or int(time.time() * 1000)
        self.conn.execute(
            "INSERT OR IGNORE INTO messages (id, role, content, mood_tag, device_id, created_at) VALUES (?, ?, ?, ?, ?, ?)",
            (msg_id, role, content, mood_tag, device_id, ts),
        )
        self.conn.commit()

    def list_messages(self, limit: int = 50) -> List[Dict]:
        cur = self.conn.execute(
            "SELECT id, role, content, mood_tag, device_id, created_at FROM messages ORDER BY created_at DESC LIMIT ?",
            (limit,),
        )
        rows = [
            {
                "id": r[0],
                "role": r[1],
                "content": r[2],
                "mood_tag": r[3],
                "device_id": r[4],
                "created_at": r[5],
            }
            for r in cur.fetchall()
        ]
        return list(reversed(rows))


class HybridSyncClient:
    def __init__(self, settings: DesktopSettings, cache: Optional[LocalCacheDB] = None):
        self.settings = settings
        self.cache = cache or LocalCacheDB()

    def chat(self, message: str) -> ChatResult:
        dev_id = self.settings.ensure_device_id()
        self.cache.save_message(str(uuid.uuid4()), "user", message, None, dev_id)

        if self.settings.ai_mode in ("hybrid", "cloud") and self.settings.sync_server_url and self.settings.sync_token:
            cloud = self._call_cloud_chat(message, dev_id)
            if cloud:
                self.cache.save_message(str(uuid.uuid4()), "assistant", cloud.reply, cloud.mood, "cloud")
                return cloud

        if self.settings.ai_mode in ("hybrid", "ollama") and self.settings.ollama_url:
            ollama = self._call_ollama(message)
            if ollama:
                self.cache.save_message(str(uuid.uuid4()), "assistant", ollama.reply, ollama.mood, "ollama")
                return ollama

        reply, mood = local_sinhala_reply(message, self.settings.pet_name)
        self.cache.save_message(str(uuid.uuid4()), "assistant", reply, mood, "offline")
        return ChatResult(reply=reply, mood=mood, provider="offline", synced=False)

    def pull_sync(self, since: int = 0) -> Optional[Dict]:
        if not self.settings.sync_server_url or not self.settings.sync_token:
            return None
        url = f"{self.settings.sync_server_url.rstrip('/')}/v1/sync?since={since}"
        req = urllib.request.Request(
            url,
            headers={
                "Authorization": f"Bearer {self.settings.sync_token}",
                "User-Agent": "MochiAIPet-Desktop/1.2",
            },
            method="GET",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            for m in data.get("messages", []):
                self.cache.save_message(
                    m["id"], m["role"], m["content"], m.get("mood_tag"), m.get("device_id", "cloud"), m.get("created_at")
                )
            return data
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError):
            return None

    def push_offline_messages(self, limit: int = 30) -> bool:
        if not self.settings.sync_server_url or not self.settings.sync_token:
            return False
        local_msgs = self.cache.list_messages(limit=limit)
        if not local_msgs:
            return True
        payload = json.dumps({
            "messages": [
                {
                    "id": m["id"],
                    "deviceId": m.get("device_id") or self.settings.ensure_device_id(),
                    "role": m["role"],
                    "content": m["content"],
                    "moodTag": m.get("mood_tag"),
                    "createdAt": m["created_at"],
                }
                for m in local_msgs
            ]
        }).encode("utf-8")
        url = f"{self.settings.sync_server_url.rstrip('/')}/v1/sync/push"
        req = urllib.request.Request(
            url,
            data=payload,
            headers={
                "Content-Type": "application/json",
                "Authorization": f"Bearer {self.settings.sync_token}",
                "User-Agent": "MochiAIPet-Desktop/1.2",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                return resp.status == 200
        except (urllib.error.URLError, TimeoutError):
            return False

    def notify_antigravity_pet(self, action: str, value: Optional[str] = None) -> bool:
        """Bridge control commands to the running Antigravity Pet v3 local HTTP API."""
        if not self.settings.antigravity_pet_url:
            return False
        url = f"{self.settings.antigravity_pet_url.rstrip('/')}/control"
        body = {"action": action}
        if value is not None:
            body["value"] = value
        req = urllib.request.Request(
            url,
            data=json.dumps(body).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=1.5) as resp:
                return resp.status == 200
        except (urllib.error.URLError, TimeoutError):
            return False

    def _call_cloud_chat(self, message: str, device_id: str) -> Optional[ChatResult]:
        url = f"{self.settings.sync_server_url.rstrip('/')}/v1/chat"
        payload = json.dumps({"message": message, "deviceId": device_id}).encode("utf-8")
        req = urllib.request.Request(
            url,
            data=payload,
            headers={
                "Content-Type": "application/json",
                "Authorization": f"Bearer {self.settings.sync_token}",
                "X-Device-Id": device_id,
                "User-Agent": "MochiAIPet-Desktop/1.2",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            assistant = data.get("assistantMessage", {})
            content = assistant.get("content", "").strip()
            if not content:
                return None
            return ChatResult(
                reply=content,
                mood=assistant.get("mood_tag") or "happy",
                provider=data.get("provider", "gemini"),
                synced=True,
            )
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError):
            return None

    def _call_ollama(self, message: str) -> Optional[ChatResult]:
        payload = json.dumps({
            "model": self.settings.ollama_model,
            "stream": False,
            "messages": [
                {
                    "role": "system",
                    "content": f"You are {self.settings.pet_name}, a cheerful anime cat living on Linux and Android. Keep replies short and friendly in Sinhala or English.",
                },
                {"role": "user", "content": message},
            ],
        }).encode("utf-8")
        req = urllib.request.Request(
            self.settings.ollama_url,
            data=payload,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=25) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            content = data.get("message", {}).get("content", "").strip()
            if not content:
                return None
            return ChatResult(reply=content, mood="happy", provider="ollama", synced=False)
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError):
            return None
