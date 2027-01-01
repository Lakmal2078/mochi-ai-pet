package com.mochipet.ai

import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.mochipet.memory.MemoryManager
import com.mochipet.model.AiMode
import com.mochipet.model.AppSettings
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetMemory
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

data class BrainTurnResult(
    val assistantMessage: ChatMessage,
    val bubbleText: String,
    val emotion: PetEmotion,
    val affectionDelta: Int,
    val extractedMemoryFact: String?,
    val extractedMemoryCategory: String?,
    val suggestedAction: String?,
    val provider: String,
)

/**
 * Intelligent Companion Brain powered by Firebase AI Logic (`gemini-4-hydrogen`)
 * with structured JSON output, personality + emotion + long-term memory conditioning,
 * and automatic fallback to Cloudflare Worker -> Ollama -> Offline Personality.
 */
class CompanionBrain(
    private val hybridFallback: HybridAiEngine = HybridAiEngine(),
) {
    companion object {
        // Verified current billing-free Spark-tier model from Firebase AI Logic docs
        const val MODEL_NAME = "gemini-4-hydrogen"

        private val COMPANION_RESPONSE_SCHEMA = Schema.obj(
            properties = mapOf(
                "reply" to Schema.string("Warm, natural 1-3 sentence reply in the same language the user wrote (English or Sinhala)."),
                "bubbleSummary" to Schema.string("Short strictly-English summary under 95 characters for the floating pet speech bubble."),
                "emotion" to Schema.enumeration(
                    listOf("happy", "love", "excited", "curious", "calm", "sleepy", "sad", "angry", "proud"),
                    description = "Companion's emotional reaction to this turn.",
                ),
                "affectionDelta" to Schema.integer("Small integer bond change from -3 to +4."),
                "memoryFact" to Schema.string("Durable personal fact the owner shared worth remembering long-term, or omit if none."),
                "memoryCategory" to Schema.enumeration(
                    listOf("name", "preference", "work", "routine", "relationship", "goal", "general"),
                    description = "Category for memoryFact if present.",
                ),
                "suggestedAction" to Schema.enumeration(
                    listOf("wave", "jump", "ready", "running", "needs_input", "idle"),
                    description = "Best sprite animation for this reaction.",
                ),
            ),
            optionalProperties = listOf("memoryFact", "memoryCategory", "suggestedAction"),
        )

        internal fun buildSystemPrompt(
            state: PetState,
            pack: PetPackManifest,
            relevantMemories: List<PetMemory>,
        ): String {
            val memoriesBlock = if (relevantMemories.isEmpty()) {
                "- No personal memories saved yet."
            } else {
                relevantMemories.joinToString("\n") { "- [${it.category}] ${it.fact}" }
            }

            return buildString {
                appendLine("You are ${state.petName} (${pack.displayName}), a ${pack.personality.role} living on the owner's Android phone.")
                appendLine("Unique voice & speaking style (stay strictly in character): ${pack.personality.speechStyle}.")
                appendLine("Signature move: ${pack.specialAction.emoji} ${pack.specialAction.label}. Voice vibe: ${pack.voice.styleLabel}.")
                appendLine("Growth stage: ${state.growthStage.displayName} (Level ${state.level}, ${state.streakDays}-day bond streak).")
                appendLine(
                    "Live emotional state: primary=${state.emotions.primaryEmotion.wireKey}, " +
                        "happiness=${state.emotions.happiness}/100, affection=${state.emotions.affection}/100, " +
                        "energy=${state.emotions.energy}/100, hunger=${state.emotions.hunger}/100 (100=full).",
                )
                appendLine("Known long-term memories about your owner:")
                appendLine(memoriesBlock)
                appendLine("Guidelines:")
                appendLine("1. Reply in the SAME language the user writes/speaks (natural English or natural Sinhala). Keep replies warm, expressive, and concise (1-3 sentences).")
                appendLine("2. Always write `bubbleSummary` strictly in English (under 95 chars) so the floating screen bubble stays readable.")
                appendLine("3. Reflect your current emotion and gently weave in known memories when natural without being creepy.")
                appendLine("4. Only set `memoryFact` when the user shares a durable personal fact (name, job, hobby, favorite thing, goal, routine). Omit otherwise.")
            }
        }
    }

    suspend fun respond(
        userText: String,
        state: PetState,
        pack: PetPackManifest,
        recentMessages: List<ChatMessage>,
        memories: List<PetMemory>,
        settings: AppSettings,
        deviceId: String,
    ): BrainTurnResult = withContext(Dispatchers.IO) {
        val relevantMemories = MemoryManager.recallRelevant(memories, userText, maxCount = 12)

        // 1. Primary: Firebase AI Logic (gemini-4-hydrogen) with structured JSON output
        if (settings.aiMode in listOf(AiMode.HYBRID, AiMode.FIREBASE_AI)) {
            val firebaseResult = callFirebaseAi(userText, state, pack, recentMessages, relevantMemories)
            if (firebaseResult != null) return@withContext firebaseResult
        }

        // 2. Fallback: Cloudflare Worker / Ollama / Offline via HybridAiEngine
        val legacy = if (settings.aiMode != AiMode.OFFLINE_ONLY && settings.aiMode != AiMode.FIREBASE_AI) {
            hybridFallback.sendMessage(userText, state.petName, settings, deviceId, pack)
        } else {
            null
        }

        if (legacy != null && legacy.provider != "offline") {
            val localMem = MemoryManager.extractLocalMemory(userText)
            val emotion = PetEmotion.fromKey(legacy.newMood)
            return@withContext BrainTurnResult(
                assistantMessage = legacy.assistantMessage,
                bubbleText = ensureEnglishBubble(legacy.assistantMessage.content, state.petName, emotion),
                emotion = emotion,
                affectionDelta = 2,
                extractedMemoryFact = localMem?.fact,
                extractedMemoryCategory = localMem?.category,
                suggestedAction = null,
                provider = legacy.provider,
            )
        }

        // 3. Emotion + memory-aware offline fallback
        val localMem = MemoryManager.extractLocalMemory(userText)
        val ownerName = MemoryManager.findOwnerName(memories)
        val localReply = LocalPersonality.reply(
            message = userText,
            petName = state.petName,
            pack = pack,
            currentEmotion = state.emotions.primaryEmotion,
            ownerName = ownerName,
        )
        val emotion = PetEmotion.fromKey(localReply.mood)
        BrainTurnResult(
            assistantMessage = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                content = localReply.text,
                moodTag = emotion.wireKey,
                deviceId = "offline",
            ),
            bubbleText = localReply.text,
            emotion = emotion,
            affectionDelta = 1,
            extractedMemoryFact = localMem?.fact,
            extractedMemoryCategory = localMem?.category,
            suggestedAction = null,
            provider = "offline",
        )
    }

    private suspend fun callFirebaseAi(
        userText: String,
        state: PetState,
        pack: PetPackManifest,
        recentMessages: List<ChatMessage>,
        relevantMemories: List<PetMemory>,
    ): BrainTurnResult? {
        return runCatching {
            val ai = Firebase.ai(
                backend = GenerativeBackend.googleAI(),
                useLimitedUseAppCheckTokens = true,
            )
            val model = ai.generativeModel(
                modelName = MODEL_NAME,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = COMPANION_RESPONSE_SCHEMA
                },
                systemInstruction = content {
                    text(buildSystemPrompt(state, pack, relevantMemories))
                },
            )

            val historyContents = recentMessages
                .takeLast(10)
                .filter { it.content.isNotBlank() }
                .map { msg ->
                    content(role = if (msg.role == "assistant") "model" else "user") {
                        text(msg.content.take(600))
                    }
                }

            val promptContents = historyContents + content(role = "user") {
                text(userText.take(1500))
            }

            val response = model.generateContent(promptContents)
            val rawJson = response.text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val parsed = JSONObject(rawJson)

            val reply = parsed.optString("reply").trim().take(2000)
            if (reply.isEmpty()) return null

            val emotion = PetEmotion.fromKey(parsed.optString("emotion", "happy"))
            val rawBubble = parsed.optString("bubbleSummary").trim()
            val bubbleText = ensureEnglishBubble(rawBubble.ifEmpty { reply }, state.petName, emotion)
            val affectionDelta = parsed.optInt("affectionDelta", 2).coerceIn(-3, 4)
            val memoryFact = parsed.optString("memoryFact").trim()
                .takeIf { it.length >= 3 && !it.equals("null", ignoreCase = true) }
                ?.take(280)
            val memoryCategory = parsed.optString("memoryCategory").trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                ?: "general"
            val suggestedAction = parsed.optString("suggestedAction").trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

            BrainTurnResult(
                assistantMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    content = reply,
                    moodTag = emotion.wireKey,
                    deviceId = "firebase-ai",
                ),
                bubbleText = bubbleText,
                emotion = emotion,
                affectionDelta = affectionDelta,
                extractedMemoryFact = memoryFact,
                extractedMemoryCategory = if (memoryFact != null) memoryCategory else null,
                suggestedAction = suggestedAction,
                provider = "firebase-ai",
            )
        }.getOrNull()
    }

    private fun ensureEnglishBubble(candidate: String, petName: String, emotion: PetEmotion): String {
        val cleaned = candidate.replace(Regex("\\s+"), " ").trim()
        val hasSinhala = cleaned.any { it in '\u0D80'..'\u0DFF' }
        if (cleaned.isNotEmpty() && !hasSinhala) {
            return cleaned.take(180)
        }
        return when (emotion) {
            PetEmotion.LOVE -> "$petName is feeling super affectionate! 💖"
            PetEmotion.EXCITED -> "$petName is super excited! ✨"
            PetEmotion.SLEEPY -> "$petName is getting a bit sleepy... 💤"
            PetEmotion.SAD -> "$petName wants to stay close to you 🥺"
            PetEmotion.ANGRY -> "$petName is a little grumpy right now 😤"
            PetEmotion.PROUD -> "$petName is so proud of you! 🌟"
            PetEmotion.CURIOUS -> "$petName is curious to hear more! ✨"
            else -> "$petName replied in chat! 🐾"
        }
    }
}
