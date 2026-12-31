package com.mochipet.memory

import com.mochipet.model.PetMemory
import java.util.UUID

data class ExtractedMemory(
    val fact: String,
    val category: String,
    val importance: Int,
)

data class MemoryMergeResult(
    val memories: List<PetMemory>,
    val addedOrUpdated: PetMemory?,
    val isNew: Boolean,
)

/**
 * Pure Kotlin Long-Term Memory Engine.
 * Handles offline fact extraction, deduplication, importance ranking, and contextual prompt recall.
 */
object MemoryManager {

    const val MAX_MEMORIES = 50
    val ALLOWED_CATEGORIES = setOf("name", "preference", "work", "routine", "relationship", "goal", "general")

    private val NAME_REGEX = Regex("(?i)\\b(?:my name is|call me|i am called|i'm)\\s+([A-Za-z][A-Za-z\\s'-]{1,28})")
    private val LOVE_LIKE_REGEX = Regex("(?i)\\b(?:i love|i really like|my favorite [^.,!?]{1,24} is)\\s+([^.,!?]{2,80})")
    private val WORK_REGEX = Regex("(?i)\\b(?:i work as|i am a|i'm a|i study)\\s+([^.,!?]{2,70})")
    private val GOAL_REGEX = Regex("(?i)\\b(?:my goal is|i want to learn|i'm learning|i am building)\\s+([^.,!?]{2,80})")

    private val NON_NAME_WORDS = setOf(
        "happy", "sad", "tired", "sleepy", "hungry", "busy", "coding", "working",
        "bored", "good", "fine", "great", "okay", "ok", "sick", "ready", "here", "back",
    )

    fun extractLocalMemory(userMessage: String): ExtractedMemory? {
        val trimmed = userMessage.trim()
        if (trimmed.length < 6) return null

        NAME_REGEX.find(trimmed)?.let { match ->
            val rawName = match.groupValues[1].trim().split(Regex("\\s+")).take(2).joinToString(" ")
            val firstWord = rawName.substringBefore(" ").lowercase()
            if (rawName.length in 2..30 && firstWord !in NON_NAME_WORDS) {
                return ExtractedMemory("Owner's name is $rawName", "name", importance = 5)
            }
        }

        WORK_REGEX.find(trimmed)?.let { match ->
            val detail = match.groupValues[1].trim()
            if (detail.length >= 3) {
                return ExtractedMemory("Owner: ${match.value.trim()}", "work", importance = 4)
            }
        }

        LOVE_LIKE_REGEX.find(trimmed)?.let { match ->
            val detail = match.value.trim().take(160)
            return ExtractedMemory("Owner preference: $detail", "preference", importance = 4)
        }

        GOAL_REGEX.find(trimmed)?.let { match ->
            val detail = match.value.trim().take(160)
            return ExtractedMemory("Owner goal: $detail", "goal", importance = 4)
        }

        return null
    }

    fun normalizeCategory(raw: String?): String {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return if (clean in ALLOWED_CATEGORIES) clean else "general"
    }

    fun mergeMemory(
        existing: List<PetMemory>,
        fact: String,
        category: String = "general",
        importance: Int = 3,
        source: String = "ai",
        nowMs: Long = System.currentTimeMillis(),
    ): MemoryMergeResult {
        val cleanFact = fact.replace(Regex("\\s+"), " ").trim().take(280)
        if (cleanFact.length < 3) {
            return MemoryMergeResult(existing, null, isNew = false)
        }

        val cleanCategory = normalizeCategory(category)
        val safeImportance = importance.coerceIn(1, 5)
        val normalizedNew = normalizeForCompare(cleanFact)

        val duplicate = existing.firstOrNull { mem ->
            val normExisting = normalizeForCompare(mem.fact)
            normExisting == normalizedNew ||
                (cleanCategory == "name" && mem.category == "name") ||
                (normExisting.length > 10 && normalizedNew.contains(normExisting)) ||
                (normalizedNew.length > 10 && normExisting.contains(normalizedNew))
        }

        if (duplicate != null) {
            val updated = duplicate.copy(
                fact = cleanFact,
                category = cleanCategory,
                importance = maxOf(duplicate.importance, safeImportance),
                source = source,
                updatedAt = nowMs,
            )
            val next = (listOf(updated) + existing.filterNot { it.id == duplicate.id })
                .sortedByDescending { it.updatedAt }
                .take(MAX_MEMORIES)
            return MemoryMergeResult(next, updated, isNew = false)
        }

        val created = PetMemory(
            id = UUID.randomUUID().toString(),
            fact = cleanFact,
            category = cleanCategory,
            updatedAt = nowMs,
            importance = safeImportance,
            source = source,
        )
        val next = (listOf(created) + existing)
            .sortedWith(compareByDescending<PetMemory> { it.importance }.thenByDescending { it.updatedAt })
            .take(MAX_MEMORIES)
            .sortedByDescending { it.updatedAt }

        return MemoryMergeResult(next, created, isNew = true)
    }

    fun recallRelevant(
        memories: List<PetMemory>,
        query: String,
        maxCount: Int = 12,
    ): List<PetMemory> {
        if (memories.isEmpty()) return emptyList()
        val queryTokens = tokenize(query)
        return memories
            .sortedByDescending { mem ->
                val memTokens = tokenize(mem.fact)
                val overlap = if (queryTokens.isEmpty()) 0 else queryTokens.count { it in memTokens }
                val nameBoost = if (mem.category == "name") 40 else 0
                overlap * 25 + mem.importance * 10 + nameBoost
            }
            .take(maxCount.coerceAtLeast(1))
    }

    fun findOwnerName(memories: List<PetMemory>): String? {
        val nameMem = memories.firstOrNull { it.category == "name" } ?: return null
        val extracted = nameMem.fact
            .substringAfter("is ", "")
            .trim()
            .ifBlank { nameMem.fact.trim() }
        return extracted.take(30).ifBlank { null }
    }

    private fun normalizeForCompare(text: String): String {
        return text.lowercase().replace(Regex("[^a-z0-9\\s]"), "").replace(Regex("\\s+"), " ").trim()
    }

    private fun tokenize(text: String): Set<String> {
        return normalizeForCompare(text)
            .split(" ")
            .filter { it.length >= 3 }
            .toSet()
    }
}
