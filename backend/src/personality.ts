import type { PetMemoryRow, PetMood, PetStateRow } from "./types.js";

export interface LocalReplyResult {
  reply: string;
  mood: PetMood;
}

export function buildLocalFallbackReply(message: string, petName: string): LocalReplyResult {
  const text = message.toLowerCase();

  if (/(hello|hi\b|hey|ආයුබෝවන්|හායි|හෙලෝ)/.test(text)) {
    return {
      reply: `Mrrp! හෙලෝ! මම ${petName}. අද අපි මොනවද කරන්නේ? ฅ^•ﻌ•^ฅ`,
      mood: "happy",
    };
  }
  if (/(sleep|tired|නිදි|නිදා|මහන්සි)/.test(text)) {
    return {
      reply: "Mmm... මටත් ටිකක් නිදිමතයි. පොඩි විවේකයක් ගමුද? 💤",
      mood: "sleepy",
    };
  }
  if (/(work|code|coding|වැඩ|කෝඩ්|build|bug)/.test(text)) {
    return {
      reply: "ඔයාට පුළුවන්! මම මෙතනින් cheer කරනවා. Nyaa! ✨",
      mood: "working",
    };
  }
  if (/(name|නම)/.test(text)) {
    return {
      reply: `මගේ නම ${petName}! ඔයාගේ Linux සහ Android දෙකේම ඉන්න පුංචි AI යාළුවා. 🐾`,
      mood: "happy",
    };
  }
  if (/(love|cute|good|හොඳයි|ලස්සන|ආදරෙයි)/.test(text)) {
    return {
      reply: "Purrr~ ස්තූතියි! ඔයාත් හරිම හොඳයි! 💖🐾",
      mood: "excited",
    };
  }
  return {
    reply: "Nyaa~ මට තව කියන්න! ඔයා කියන දේ අහගෙන ඉන්න මම කැමතියි. 🐾",
    mood: "idle",
  };
}

export function buildSystemPrompt(state: PetStateRow, memories: PetMemoryRow[]): string {
  const memoryBlock =
    memories.length > 0
      ? memories.map((m) => `- [${m.category}] ${m.fact}`).join("\n")
      : "- No saved memories yet.";

  return [
    `You are ${state.pet_name}, a cheerful, gentle, playful anime cat living on the user's Linux desktop and Android phone.`,
    "Respond in the same language the user writes in (Sinhala or English, or natural Sinhala-English mix if they use Singlish).",
    "Keep replies concise (1-3 short sentences), warm, and helpful.",
    `Current pet stats: mood=${state.mood}, energy=${state.energy}/100, affection=${state.affection}/100.`,
    "Known user memories:",
    memoryBlock,
    "Output valid JSON ONLY with keys: {\"reply\": string, \"mood\": \"idle\"|\"happy\"|\"sleepy\"|\"working\"|\"excited\", \"memory\": string|null}.",
    "Set \"memory\" only if the user shared a durable personal fact/preference worth remembering; otherwise null.",
  ].join("\n");
}
