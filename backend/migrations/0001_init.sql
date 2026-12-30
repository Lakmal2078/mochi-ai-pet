-- Initial schema for Mochi AI Pet multi-platform sync
CREATE TABLE IF NOT EXISTS pet_state (
  user_id TEXT PRIMARY KEY,
  active_pet_id TEXT NOT NULL DEFAULT 'mochi-cat',
  pet_name TEXT NOT NULL DEFAULT 'Mochi',
  mood TEXT NOT NULL DEFAULT 'idle',
  energy INTEGER NOT NULL DEFAULT 100,
  affection INTEGER NOT NULL DEFAULT 50,
  scale REAL NOT NULL DEFAULT 1.0,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS chat_messages (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  role TEXT NOT NULL CHECK(role IN ('user', 'assistant')),
  content TEXT NOT NULL,
  mood_tag TEXT,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_messages_user_time
  ON chat_messages(user_id, created_at);

CREATE TABLE IF NOT EXISTS pet_memories (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  fact TEXT NOT NULL,
  category TEXT NOT NULL DEFAULT 'general',
  updated_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_memories_user_time
  ON pet_memories(user_id, updated_at);

CREATE TABLE IF NOT EXISTS custom_pets (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  display_name TEXT NOT NULL,
  theme_color TEXT,
  r2_key TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);
