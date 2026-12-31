import { describe, expect, it } from "vitest";
import { createApp } from "../src/index.js";
import type { ChatMessageRow, CustomPetRow, Env, PetMemoryRow, PetStateRow } from "../src/types.js";

function createMockDb(): D1Database {
  const states = new Map<string, PetStateRow>();
  const messages: ChatMessageRow[] = [];
  const memories: PetMemoryRow[] = [];
  const pets = new Map<string, CustomPetRow>();

  return {
    prepare(query: string) {
      let bound: unknown[] = [];
      const stmt = {
        bind(...args: unknown[]) {
          bound = args;
          return stmt;
        },
        async first<T>() {
          if (query.includes("FROM pet_state")) {
            return (states.get(String(bound[0])) ?? null) as T | null;
          }
          return null;
        },
        async all<T>() {
          if (query.includes("FROM chat_messages")) {
            const userId = String(bound[0]);
            const since = query.includes("created_at > ?") ? Number(bound[1]) : -1;
            const filtered = messages.filter((m) => m.user_id === userId && m.created_at > since);
            const ordered = query.includes("ORDER BY created_at DESC")
              ? [...filtered].sort((a, b) => b.created_at - a.created_at)
              : [...filtered].sort((a, b) => a.created_at - b.created_at);
            return { results: ordered as T[] };
          }
          if (query.includes("FROM pet_memories")) {
            const userId = String(bound[0]);
            return { results: memories.filter((m) => m.user_id === userId) as T[] };
          }
          if (query.includes("FROM custom_pets")) {
            const userId = String(bound[0]);
            return { results: [...pets.values()].filter((p) => p.user_id === userId) as T[] };
          }
          return { results: [] as T[] };
        },
        async run() {
          let changes = 0;
          if (query.startsWith("INSERT INTO pet_state")) {
            states.set(String(bound[0]), {
              user_id: String(bound[0]),
              active_pet_id: String(bound[1]),
              pet_name: String(bound[2]),
              mood: bound[3] as PetStateRow["mood"],
              energy: Number(bound[4]),
              affection: Number(bound[5]),
              scale: Number(bound[6]),
              updated_at: Number(bound[7]),
            });
          } else if (query.startsWith("UPDATE pet_state") && bound.length === 8) {
            const userId = String(bound[7]);
            states.set(userId, {
              user_id: userId,
              active_pet_id: String(bound[0]),
              pet_name: String(bound[1]),
              mood: bound[2] as PetStateRow["mood"],
              energy: Number(bound[3]),
              affection: Number(bound[4]),
              scale: Number(bound[5]),
              updated_at: Number(bound[6]),
            });
          } else if (query.startsWith("UPDATE pet_state") && bound.length === 4) {
            const userId = String(bound[3]);
            const cur = states.get(userId)!;
            states.set(userId, {
              ...cur,
              mood: bound[0] as PetStateRow["mood"],
              affection: Number(bound[1]),
              updated_at: Number(bound[2]),
            });
          } else if (query.includes("INTO chat_messages")) {
            const id = String(bound[0]);
            if (!messages.some((m) => m.id === id)) {
              messages.push({
                id,
                user_id: String(bound[1]),
                device_id: String(bound[2]),
                role: bound[3] as "user" | "assistant",
                content: String(bound[4]),
                mood_tag: bound[5] == null ? null : String(bound[5]),
                created_at: Number(bound[6]),
              });
              changes = 1;
            }
          } else if (query.startsWith("INSERT INTO pet_memories")) {
            memories.push({
              id: String(bound[0]),
              user_id: String(bound[1]),
              fact: String(bound[2]),
              category: String(bound[3]),
              updated_at: Number(bound[4]),
            });
          } else if (query.startsWith("DELETE FROM pet_memories")) {
            const idx = memories.findIndex((m) => m.id === String(bound[0]));
            if (idx >= 0) memories.splice(idx, 1);
          } else if (query.includes("INTO custom_pets")) {
            pets.set(String(bound[0]), {
              id: String(bound[0]),
              user_id: String(bound[1]),
              display_name: String(bound[2]),
              theme_color: String(bound[3]),
              r2_key: String(bound[4]),
              updated_at: Number(bound[5]),
            });
          }
          return { success: true, meta: { changes } };
        },
      };
      return stmt;
    },
  } as unknown as D1Database;
}

function createMockBucket(): R2Bucket {
  const store = new Map<string, ArrayBuffer>();
  return {
    async put(key: string, value: ArrayBuffer) {
      store.set(key, value);
      return {} as R2Object;
    },
    async get(key: string) {
      const buf = store.get(key);
      if (!buf) return null;
      return { body: buf } as unknown as R2ObjectBody;
    },
  } as unknown as R2Bucket;
}

function makeEnv(overrides: Partial<Env> = {}): Env {
  return {
    DB: createMockDb(),
    PET_BUCKET: createMockBucket(),
    PET_SYNC_TOKEN: "secret-test-token",
    ...overrides,
  };
}

