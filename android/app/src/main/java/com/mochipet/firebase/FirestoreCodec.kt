package com.mochipet.firebase

import com.mochipet.model.ChatMessage
import com.mochipet.model.EmotionProfile
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetState

/**
 * Pure Kotlin serialization and validation helpers matching `firestore.rules` 1:1.
 * Kept free of Android/Firebase runtime dependencies so it can be unit tested directly.
 */
object FirestoreCodec {

    val ALLOWED_MOODS: Set<String> = setOf(
        "idle",
        "happy",
        "love",
        "sleepy",
        "working",
        "excited",
        "dizzy",
        "playful",
        "needs_input",
        "sad",
        "angry",
        "curious",
        "calm",
        "proud",
    )

    val ALLOWED_MEMORY_SOURCES: Set<String> = setOf("ai", "user", "system")

    private val PET_ID_REGEX = Regex("^[a-z0-9_-]{1,48}$")
    private val EMAIL_REGEX = Regex("^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")

    fun normalizeMood(mood: String): String {
        val cleaned = mood.trim().lowercase()
        return if (cleaned in ALLOWED_MOODS) cleaned else "idle"
    }

    fun sanitizePetId(petId: String): String {
        val cleaned = petId.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "").take(48)
        return if (cleaned.isNotEmpty() && PET_ID_REGEX.matches(cleaned)) cleaned else "mochi-cat"
    }

    fun validateEmailPassword(email: String, password: String): String? {
        val trimmedEmail = email.trim()
        if (trimmedEmail.isEmpty()) return "Please enter your email address."
        if (trimmedEmail.length > 254 || !EMAIL_REGEX.matches(trimmedEmail)) {
            return "Please enter a valid email address."
        }
        if (password.length < 6) {
            return "Password must be at least 6 characters long."
        }
        return null
    }

    fun toPetStateMap(state: PetState): Map<String, Any> {
        val safeName = state.petName.trim().take(40).ifBlank { "Mochi" }
        val safeUpdatedAt = if (state.updatedAt > 0L) state.updatedAt else System.currentTimeMillis()
        val safeLastInteraction = if (state.emotions.lastInteractionAt > 0L) state.emotions.lastInteractionAt else safeUpdatedAt
        val safeEnergy = state.emotions.energy.coerceIn(0, 100)
        val safeAffection = state.emotions.affection.coerceIn(0, 100)
        val safeLevel = state.level.coerceIn(1, 50)
        val safeBadges = state.unlockedBadges
            .map { it.trim().take(32) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(32)

        return mapOf(
            "activePetId" to sanitizePetId(state.activePetId),
            "petName" to safeName,
            "mood" to normalizeMood(state.mood),
            "energy" to safeEnergy,
            "affection" to safeAffection,
            "scale" to state.scale.toDouble().coerceIn(0.4, 3.0),
            "updatedAt" to safeUpdatedAt,
            "happiness" to state.emotions.happiness.coerceIn(0, 100),
            "hunger" to state.emotions.hunger.coerceIn(0, 100),
            "calmness" to state.emotions.calmness.coerceIn(0, 100),
            "curiosity" to state.emotions.curiosity.coerceIn(0, 100),
            "primaryEmotion" to state.emotions.primaryEmotion.wireKey,
            "lastInteractionAt" to safeLastInteraction,
            "xp" to state.xp.coerceIn(0, 1_000_000),
            "level" to safeLevel,
            "growthStage" to state.growthStage.wireKey,
            "streakDays" to state.streakDays.coerceIn(1, 3650),
            "lastCheckInDate" to state.lastCheckInDate.trim().take(16),
            "unlockedBadges" to safeBadges,
        )
    }

    fun fromPetStateMap(data: Map<String, Any?>): PetState {
        val energy = ((data["energy"] as? Number)?.toInt() ?: 92).coerceIn(0, 100)
        val affection = ((data["affection"] as? Number)?.toInt() ?: 55).coerceIn(0, 100)
        val mood = normalizeMood((data["mood"] as? String).orEmpty())
        val updatedAt = ((data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()).coerceAtLeast(1L)
        val level = ((data["level"] as? Number)?.toInt() ?: 1).coerceIn(1, 50)
        val primaryEmotion = PetEmotion.fromKey((data["primaryEmotion"] as? String) ?: mood)
        val emotions = EmotionProfile(
            happiness = ((data["happiness"] as? Number)?.toInt() ?: 78).coerceIn(0, 100),
            affection = affection,
            energy = energy,
            hunger = ((data["hunger"] as? Number)?.toInt() ?: 82).coerceIn(0, 100),
            calmness = ((data["calmness"] as? Number)?.toInt() ?: 85).coerceIn(0, 100),
            curiosity = ((data["curiosity"] as? Number)?.toInt() ?: 72).coerceIn(0, 100),
            primaryEmotion = primaryEmotion,
            lastInteractionAt = ((data["lastInteractionAt"] as? Number)?.toLong() ?: updatedAt).coerceAtLeast(1L),
        )
        val badges = (data["unlockedBadges"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.take(32)?.ifBlank { null } }
            ?.distinct()
            ?.take(32)
            .orEmpty()

        return PetState(
            activePetId = sanitizePetId((data["activePetId"] as? String).orEmpty()),
            petName = (data["petName"] as? String)?.trim()?.take(40)?.ifBlank { "Mochi" } ?: "Mochi",
            mood = mood,
            energy = energy,
            affection = affection,
            scale = ((data["scale"] as? Number)?.toFloat() ?: 1.0f).coerceIn(0.4f, 3.0f),
            updatedAt = updatedAt,
            emotions = emotions,
            xp = ((data["xp"] as? Number)?.toInt() ?: 0).coerceIn(0, 1_000_000),
            level = level,
            growthStage = PetGrowthStage.fromKey(data["growthStage"] as? String, level),
            streakDays = ((data["streakDays"] as? Number)?.toInt() ?: 1).coerceIn(1, 3650),
            lastCheckInDate = (data["lastCheckInDate"] as? String)?.trim()?.take(16).orEmpty(),
            unlockedBadges = badges,
        )
    }

    fun toChatMessageMap(message: ChatMessage): Map<String, Any> {
        val safeId = message.id.trim().take(80).ifBlank { "msg-${System.currentTimeMillis()}" }
        val safeRole = if (message.role == "user") "user" else "assistant"
        val safeContent = message.content.trim().take(4000).ifBlank { "..." }
        val safeDeviceId = message.deviceId.trim().take(64).ifBlank { "android" }
        val safeCreatedAt = if (message.createdAt > 0L) message.createdAt else System.currentTimeMillis()
        val safeMoodTag = message.moodTag?.trim()?.take(32)?.ifBlank { null }

        val map = mutableMapOf<String, Any>(
            "id" to safeId,
            "role" to safeRole,
            "content" to safeContent,
            "deviceId" to safeDeviceId,
            "createdAt" to safeCreatedAt,
        )
        if (safeMoodTag != null) {
            map["moodTag"] = safeMoodTag
        }
        return map
    }

    fun fromChatMessageMap(docId: String, data: Map<String, Any?>): ChatMessage? {
        val content = (data["content"] as? String)?.trim().orEmpty()
        if (content.isEmpty()) return null
        val role = when (data["role"] as? String) {
            "user" -> "user"
            "assistant" -> "assistant"
            else -> return null
        }
        val id = (data["id"] as? String)?.trim()?.ifBlank { docId } ?: docId
        val moodTag = (data["moodTag"] as? String)?.trim()?.ifBlank { null }
        val deviceId = (data["deviceId"] as? String)?.trim()?.ifBlank { "cloud" } ?: "cloud"
        val createdAt = ((data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis()).coerceAtLeast(1L)
        return ChatMessage(
            id = id,
            role = role,
            content = content,
            moodTag = moodTag,
            deviceId = deviceId,
            createdAt = createdAt,
        )
    }

    fun toPetMemoryMap(memory: PetMemory): Map<String, Any> {
        val safeId = memory.id.trim().take(80).ifBlank { "mem-${System.currentTimeMillis()}" }
        val safeFact = memory.fact.trim().take(300).ifBlank { "Memory" }
        val safeCategory = memory.category.trim().take(32).ifBlank { "general" }
        val safeUpdatedAt = if (memory.updatedAt > 0L) memory.updatedAt else System.currentTimeMillis()
        val safeSource = memory.source.trim().lowercase().let { if (it in ALLOWED_MEMORY_SOURCES) it else "user" }
        return mapOf(
            "id" to safeId,
            "fact" to safeFact,
            "category" to safeCategory,
            "updatedAt" to safeUpdatedAt,
            "importance" to memory.importance.coerceIn(1, 5),
            "source" to safeSource,
        )
    }

    fun fromPetMemoryMap(docId: String, data: Map<String, Any?>): PetMemory? {
        val fact = (data["fact"] as? String)?.trim().orEmpty()
        if (fact.isEmpty()) return null
        val id = (data["id"] as? String)?.trim()?.ifBlank { docId } ?: docId
        val category = (data["category"] as? String)?.trim()?.ifBlank { "general" } ?: "general"
        val updatedAt = ((data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()).coerceAtLeast(1L)
        val importance = ((data["importance"] as? Number)?.toInt() ?: 3).coerceIn(1, 5)
        val source = (data["source"] as? String)?.trim()?.lowercase()
            ?.takeIf { it in ALLOWED_MEMORY_SOURCES } ?: "user"
        return PetMemory(
            id = id,
            fact = fact,
            category = category,
            updatedAt = updatedAt,
            importance = importance,
            source = source,
        )
    }
}
