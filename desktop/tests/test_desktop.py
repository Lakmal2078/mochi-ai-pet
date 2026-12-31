import tempfile
import unittest
from pathlib import Path

from src.config import DesktopSettings
from src.sprite_loader import cell_rect, discover_pet_packs
from src.sync_client import HybridSyncClient, LocalCacheDB, local_sinhala_reply


class DesktopClientTests(unittest.TestCase):
    def test_discover_shared_mochi_pack(self):
        packs = discover_pet_packs()
        ids = [p.id for p in packs]
        self.assertIn("mochi-cat", ids)

    def test_cell_rect_matches_v3_grid(self):
        self.assertEqual(cell_rect("idle", 0), (0, 0, 192, 208))
        self.assertEqual(cell_rect("wave", 2), (384, 624, 192, 208))
        self.assertEqual(cell_rect("jump", 5), (0, 832, 192, 208))

    def test_local_sinhala_personality(self):
        reply, mood = local_sinhala_reply("ආයුබෝවන් මෝචි!", "Mochi")
        self.assertEqual(mood, "happy")
        self.assertIn("Mochi", reply)
        self.assertFalse(any("\u0d80" <= ch <= "\u0dff" for ch in reply))

    def test_hybrid_client_offline_fallback_and_cache(self):
        with tempfile.TemporaryDirectory() as tmp:
            settings = DesktopSettings(ai_mode="offline")
            cache = LocalCacheDB(Path(tmp) / "test.sqlite")
            client = HybridSyncClient(settings, cache=cache)

            res = client.chat("මම කෝඩ් කරනවා")
            self.assertEqual(res.provider, "offline")
            self.assertEqual(res.mood, "working")

            msgs = cache.list_messages()
            self.assertEqual(len(msgs), 2)
            self.assertEqual(msgs[0]["role"], "user")
            self.assertEqual(msgs[1]["role"], "assistant")

    def test_clamp_desktop_position(self):
        # Pure helper math check without requiring Qt display
        def clamp(x, y, pw, ph, sw, sh):
            return (max(0, min(x, max(0, sw - pw))), max(0, min(y, max(0, sh - ph))))

        self.assertEqual(clamp(-20, -10, 192, 248, 1280, 720), (0, 0))
        self.assertEqual(clamp(1500, 900, 192, 248, 1280, 720), (1088, 472))
        self.assertEqual(clamp(300, 200, 192, 248, 1280, 720), (300, 200))


if __name__ == "__main__":
    unittest.main()
