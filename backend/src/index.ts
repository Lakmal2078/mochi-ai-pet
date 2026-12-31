import { Hono } from "hono";
import { cors } from "hono/cors";
import { z } from "zod";
import { generatePetReply } from "./gemini.js";
import type { ChatMessageRow, CustomPetRow, Env, PetMemoryRow, PetMood, PetStateRow } from "./types.js";

const DEFAULT_USER_ID = "default";

const stateUpdateSchema = z.object({
  activePetId: z.string().regex(/^[a-z0-9_-]{1,48}$/).optional(),
  petName: z.string().min(1).max(32).optional(),
  mood: z.enum(["idle", "happy", "sleepy", "working", "excited", "dizzy"]).optional(),
  energy: z.number().int().min(0).max(100).optional(),
  affection: z.number().int().min(0).max(100).optional(),
  scale: z.number().min(0.4).max(3.0).optional(),
  updatedAt: z.number().int().positive().optional(),
});

const chatRequestSchema = z.object({
  message: z.string().min(1).max(2000),
  clientMessageId: z.string().min(1).max(80).optional(),
  deviceId: z.string().min(1).max(64).optional(),
});

const memoryCreateSchema = z.object({
  fact: z.string().min(2).max(240),
  category: z.string().min(1).max(32).default("general"),
});

const batchPushSchema = z.object({
  messages: z
    .array(
      z.object({
        id: z.string().min(1).max(80),
        deviceId: z.string().min(1).max(64).default("offline"),
        role: z.enum(["user", "assistant"]),
        content: z.string().min(1).max(2000),
        moodTag: z.string().max(32).nullable().optional(),
        createdAt: z.number().int().positive(),
      }),
    )
    .min(1)
    .max(100),
});

function isZipMagicBytes(bytes: ArrayBuffer): boolean {
  if (bytes.byteLength < 4) return false;
  const view = new Uint8Array(bytes, 0, 4);
  return view[0] === 0x50 && view[1] === 0x4b && (view[2] === 0x03 || view[2] === 0x05) && (view[3] === 0x04 || view[3] === 0x06);
}

function constantTimeEqual(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ab.length; i++) {
    diff |= ab[i] ^ bb[i];
  }
  return diff === 0;
}

