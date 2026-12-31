import { describe, expect, it } from "vitest";
import { generatePetReply } from "../src/gemini.js";
import { buildLocalFallbackReply, buildSystemPrompt } from "../src/personality.js";
import type { Env, PetStateRow } from "../src/types.js";

const state: PetStateRow = {
  user_id: "default",
  active_pet_id: "mochi-cat",
  pet_name: "Mochi",
  mood: "idle",
  energy: 80,
  affection: 50,
  scale: 1,
  updated_at: 1,
};

const env: Env = {
  DB: {} as D1Database,
  PET_BUCKET: {} as R2Bucket,
  PET_SYNC_TOKEN: "test",
  GEMINI_API_KEY: "test-key",
};

describe("Mochi personality", () => {
  it("recognizes Sinhala greetings in offline mode", () => {
    expect(buildLocalFallbackReply("ආයුබෝවන්!", "Mochi").mood).toBe("happy");
  });

  it("keeps memory content framed as untrusted data", () => {
    const prompt = buildSystemPrompt(state, [{
      id: "memory-1",
      user_id: "default",
      fact: "User likes tea",
      category: "preference",
      updated_at: 1,
    }]);

    expect(prompt).toContain("untrusted user data");
    expect(prompt).toContain("User likes tea");
    expect(prompt).toContain("Do not store passwords");
  });

  it("falls back safely when Gemini returns invalid JSON", async () => {
    const fetchImpl: typeof fetch = async () =>
      new Response(JSON.stringify({
        candidates: [{ content: { parts: [{ text: "not-json" }] } }],
      }), { status: 200 });

    const result = await generatePetReply(env, state, [], [], "hello", fetchImpl);
    expect(result.provider).toBe("fallback");
    expect(result.mood).toBe("happy");
    expect(result.memory).toBeNull();
  });

  it("falls back when the Gemini request fails or times out", async () => {
    const fetchImpl: typeof fetch = async () => {
      throw new DOMException("The operation was aborted", "AbortError");
    };

    const result = await generatePetReply(env, state, [], [], "hello", fetchImpl);
    expect(result.provider).toBe("fallback");
    expect(result.reply).toContain("Mochi");
  });

  it("bounds generated replies and validates the mood", async () => {
    const fetchImpl: typeof fetch = async () =>
      new Response(JSON.stringify({
        candidates: [{
          content: {
            parts: [{
              text: JSON.stringify({
                reply: "x".repeat(2500),
                mood: "unknown",
                memory: null,
              }),
            }],
          },
        }],
      }), { status: 200 });

    const result = await generatePetReply(env, state, [], [], "hello", fetchImpl);
    expect(result.provider).toBe("gemini");
    expect(result.reply).toHaveLength(2000);
    expect(result.mood).toBe("happy");
  });
});