describe("Mochi AI Pet Backend API", () => {
  it("returns ok on /health without auth", async () => {
    const app = createApp();
    const res = await app.request("/health", {}, makeEnv());
    expect(res.status).toBe(200);
    const json = (await res.json()) as { ok: boolean };
    expect(json.ok).toBe(true);
  });

  it("rejects unauthorized requests to /v1/sync", async () => {
    const app = createApp();
    const res = await app.request("/v1/sync", {}, makeEnv());
    expect(res.status).toBe(401);
  });

  it("syncs initial state and updates pet mood", async () => {
    const app = createApp();
    const env = makeEnv();
    const headers = { Authorization: "Bearer secret-test-token" };

    const sync1 = await app.request("/v1/sync", { headers }, env);
    expect(sync1.status).toBe(200);
    const data1 = (await sync1.json()) as { state: PetStateRow };
    expect(data1.state.active_pet_id).toBe("mochi-cat");

    const upd = await app.request(
      "/v1/state",
      {
        method: "POST",
        headers: { ...headers, "Content-Type": "application/json" },
        body: JSON.stringify({ mood: "excited", affection: 75 }),
      },
      env,
    );
    expect(upd.status).toBe(200);
    const updJson = (await upd.json()) as { state: PetStateRow };
    expect(updJson.state.mood).toBe("excited");
    expect(updJson.state.affection).toBe(75);
  });

  it("handles Sinhala chat with offline fallback when GEMINI_API_KEY is unset", async () => {
    const app = createApp();
    const env = makeEnv();
    const headers = {
      Authorization: "Bearer secret-test-token",
      "Content-Type": "application/json",
      "X-Device-Id": "android-pixel",
    };

    const res = await app.request(
      "/v1/chat",
      { method: "POST", headers, body: JSON.stringify({ message: "ආයුබෝවන් මෝචි!" }) },
      env,
    );
    expect(res.status).toBe(200);
    const json = (await res.json()) as {
      provider: string;
      assistantMessage: ChatMessageRow;
      state: PetStateRow;
    };
    expect(json.provider).toBe("fallback");
    expect(json.assistantMessage.content).toContain("Mochi");
    expect(json.state.mood).toBe("happy");
  });

  it("calls Gemini API and extracts memory when GEMINI_API_KEY is configured", async () => {
    const mockFetch: typeof fetch = async () =>
      new Response(
        JSON.stringify({
          candidates: [
            {
              content: {
                parts: [
                  {
                    text: JSON.stringify({
                      reply: "ඔයාට තේ බොන්න ආසයි කියලා මම මතක තියාගත්තා! 🍵",
                      mood: "happy",
                      memory: "User loves drinking tea",
                    }),
                  },
                ],
              },
            },
          ],
        }),
        { status: 200, headers: { "Content-Type": "application/json" } },
      );

    const app = createApp(mockFetch);
    const env = makeEnv({ GEMINI_API_KEY: "fake-key" });
    const headers = {
      Authorization: "Bearer secret-test-token",
      "Content-Type": "application/json",
    };

    const res = await app.request(
      "/v1/chat",
      { method: "POST", headers, body: JSON.stringify({ message: "මම තේ බොන්න හරි ආසයි" }) },
      env,
    );
    expect(res.status).toBe(200);
    const json = (await res.json()) as {
      provider: string;
      memoryAdded: PetMemoryRow | null;
    };
    expect(json.provider).toBe("gemini");
    expect(json.memoryAdded?.fact).toBe("User loves drinking tea");
  });

  it("uploads and downloads custom pet pack zip via R2", async () => {
    const app = createApp();
    const env = makeEnv();
    const headers = {
      Authorization: "Bearer secret-test-token",
      "X-Pet-Id": "mochi-cat",
      "X-Pet-Name": "Mochi Cat",
      "X-Pet-Color": "#F2B8C1",
    };

    const payload = new TextEncoder().encode("PK\x03\x04fake-zip-content");
    const up = await app.request(
      "/v1/pets/upload",
      { method: "POST", headers, body: payload },
      env,
    );
    expect(up.status).toBe(201);

    const dl = await app.request(
      "/v1/pets/mochi-cat/download",
      { headers: { Authorization: "Bearer secret-test-token" } },
      env,
    );
    expect(dl.status).toBe(200);
    const buf = new Uint8Array(await dl.arrayBuffer());
    expect(buf.length).toBe(payload.length);
  });

  it("rejects non-zip payloads on /v1/pets/upload", async () => {
    const app = createApp();
    const env = makeEnv();
    const res = await app.request(
      "/v1/pets/upload",
      {
        method: "POST",
        headers: {
          Authorization: "Bearer secret-test-token",
          "X-Pet-Id": "bad-pack",
        },
        body: new TextEncoder().encode("not-a-zip-file"),
      },
      env,
    );
    expect(res.status).toBe(400);
  });

  it("accepts offline message batches via /v1/sync/push", async () => {
    const app = createApp();
    const env = makeEnv();
    const headers = {
      Authorization: "Bearer secret-test-token",
      "Content-Type": "application/json",
    };

    const pushRes = await app.request(
      "/v1/sync/push",
      {
        method: "POST",
        headers,
        body: JSON.stringify({
          messages: [
            {
              id: "offline-1",
              deviceId: "android-1",
              role: "user",
              content: "Offline හෙලෝ!",
              createdAt: 1700000001000,
            },
            {
              id: "offline-2",
              deviceId: "offline",
              role: "assistant",
              content: "Mrrp! හෙලෝ!",
              moodTag: "happy",
              createdAt: 1700000002000,
            },
          ],
        }),
      },
      env,
    );
    expect(pushRes.status).toBe(200);
    const pushData = (await pushRes.json()) as { accepted: number };
    expect(pushData.accepted).toBe(2);

    const duplicateRes = await app.request(
      "/v1/sync/push",
      {
        method: "POST",
        headers,
        body: JSON.stringify({
          messages: [
            {
              id: "offline-1",
              deviceId: "android-1",
              role: "user",
              content: "Offline හෙලෝ!",
              createdAt: 1700000001000,
            },
          ],
        }),
      },
      env,
    );
    const duplicateData = (await duplicateRes.json()) as { accepted: number };
    expect(duplicateData.accepted).toBe(0);

    const syncRes = await app.request("/v1/sync?since=0", { headers }, env);
    const syncData = (await syncRes.json()) as { messages: ChatMessageRow[] };
    expect(syncData.messages.length).toBe(2);
    expect(syncData.messages[0].id).toBe("offline-1");
  });
});
