package com.mochipet

import com.mochipet.memory.MemoryManager
import com.mochipet.model.PetMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryManagerTest {

    @Test
    fun extractsOwnerNameAndPreferencesWithoutFalsePositives() {
        val nameMem = MemoryManager.extractLocalMemory("Hi Mochi, my name is Lakmal!")
        assertNotNull(nameMem)
        assertEquals("name", nameMem!!.category)
        assertTrue(nameMem.fact.contains("Lakmal"))

        val workMem = MemoryManager.extractLocalMemory("I work as an Android developer")
        assertNotNull(workMem)
        assertEquals("work", workMem!!.category)

        val prefMem = MemoryManager.extractLocalMemory("I love drinking matcha lattes at night")
        assertNotNull(prefMem)
        assertEquals("preference", prefMem!!.category)

        // Should NOT falsely capture adjectives as names
        assertNull(MemoryManager.extractLocalMemory("I'm tired today"))
    }

    @Test
    fun mergesAndDeduplicatesMemoriesAndRecallsByRelevance() {
        val r1 = MemoryManager.mergeMemory(emptyList(), "Owner's name is Lakmal", "name", importance = 5, nowMs = 100L)
        assertTrue(r1.isNew)
        assertEquals(1, r1.memories.size)

        // Duplicate name updates existing entry instead of duplicating
        val r2 = MemoryManager.mergeMemory(r1.memories, "Owner's name is Lakmal S.", "name", importance = 5, nowMs = 200L)
        assertFalse(r2.isNew)
        assertEquals(1, r2.memories.size)
        assertEquals("Lakmal S.", MemoryManager.findOwnerName(r2.memories))

        val r3 = MemoryManager.mergeMemory(r2.memories, "Loves Kotlin and Jetpack Compose", "preference", importance = 4, nowMs = 300L)
        val r4 = MemoryManager.mergeMemory(r3.memories, "Drinks coffee in the morning", "routine", importance = 2, nowMs = 400L)

        val recalled = MemoryManager.recallRelevant(r4.memories, "Help me with Kotlin code", maxCount = 2)
        assertEquals(2, recalled.size)
        assertTrue(recalled.any { it.category == "name" })
        assertTrue(recalled.any { it.fact.contains("Kotlin") })
    }
}
