import type { ChatMessageRow, Env, PetMemoryRow, PetMood, PetStateRow } from "./types.js";
import { buildLocalFallbackReply, buildSystemPrompt } from "./personality.js";

export interface AiChatResponse {
  reply: string;
  mood: PetMood;
  memory: string | null;
  provider: "gemini" | "fallback";
}

const VALID_MOODS = new Set<PetMood>(["idle", "happy", "sleepy", "working", "excited", "dizzy"]);

export async function generatePetReply(
  env: Env,
  state: PetStateRow,
  history: ChatMessageRow[],
  memories: PetMemoryRow[],
  userMessage: string,
  fetchImpl: typeof fetch = fetch,
): Promise<AiChatResponse> {
  if (!env.GEMINI_API_KEY) {
    const local = buildLocalFallbackReply(userMessage, state.pet_name);
    return { reply: local.reply, mood: local.mood, memory: null, provider: "fallback" };
  }

  const model = env.GEMINI_MODEL || "gemini-2.5-flash";
  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(env.GEMINI_API_KEY)}`;

  const contents = [
    ...history.slice(-12).map((m) => ({
      role: m.role === "assistant" ? "model" : "user",
      parts: [{ text: m.content }],
    })),
    {
      role: "user",
      parts: [{ text: userMessage }],
    },
  ];

  try {
    const response = await fetchImpl(endpoint, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        systemInstruction: {
          parts: [{ text: buildSystemPrompt(state, memories) }],
        },
        contents,
        generationConfig: {
          temperature: 0.8,
          maxOutputTokens: 256,
          responseMimeType: "application/json",
        },
      }),
    });

    if (!response.ok) {
      throw new Error(`Gemini HTTP ${response.status}`);
    }

    const data = (await response.json()) as {
      candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
    };
    const rawText = data.candidates?.[0]?.content?.parts?.[0]?.text?.trim();
    if (!rawText) {
      throw new Error("Empty Gemini response");
    }

    const parsed = JSON.parse(rawText) as {
      reply?: unknown;
      mood?: unknown;
      memory?: unknown;
    };

    const reply = typeof parsed.reply === "string" && parsed.reply.trim()
      ? parsed.reply.trim()
      : buildLocalFallbackReply(userMessage, state.pet_name).reply;

    const mood: PetMood =
      typeof parsed.mood === "string" && VALID_MOODS.has(parsed.mood as PetMood)
        ? (parsed.mood as PetMood)
        : "happy";

    const memory =
      typeof parsed.memory === "string" && parsed.memory.trim().length > 2
        ? parsed.memory.trim().slice(0, 200)
        : null;

    return { reply, mood, memory, provider: "gemini" };
  } catch {
    const local = buildLocalFallbackReply(userMessage, state.pet_name);
    return { reply: local.reply, mood: local.mood, memory: null, provider: "fallback" };
  }
}
