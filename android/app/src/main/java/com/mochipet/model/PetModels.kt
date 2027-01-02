package com.mochipet.model

enum class PetEmotion(
    val wireKey: String,
    val label: String,
    val emoji: String,
    val accentHex: String,
) {
    HAPPY("happy", "Happy", "😊", "#5FA882"),
    LOVE("love", "Affectionate", "💖", "#D96C8A"),
    EXCITED("excited", "Excited", "✨", "#F59E0B"),
    CURIOUS("curious", "Curious", "🧐", "#38BDF8"),
    CALM("calm", "Calm", "🌿", "#7BB896"),
    SLEEPY("sleepy", "Sleepy", "💤", "#93A8D6"),
    SAD("sad", "Lonely", "🥺", "#8B95B5"),
    ANGRY("angry", "Grumpy", "😤", "#D65A65"),
    PROUD("proud", "Proud", "🌟", "#E09F5A"),
    DIZZY("dizzy", "Dizzy", "😵‍💫", "#B57EDC");

    companion object {
        fun fromKey(raw: String?): PetEmotion {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireKey == cleaned } ?: when (cleaned) {
                "playful" -> EXCITED
                "working" -> CURIOUS
                "needs_input" -> CURIOUS
                "idle" -> CALM
                else -> HAPPY
            }
        }
    }
}

enum class PetGrowthStage(
    val wireKey: String,
    val displayName: String,
    val tagline: String,
    val emoji: String,
    val minLevel: Int,
) {
    HATCHLING("hatchling", "Hatchling", "Just waking up to your world", "🌱", 1),
    PLAYFUL("playful", "Playful Pal", "Full of bounce and curiosity", "🐾", 3),
    COMPANION("companion", "True Companion", "Deeply bonded & remembers your rhythm", "🌸", 6),
    SOULMATE("soulmate", "Sakura Soulmate", "Radiant lifelong digital friend", "👑", 10);

    companion object {
        fun forLevel(level: Int): PetGrowthStage {
            return entries.lastOrNull { level >= it.minLevel } ?: HATCHLING
        }

        fun fromKey(raw: String?, fallbackLevel: Int = 1): PetGrowthStage {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireKey == cleaned } ?: forLevel(fallbackLevel)
        }
    }
}

enum class AnimationMode(val wireKey: String, val label: String) {
    FULL("full", "Full Motion"),
    REDUCED("reduced", "Reduced"),
    DISABLED("disabled", "Disabled");

    companion object {
        fun fromKey(raw: String?): AnimationMode {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireKey == cleaned } ?: FULL
        }
    }
}

/**
 * All 33 CodePuff extended animation states with v3 compatibility fallbacks.
 */
enum class ExtendedAnimState(
    val wireKey: String,
    val label: String,
    val isOneShot: Boolean,
    val isVerifiedAgentOnly: Boolean,
    val v3Fallback: PetAction,
) {
    // Idle and rest
    IDLE("idle", "Idle", false, false, PetAction.IDLE),
    BORED("bored", "Bored", false, false, PetAction.IDLE),
    COFFEE("coffee", "Coffee", false, false, PetAction.IDLE),
    SLEEPING("sleeping", "Sleeping", false, false, PetAction.IDLE),

    // AI and development activities
    THINKING("thinking", "Thinking", false, false, PetAction.NEEDS_INPUT),
    READING("reading", "Reading", false, false, PetAction.RUNNING),
    SEARCHING("searching", "Searching", false, false, PetAction.RUNNING),
    INVESTIGATING("investigating", "Investigating", false, true, PetAction.NEEDS_INPUT),
    CODING("coding", "Coding", false, false, PetAction.RUNNING),
    RUNNING("running", "Running", false, false, PetAction.RUNNING),
    GIT("git", "Git", false, true, PetAction.RUNNING),
    MCP("mcp", "MCP Tool", false, true, PetAction.RUNNING),
    TESTING("testing", "Testing", false, true, PetAction.RUNNING),
    WEB("web", "Web", false, false, PetAction.RUNNING),
    DELEGATING("delegating", "Subagents", false, true, PetAction.RUNNING),
    PLANNING("planning", "Planning", false, true, PetAction.NEEDS_INPUT),

    // Result and connection states
    SUCCESS("success", "Success", false, true, PetAction.READY),
    ERROR("error", "Error", false, true, PetAction.BLOCKED),
    PERMISSION("permission", "Needs Approval", false, true, PetAction.NEEDS_INPUT),
    WAITING("waiting", "Waiting", false, false, PetAction.NEEDS_INPUT),
    FINISHED("finished", "Finished", false, true, PetAction.READY),
    TIRED("tired", "Tired", false, false, PetAction.BLOCKED),
    SAD("sad", "Sad", false, false, PetAction.BLOCKED),
    DISCONNECTED("disconnected", "Disconnected", false, false, PetAction.IDLE),

    // Interaction and time-based reactions
    PETTED("petted", "Petted", true, false, PetAction.READY),
    GIGGLE("giggle", "Giggle", true, false, PetAction.JUMP),
    DELIGHTED("delighted", "Delighted", true, false, PetAction.JUMP),
    MORNING("morning", "Morning", true, false, PetAction.WAVE),
    AFTERNOON("afternoon", "Afternoon", true, false, PetAction.WAVE),
    EVENING("evening", "Evening", true, false, PetAction.WAVE),
    NIGHT("night", "Night", true, false, PetAction.IDLE),
    STRETCH("stretch", "Stretch", true, false, PetAction.JUMP),
    HURT("hurt", "Hurt", true, false, PetAction.BLOCKED);

    companion object {
        fun fromKey(raw: String?): ExtendedAnimState? {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireKey == cleaned }
        }
    }
}

