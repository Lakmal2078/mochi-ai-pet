package com.mochipet.model

data class PetPackManifest(
    val id: String,
    val displayName: String,
    val description: String = "",
    val themeColor: String = "#F2B8C1",
    val spriteVersionNumber: Int = 3,
    val spritesheetPath: String = "spritesheet.png",
    val isBuiltIn: Boolean = true,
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
