package com.mochipet.model

data class PetPersonalityProfile(
    val role: String = "warm, cheerful, playful anime companion",
    val tap: List<String> = listOf("හෙලෝ! ✨", "Mrrp! 🐾", "කොහොමද ඔයාට? 💖"),
    val pet: List<String> = listOf("හරිම සතුටුයි! 💖🐾", "Yay~ තව අතගාන්න! ✨"),
    val drag: List<String> = listOf("Whoa! මාව උස්සනවා! 🐾"),
    val dizzy: List<String> = listOf("ඔළුව කැරකෙනවා! 😵‍💫"),
    val charging: List<String> = listOf("චාජ් වෙනවා! ශක්තිය එනවා! ⚡"),
    val unplugged: List<String> = listOf("චාජර් ගැලෙව්වා, යමු! 🔋"),
    val lowBattery: List<String> = listOf("බැටරි අඩුයි! චාජ් කරන්න! 🪫"),
    val unlock: List<String> = listOf("ආයුබෝවන්! නැවත ආවට සතුටුයි! ✨"),
    val music: List<String> = listOf("සින්දු අහනවද? නියමයි! 🎵"),
    val coding: List<String> = listOf("කෝඩ් කරනවද? ඔයාට පුළුවන්! 💻✨"),
    val gaming: List<String> = listOf("Game time! දිනමු! 🎮🔥"),
    val chatting: List<String> = listOf("කාත් එක්කද chat කරන්නේ? 💬"),
    val offline: List<String> = listOf("නෙට්වර්ක් නෑ වගේ 📡"),
    val online: List<String> = listOf("නැවත Online! ✨"),
    val feed: List<String> = listOf("රසයි! තව ඕනෙ! 🍙💖"),
    val sleep: List<String> = listOf("Mmm... පොඩි නින්දක් 💤"),
) {
    fun pick(lines: List<String>, seed: Int = 0): String {
        if (lines.isEmpty()) return "✨"
        val idx = ((seed % lines.size) + lines.size) % lines.size
        return lines[idx]
    }

    companion object {
        val DEFAULT = PetPersonalityProfile()
    }
}

data class PetPackManifest(
    val id: String,
    val displayName: String,
    val shortName: String = displayName.substringBefore(" (").ifBlank { id },
    val species: String = "companion",
    val description: String = "",
    val themeColor: String = "#F2B8C1",
    val walkSpeed: Int = 4,
    val spriteVersionNumber: Int = 3,
    val spritesheetPath: String = "spritesheet.png",
    val isBuiltIn: Boolean = true,
    val personality: PetPersonalityProfile = PetPersonalityProfile.DEFAULT,
)

data class PetState(
    val activePetId: String = "mochi-cat",
    val petName: String = "Mochi",
    val mood: String = "idle",
    val energy: Int = 100,
    val affection: Int = 50,
    val scale: Float = 1.0f,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class ChatMessage(
    val id: String,
    val role: String, // "user" or "assistant"
    val content: String,
    val moodTag: String? = null,
    val deviceId: String = "android",
    val createdAt: Long = System.currentTimeMillis(),
)

data class PetMemory(
    val id: String,
    val fact: String,
    val category: String = "general",
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class AiMode {
    HYBRID,
    CLOUD_ONLY,
    OLLAMA_ONLY,
    OFFLINE_ONLY,
}

data class AppSettings(
    val syncServerUrl: String = "",
    val syncToken: String = "",
    val ollamaUrl: String = "http://127.0.0.1:11434/api/chat",
    val ollamaModel: String = "qwen2.5:3b",
    val aiMode: AiMode = AiMode.HYBRID,
    val overlayScale: Float = 1.0f,
    val autoWalk: Boolean = true,
    val showBubbles: Boolean = true,
    val deviceEventReactions: Boolean = true,
    val appAwareReactions: Boolean = false,
)

enum class PetAction(val row: Int, val frameCount: Int) {
    IDLE(0, 6),
    WALK_RIGHT(1, 8),
    WALK_LEFT(2, 8),
    WAVE(3, 4),
    JUMP(4, 5),
    BLOCKED(5, 8),
    NEEDS_INPUT(6, 6),
    RUNNING(7, 6),
    READY(8, 6),
}

enum class ActivityTrigger {
    TAP,
    PETTING,
    DRAG,
    SHAKE_DIZZY,
    LONG_PRESS,
    CHARGING,
    UNPLUGGED,
    LOW_BATTERY,
    SCREEN_UNLOCK,
    MUSIC_PLAYING,
    NETWORK_OFFLINE,
    NETWORK_ONLINE,
    APP_CODING,
    APP_MEDIA,
    APP_MESSAGING,
    APP_GAMING,
    FEED,
    PLAY,
    WORK,
    CELEBRATE,
    SLEEP,
}