data class ExtendedFrameSpec(
    val index: Int,
    val durationMs: Int,
)

data class ExtendedStateManifest(
    val state: String,
    val sheet: String,
    val frameCount: Int,
    val loop: Boolean,
    val stillFrame: Int,
    val totalDurationMs: Int,
    val frames: List<ExtendedFrameSpec>,
)

data class ExtendedAnimationsManifest(
    val formatVersion: Int = 1,
    val cellWidth: Int = 144,
    val cellHeight: Int = 136,
    val pixelScale: Int = 2,
    val anchorX: Int = 72,
    val anchorY: Int = 120,
    val defaultState: String = "idle",
    val states: Map<String, ExtendedStateManifest> = emptyMap(),
) {
    fun hasState(stateKey: String): Boolean = states.containsKey(stateKey)

    fun frameAt(stateKey: String, elapsedMs: Long, reducedMotion: Boolean = false): Pair<ExtendedStateManifest, Int>? {
        val anim = states[stateKey] ?: states[defaultState] ?: states.values.firstOrNull() ?: return null
        if (reducedMotion || anim.frames.isEmpty()) {
            val safeStill = anim.stillFrame.coerceIn(0, (anim.frameCount - 1).coerceAtLeast(0))
            return Pair(anim, safeStill)
        }
        val total = anim.totalDurationMs.coerceAtLeast(1).toLong()
        if (!anim.loop && elapsedMs >= total) {
            val last = anim.frames.last().index.coerceIn(0, (anim.frameCount - 1).coerceAtLeast(0))
            return Pair(anim, last)
        }
        val t = if (anim.loop) ((elapsedMs % total) + total) % total else elapsedMs.coerceAtLeast(0L)
        var cursor = 0L
        for (fr in anim.frames) {
            val end = cursor + fr.durationMs.coerceAtLeast(10)
            if (t < end) {
                return Pair(anim, fr.index.coerceIn(0, (anim.frameCount - 1).coerceAtLeast(0)))
            }
            cursor = end
        }
        return Pair(anim, anim.frames.last().index.coerceIn(0, (anim.frameCount - 1).coerceAtLeast(0)))
    }
}

data class PetAttribution(
    val upstreamProject: String = "",
    val upstreamVersion: String = "",
    val upstreamCommit: String = "",
    val copyright: String = "",
    val license: String = "",
    val noticeFile: String = "",
    val provenance: String = "",
)

data class EmotionProfile(
    val happiness: Int = 78,
    val affection: Int = 55,
    val energy: Int = 92,
    val hunger: Int = 82, // 100 = well-fed, 0 = very hungry
    val calmness: Int = 85,
    val curiosity: Int = 72,
    val primaryEmotion: PetEmotion = PetEmotion.HAPPY,
    val lastInteractionAt: Long = System.currentTimeMillis(),
)

data class PetVoiceProfile(
    val pitch: Float = 1.15f,
    val speechRate: Float = 1.02f,
    val styleLabel: String = "Warm & Playful",
    val preferDeepVoice: Boolean = false,
)

data class PetSpecialAction(
    val label: String = "Special Trick",
    val emoji: String = "✨",
    val action: String = "READY",
    val mood: String = "excited",
    val energyDelta: Int = -2,
    val affectionDelta: Int = 5,
    val happinessDelta: Int = 10,
    val lines: List<String> = listOf("Ta-da! Watch my signature move! ✨"),
)

data class PetCareLabels(
    val feed: String = "🍙 Feed",
    val play: String = "🎾 Play",
    val work: String = "💻 Work",
    val party: String = "🎉 Party",
    val sleep: String = "💤 Nap",
)

data class PetActionChoreography(
    val tap: String = "WAVE",
    val pet: String = "READY",
    val feed: String = "READY",
    val play: String = "JUMP",
    val work: String = "RUNNING",
    val celebrate: String = "READY",
    val sleep: String = "IDLE",
)