async function ensurePetState(db: D1Database, userId = DEFAULT_USER_ID): Promise<PetStateRow> {
  const existing = await db
    .prepare("SELECT * FROM pet_state WHERE user_id = ?")
    .bind(userId)
    .first<PetStateRow>();

  if (existing) return existing;

  const now = Date.now();
  const initial: PetStateRow = {
    user_id: userId,
    active_pet_id: "mochi-cat",
    pet_name: "Mochi",
    mood: "idle",
    energy: 100,
    affection: 50,
    scale: 1.0,
    updated_at: now,
  };

  await db
    .prepare(
      `INSERT INTO pet_state (user_id, active_pet_id, pet_name, mood, energy, affection, scale, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
    )
    .bind(
      initial.user_id,
      initial.active_pet_id,
      initial.pet_name,
      initial.mood,
      initial.energy,
      initial.affection,
      initial.scale,
      initial.updated_at,
    )
    .run();

  return initial;
}

export function createApp(fetchImpl: typeof fetch = fetch) {
  const app = new Hono<{ Bindings: Env }>();

  app.use("*", cors());

  app.get("/health", (c) =>
    c.json({
      ok: true,
      service: "mochi-ai-pet-backend",
      version: "1.0.0",
      timestamp: Date.now(),
    }),
  );

  // Auth middleware for all /v1/* routes
  app.use("/v1/*", async (c, next) => {
    const expected = c.env.PET_SYNC_TOKEN;
    if (!expected) {
      return c.json({ error: "Server sync token is not configured" }, 503);
    }
    const authHeader = c.req.header("Authorization") ?? "";
    const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
    if (!token || !constantTimeEqual(token, expected)) {
      return c.json({ error: "Unauthorized" }, 401);
    }
    await next();
  });

  app.get("/v1/sync", async (c) => {
    const sinceRaw = c.req.query("since") ?? "0";
    const since = Number.isFinite(Number(sinceRaw)) ? Math.max(0, Number(sinceRaw)) : 0;

    const state = await ensurePetState(c.env.DB);
    const messages = await c.env.DB.prepare(
      "SELECT * FROM chat_messages WHERE user_id = ? AND created_at > ? ORDER BY created_at ASC LIMIT 100",
    )
      .bind(DEFAULT_USER_ID, since)
      .all<ChatMessageRow>();

    const memories = await c.env.DB.prepare(
      "SELECT * FROM pet_memories WHERE user_id = ? ORDER BY updated_at DESC LIMIT 50",
    )
      .bind(DEFAULT_USER_ID)
      .all<PetMemoryRow>();

    const customPets = await c.env.DB.prepare(
      "SELECT * FROM custom_pets WHERE user_id = ? ORDER BY updated_at DESC LIMIT 50",
    )
      .bind(DEFAULT_USER_ID)
      .all<CustomPetRow>();

    return c.json({
      state,
      messages: messages.results,
      memories: memories.results,
      customPets: customPets.results,
      serverTime: Date.now(),
    });
  });

  app.post("/v1/state", async (c) => {
    const body = await c.req.json().catch(() => null);
    const parsed = stateUpdateSchema.safeParse(body);
    if (!parsed.success) {
      return c.json({ error: "Invalid state payload", details: parsed.error.flatten() }, 400);
    }

    const current = await ensurePetState(c.env.DB);
    const input = parsed.data;
    const incomingTime = input.updatedAt ?? Date.now();

    if (incomingTime < current.updated_at) {
      return c.json({ state: current, conflict: "stale_update_ignored" });
    }

    const updated: PetStateRow = {
      user_id: current.user_id,
      active_pet_id: input.activePetId ?? current.active_pet_id,
      pet_name: input.petName ?? current.pet_name,
      mood: (input.mood as PetMood | undefined) ?? current.mood,
      energy: input.energy ?? current.energy,
      affection: input.affection ?? current.affection,
      scale: input.scale ?? current.scale,
      updated_at: incomingTime,
    };

    await c.env.DB.prepare(
      `UPDATE pet_state
       SET active_pet_id = ?, pet_name = ?, mood = ?, energy = ?, affection = ?, scale = ?, updated_at = ?
       WHERE user_id = ?`,
    )
      .bind(
        updated.active_pet_id,
        updated.pet_name,
        updated.mood,
        updated.energy,
        updated.affection,
        updated.scale,
        updated.updated_at,
        updated.user_id,
      )
      .run();

    return c.json({ state: updated });
  });

  app.post("/v1/chat", async (c) => {
    const body = await c.req.json().catch(() => null);
    const parsed = chatRequestSchema.safeParse(body);
    if (!parsed.success) {
      return c.json({ error: "Invalid chat payload", details: parsed.error.flatten() }, 400);
    }

    const deviceId = parsed.data.deviceId ?? c.req.header("X-Device-Id") ?? "unknown";
    const state = await ensurePetState(c.env.DB);

    const historyRes = await c.env.DB.prepare(
      "SELECT * FROM chat_messages WHERE user_id = ? ORDER BY created_at DESC LIMIT 12",
    )
      .bind(DEFAULT_USER_ID)
      .all<ChatMessageRow>();
    const history = [...historyRes.results].reverse();

    const memoriesRes = await c.env.DB.prepare(
      "SELECT * FROM pet_memories WHERE user_id = ? ORDER BY updated_at DESC LIMIT 20",
    )
      .bind(DEFAULT_USER_ID)
      .all<PetMemoryRow>();

    const userMsgTime = Date.now();
    const userMessage: ChatMessageRow = {
      id: parsed.data.clientMessageId ?? crypto.randomUUID(),
      user_id: DEFAULT_USER_ID,
      device_id: deviceId,
      role: "user",
      content: parsed.data.message.trim(),
      mood_tag: null,
      created_at: userMsgTime,
    };

    await c.env.DB.prepare(
      `INSERT OR IGNORE INTO chat_messages (id, user_id, device_id, role, content, mood_tag, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?)`,
    )
      .bind(
        userMessage.id,
        userMessage.user_id,
        userMessage.device_id,
        userMessage.role,
        userMessage.content,
        userMessage.mood_tag,
        userMessage.created_at,
      )
      .run();

    const ai = await generatePetReply(
      c.env,
      state,
      history,
      memoriesRes.results,
      userMessage.content,
      fetchImpl,
    );

    const assistantTime = Math.max(Date.now(), userMsgTime + 1);
    const assistantMessage: ChatMessageRow = {
      id: crypto.randomUUID(),
      user_id: DEFAULT_USER_ID,
      device_id: "cloud",
      role: "assistant",
      content: ai.reply,
      mood_tag: ai.mood,
      created_at: assistantTime,
    };

    await c.env.DB.prepare(
      `INSERT INTO chat_messages (id, user_id, device_id, role, content, mood_tag, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?)`,
    )
      .bind(
        assistantMessage.id,
        assistantMessage.user_id,
        assistantMessage.device_id,
        assistantMessage.role,
        assistantMessage.content,
        assistantMessage.mood_tag,
        assistantMessage.created_at,
      )
      .run();

    let memoryAdded: PetMemoryRow | null = null;
    if (ai.memory) {
      memoryAdded = {
        id: crypto.randomUUID(),
        user_id: DEFAULT_USER_ID,
        fact: ai.memory,
        category: "learned",
        updated_at: assistantTime,
      };
      await c.env.DB.prepare(
        "INSERT INTO pet_memories (id, user_id, fact, category, updated_at) VALUES (?, ?, ?, ?, ?)",
      )
        .bind(
          memoryAdded.id,
          memoryAdded.user_id,
          memoryAdded.fact,
          memoryAdded.category,
          memoryAdded.updated_at,
        )
        .run();
    }

    const updatedState: PetStateRow = {
      ...state,
      mood: ai.mood,
      affection: Math.min(100, state.affection + 1),
      updated_at: assistantTime,
    };

    await c.env.DB.prepare(
      "UPDATE pet_state SET mood = ?, affection = ?, updated_at = ? WHERE user_id = ?",
    )
      .bind(updatedState.mood, updatedState.affection, updatedState.updated_at, DEFAULT_USER_ID)
      .run();

    return c.json({
      userMessage,
      assistantMessage,
      state: updatedState,
      memoryAdded,
      provider: ai.provider,
    });
  });

  app.post("/v1/memories", async (c) => {
    const body = await c.req.json().catch(() => null);
    const parsed = memoryCreateSchema.safeParse(body);
    if (!parsed.success) {
      return c.json({ error: "Invalid memory payload", details: parsed.error.flatten() }, 400);
    }

    const row: PetMemoryRow = {
      id: crypto.randomUUID(),
      user_id: DEFAULT_USER_ID,
      fact: parsed.data.fact.trim(),
      category: parsed.data.category,
      updated_at: Date.now(),
    };

    await c.env.DB.prepare(
      "INSERT INTO pet_memories (id, user_id, fact, category, updated_at) VALUES (?, ?, ?, ?, ?)",
    )
      .bind(row.id, row.user_id, row.fact, row.category, row.updated_at)
      .run();

    return c.json({ memory: row }, 201);
  });

  app.delete("/v1/memories/:id", async (c) => {
    const id = c.req.param("id");
    await c.env.DB.prepare("DELETE FROM pet_memories WHERE id = ? AND user_id = ?")
      .bind(id, DEFAULT_USER_ID)
      .run();
    return c.json({ ok: true, id });
  });

  app.post("/v1/sync/push", async (c) => {
    const body = await c.req.json().catch(() => null);
    const parsed = batchPushSchema.safeParse(body);
    if (!parsed.success) {
      return c.json({ error: "Invalid batch sync payload", details: parsed.error.flatten() }, 400);
    }

    let inserted = 0;
    for (const msg of parsed.data.messages) {
      const result = await c.env.DB.prepare(
        `INSERT OR IGNORE INTO chat_messages (id, user_id, device_id, role, content, mood_tag, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?)`,
      )
        .bind(
          msg.id,
          DEFAULT_USER_ID,
          msg.deviceId,
          msg.role,
          msg.content.trim(),
          msg.moodTag ?? null,
          msg.createdAt,
        )
        .run();
      inserted += result.meta.changes;
    }

    return c.json({ ok: true, accepted: inserted, serverTime: Date.now() });
  });

  app.post("/v1/pets/upload", async (c) => {
    const petId = c.req.header("X-Pet-Id") ?? "";
    const displayName = c.req.header("X-Pet-Name") ?? petId;
    const themeColor = c.req.header("X-Pet-Color") ?? "#F2B8C1";

    if (!/^[a-z0-9_-]{1,48}$/.test(petId)) {
      return c.json({ error: "Invalid X-Pet-Id header" }, 400);
    }

    const bytes = await c.req.arrayBuffer();
    if (bytes.byteLength === 0 || bytes.byteLength > 10 * 1024 * 1024) {
      return c.json({ error: "Pet pack zip must be between 1 byte and 10 MB" }, 400);
    }
    if (!isZipMagicBytes(bytes)) {
      return c.json({ error: "Uploaded file is not a valid ZIP archive" }, 400);
    }

    const r2Key = `pets/${DEFAULT_USER_ID}/${petId}.zip`;
    await c.env.PET_BUCKET.put(r2Key, bytes, {
      httpMetadata: { contentType: "application/zip" },
    });

    const now = Date.now();
    await c.env.DB.prepare(
      `INSERT INTO custom_pets (id, user_id, display_name, theme_color, r2_key, updated_at)
       VALUES (?, ?, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET display_name = excluded.display_name, theme_color = excluded.theme_color, r2_key = excluded.r2_key, updated_at = excluded.updated_at`,
    )
      .bind(petId, DEFAULT_USER_ID, displayName, themeColor, r2Key, now)
      .run();

    return c.json({ ok: true, id: petId, r2Key, updatedAt: now }, 201);
  });

  app.get("/v1/pets/:id/download", async (c) => {
    const petId = c.req.param("id");
    if (!/^[a-z0-9_-]{1,48}$/.test(petId)) {
      return c.json({ error: "Invalid pet id" }, 400);
    }
    const r2Key = `pets/${DEFAULT_USER_ID}/${petId}.zip`;
    const obj = await c.env.PET_BUCKET.get(r2Key);
    if (!obj) {
      return c.json({ error: "Pet pack not found" }, 404);
    }
    return new Response(obj.body, {
      headers: {
        "Content-Type": "application/zip",
        "Content-Disposition": `attachment; filename="${petId}.zip"`,
      },
    });
  });

  return app;
}

export default createApp();
