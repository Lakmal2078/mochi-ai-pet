package com.mochipet.firebase

import com.mochipet.model.ChatMessage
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
        "sleepy",
        "working",
        "excited",
        "dizzy",
        "playful",
        "needs_input",
    )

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
        if (trimmedEmail.isEmpty()) return "කරුණාකර Email ලිපිනය ඇතුළත් කරන්න."
        if (trimmedEmail.length > 254 || !EMAIL_REGEX.matches(trimmedEmail)) {
            return "වලංගු Email ලිපිනයක් ඇතුළත් කරන්න."
        }
        if (password.length < 6) {
            return "මුරපදය අවම වශයෙන් අක්ෂර 6ක් විය යුතුයි."
        }
        return null
    }

    fun toPetStateMap(state: PetState): Map<String, Any> {
        val safeName = state.petName.trim().take(40).ifBlank { "Mochi" }
        val safeUpdatedAt = if (state.updatedAt > 0L) state.updatedAt else System.currentTimeMillis()
        return mapOf(
            "activePetId" to sanitizePetId(state.activePetId),
            "petName" to safeName,
            "mood" to normalizeMood(state.mood),
            "energy" to state.energy.coerceIn(0, 100),
            "affection" to state.affection.coerceIn(0, 100),
            "scale" to state.scale.toDouble().coerceIn(0.4, 3.0),
            "updatedAt" to safeUpdatedAt,
        )
    }

    fun fromPetStateMap(data: Map<String, Any?>): PetState {
        return PetState(
            activePetId = sanitizePetId((data["activePetId"] as? String).orEmpty()),
            petName = (data["petName"] as? String)?.trim()?.take(40)?.ifBlank { "Mochi" } ?: "Mochi",
            mood = normalizeMood((data["mood"] as? String).orEmpty()),
            energy = ((data["energy"] as? Number)?.toInt() ?: 100).coerceIn(0, 100),
            affection = ((data["affection"] as? Number)?.toInt() ?: 50).coerceIn(0, 100),
            scale = ((data["scale"] as? Number)?.toFloat() ?: 1.0f).coerceIn(0.4f, 3.0f),
            updatedAt = ((data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()).coerceAtLeast(1L),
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
        return mapOf(
            "id" to safeId,
            "fact" to safeFact,
            "category" to safeCategory,
            "updatedAt" to safeUpdatedAt,
        )
    }

    fun fromPetMemoryMap(docId: String, data: Map<String, Any?>): PetMemory? {
        val fact = (data["fact"] as? String)?.trim().orEmpty()
        if (fact.isEmpty()) return null
        val id = (data["id"] as? String)?.trim()?.ifBlank { docId } ?: docId
        val category = (data["category"] as? String)?.trim()?.ifBlank { "general" } ?: "general"
        val updatedAt = ((data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()).coerceAtLeast(1L)
        return PetMemory(
            id = id,
            fact = fact,
            category = category,
            updatedAt = updatedAt,
        )
    }
}