data class PetPersonalityProfile(
    val role: String = "warm, cheerful, playful anime companion",
    val speechStyle: String = "warm, cozy, friendly, concise",
    val intro: String = "Hi! I'm ready to hang out! ✨",
    val thinking: String = "Thinking... ✨",
    val longPress: String = "What should we do together? ✨",
    val morning: String = "Good morning!",
    val afternoon: String = "Good afternoon!",
    val evening: String = "Good evening!",
    val lateNight: String = "Up late tonight?",
    val napping: List<String> = listOf("Yawn... Time for a cozy power nap 💤"),
    val hungry: List<String> = listOf("My tummy is rumbling... Snack time? 🍙"),
    val sulking: List<String> = listOf("Hmph! Give me gentle head pats to make up 😤"),
    val attention: List<String> = listOf("Hey! I miss you! Double-tap to chat 💖"),
    val celebrating: List<String> = listOf("Feeling awesome right now! Let's celebrate! ✨"),
    val curious: List<String> = listOf("Ooh, what are we working on next? ✨"),
    val offlineReplies: Map<String, String> = emptyMap(),
    val tap: List<String> = listOf("Hello there! ✨", "Mrrp! 🐾", "How are you doing? 💖"),
    val pet: List<String> = listOf("So happy right now! 💖🐾", "Yay~ More head pats please! ✨"),
    val drag: List<String> = listOf("Whoa! You're lifting me up! 🐾"),
    val dizzy: List<String> = listOf("Whoa, my head is spinning! 😵‍💫"),
    val charging: List<String> = listOf("Charging up! Feeling energized! ⚡"),
    val unplugged: List<String> = listOf("Unplugged and ready to go! 🔋"),
    val lowBattery: List<String> = listOf("Battery is low! Time to charge! 🪫"),
    val unlock: List<String> = listOf("Welcome back! Glad to see you! ✨"),
    val music: List<String> = listOf("Listening to music? Awesome! 🎵"),
    val coding: List<String> = listOf("Coding away? You've got this! 💻✨"),
    val gaming: List<String> = listOf("Game time! Let's win this! 🎮🔥"),
    val chatting: List<String> = listOf("Who are you chatting with? 💬"),
    val offline: List<String> = listOf("Looks like we're offline 📡"),
    val online: List<String> = listOf("Back online! ✨"),
    val feed: List<String> = listOf("Yummy! Tastes so good! 🍙💖"),
    val sleep: List<String> = listOf("Mmm... Time for a quick nap 💤"),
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
    val thumbnailPath: String? = null,
    val extendedAnimationsPath: String? = null,
    val extendedAnimations: ExtendedAnimationsManifest? = null,
    val isBuiltIn: Boolean = true,
    val voice: PetVoiceProfile = PetVoiceProfile(),
    val specialAction: PetSpecialAction = PetSpecialAction(),
    val careLabels: PetCareLabels = PetCareLabels(),
    val actions: PetActionChoreography = PetActionChoreography(),
    val personality: PetPersonalityProfile = PetPersonalityProfile.DEFAULT,
    val personalitySi: Map<String, List<String>> = emptyMap(),
    val attribution: PetAttribution? = null,
) {
    val supportsExtendedStates: Boolean
        get() = extendedAnimations != null && extendedAnimations.states.isNotEmpty()

    val isPixelArt: Boolean
        get() = extendedAnimations != null && extendedAnimations.pixelScale >= 1
}

data class PetState(
    val activePetId: String = "mochi-cat",
    val petName: String = "Mochi",
    val mood: String = "happy",
    val energy: Int = 92,
    val affection: Int = 55,
    val scale: Float = 1.0f,
    val updatedAt: Long = System.currentTimeMillis(),
    val emotions: EmotionProfile = EmotionProfile(
        affection = affection,
        energy = energy,
        primaryEmotion = PetEmotion.fromKey(mood),
        lastInteractionAt = updatedAt,
    ),
    val xp: Int = 0,
    val level: Int = 1,
    val growthStage: PetGrowthStage = PetGrowthStage.HATCHLING,
    val streakDays: Int = 1,
    val lastCheckInDate: String = "",
    val unlockedBadges: List<String> = emptyList(),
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
    val importance: Int = 3,
    val source: String = "user",
)

enum class AiMode {
    HYBRID,
    FIREBASE_AI,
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
    val aiAgentReactions: Boolean = true,
    val breakReminderEnabled: Boolean = false,
    val breakReminderMinutes: Int = 60,
    val animationMode: AnimationMode = AnimationMode.FULL,
    val idleBoredMinutes: Int = 5,
    val idleCoffeeMinutes: Int = 10,
    val idleSleepingMinutes: Int = 15,
    val privacyLocalOnlyActivity: Boolean = true,
    val voiceRepliesEnabled: Boolean = false,
    val voiceAutoSpeakOverlay: Boolean = false,
    val voiceLocale: String = "en-US",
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
    APP_BROWSING,
    APP_READING,
    FEED,
    PLAY,
    WORK,
    CELEBRATE,
    SLEEP,
    SPECIAL,
}
