export interface Env {
  DB: D1Database;
  PET_BUCKET: R2Bucket;
  PET_SYNC_TOKEN: string;
  GEMINI_API_KEY?: string;
  GEMINI_MODEL?: string;
}

export type PetMood = "idle" | "happy" | "sleepy" | "working" | "excited" | "dizzy";

export interface PetStateRow {
  user_id: string;
  active_pet_id: string;
  pet_name: string;
  mood: PetMood;
  energy: number;
  affection: number;
  scale: number;
  updated_at: number;
}

export interface ChatMessageRow {
  id: string;
  user_id: string;
  device_id: string;
  role: "user" | "assistant";
  content: string;
  mood_tag: string | null;
  created_at: number;
}

export interface PetMemoryRow {
  id: string;
  user_id: string;
  fact: string;
  category: string;
  updated_at: number;
}

export interface CustomPetRow {
  id: string;
  user_id: string;
  display_name: string;
  theme_color: string | null;
  r2_key: string;
  updated_at: number;
}
