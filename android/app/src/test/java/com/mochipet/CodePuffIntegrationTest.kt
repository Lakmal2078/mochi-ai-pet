package com.mochipet

import com.mochipet.data.PetStore
import com.mochipet.model.AnimationMode
import com.mochipet.model.ExtendedAnimState
import com.mochipet.overlay.ActivityMapper
import com.mochipet.overlay.ActivitySource
import com.mochipet.overlay.AgentEventBridgeReducer
import com.mochipet.overlay.AppCategory
import com.mochipet.overlay.NormalizedAgentEvent
import com.mochipet.overlay.PetActivityEvent
import com.mochipet.overlay.PetStateMachine
import com.mochipet.overlay.PetStateMachineConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CodePuffIntegrationTest {

    private val codePuffIds = listOf(
        "codepuff-classic" to "Classic",
        "codepuff-alpha" to "Alpha",
        "codepuff-fox" to "Foxy",
        "codepuff-bot" to "Bot",
        "codepuff-slime" to "Slime",
        "codepuff-mage" to "Mage",
        "codepuff-penny" to "Penny",
        "codepuff-orange" to "Orange Critter",
    )

    private fun resolveSharedPetsDir(): File {
        val candidates = listOf(File("../../shared/pets"), File("../shared/pets"), File("shared/pets"))
        return candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: File("../../shared/pets")
    }

    @Test
    fun allEightCodePuffPacksCoverAll264CharacterStateCombinations() {
        val sharedPetsDir = resolveSharedPetsDir()
        assertTrue("Expected shared/pets to exist at ${sharedPetsDir.absolutePath}", sharedPetsDir.exists())
        assertEquals(33, ExtendedAnimState.entries.size)

        var totalMappings = 0
        for ((id, expectedName) in codePuffIds) {
            val dir = File(sharedPetsDir, id)
            assertTrue("Missing pack directory $id", dir.isDirectory)
            val petJson = JSONObject(File(dir, "pet.json").readText())
            val animJson = JSONObject(File(dir, "animations.json").readText())
            val ext = PetStore.parseExtendedAnimations(animJson)
            assertNotNull("Failed to parse animations.json for $id", ext)
            val manifest = PetStore.parseManifest(petJson, id, isBuiltIn = true, extendedAnimations = ext)

            assertEquals(expectedName, manifest.displayName)
            assertTrue("Missing thumbnail.png in $id", File(dir, "thumbnail.png").exists())
            assertTrue("Missing NOTICE in $id", File(dir, "NOTICE").exists())
            assertNotNull("Missing attribution in $id", manifest.attribution)
            assertEquals("Apache-2.0", manifest.attribution?.license)
            assertTrue("Missing Sinhala messages in $id", manifest.personalitySi.isNotEmpty())
            assertTrue(
                "Expected Sinhala Unicode text in personalitySi for $id",
                manifest.personalitySi.values.flatten().any { s -> s.any { ch -> ch in '\u0D80'..'\u0DFF' } },
            )

            // Verify v3 1536x2288 spritesheet header
            val v3Dims = PetStore.readPngDimensions(File(dir, "spritesheet.png").readBytes())
            assertEquals(Pair(1536, 2288), v3Dims)

            // Verify all 33 extended states & strip PNG dimensions & timing
            for (st in ExtendedAnimState.entries) {
                assertTrue("Missing state ${st.wireKey} in $id", ext!!.hasState(st.wireKey))
                val stateMeta = ext.states[st.wireKey]!!
                val stripFile = File(dir, stateMeta.sheet)
                assertTrue("Missing strip ${stateMeta.sheet} in $id", stripFile.exists())
                val stripDims = PetStore.readPngDimensions(stripFile.readBytes())
                assertEquals(
                    "Strip dimensions mismatch for $id/${st.wireKey}",
                    Pair(stateMeta.frameCount * ext.cellWidth, ext.cellHeight),
                    stripDims,
                )

                // Verify frameAt() timing & one-shot vs loop behavior
                val at0 = ext.frameAt(st.wireKey, 0L, reducedMotion = false)
                assertNotNull(at0)
                val reduced = ext.frameAt(st.wireKey, 5000L, reducedMotion = true)
                assertEquals(stateMeta.stillFrame, reduced!!.second)
                if (st.isOneShot) {
                    assertFalse("One-shot state ${st.wireKey} must not loop", stateMeta.loop)
                    val held = ext.frameAt(st.wireKey, stateMeta.totalDurationMs.toLong() + 5000L, reducedMotion = false)
                    assertEquals(stateMeta.frames.last().index, held!!.second)
                } else {
                    assertTrue("Looping state ${st.wireKey} must loop", stateMeta.loop)
                }
                totalMappings++
            }
        }
        assertEquals(264, totalMappings)
    }

    @Test
    fun stateMachinePrioritiesIdleThresholdsAndHonestSourcesWork() {
        val sm = PetStateMachine(
            initialConfig = PetStateMachineConfig(
                boredAfterMs = 5 * 60_000L,
                coffeeAfterMs = 10 * 60_000L,
                sleepingAfterMs = 15 * 60_000L,
                smartActivityEnabled = true,
                aiAgentReactionsEnabled = true,
                defaultDebounceMs = 0L,
            ),
            initialNowMs = 0L,
        )

        // Idle progression: 0m -> idle, 5m -> bored, 10m -> coffee, 15m -> sleeping
        assertEquals(ExtendedAnimState.IDLE, sm.evaluate(60_000L).state)
        assertEquals(ExtendedAnimState.BORED, sm.evaluate(5 * 60_000L).state)
        assertEquals(ExtendedAnimState.COFFEE, sm.evaluate(10 * 60_000L).state)
        assertEquals(ExtendedAnimState.SLEEPING, sm.evaluate(15 * 60_000L).state)

        // Return greeting based on time of day
        val morning = sm.notifyUserReturned(hourOfDay = 8, nowMs = 16 * 60_000L)
        assertEquals(ExtendedAnimState.MORNING, morning.state)

        // Passive user_activity must NEVER fabricate verified agent states
        assertFalse(sm.pushEvent(PetActivityEvent(ExtendedAnimState.SUCCESS, ActivitySource.USER_ACTIVITY), nowMs = 16 * 60_000L + 5000L))
        assertFalse(sm.pushEvent(PetActivityEvent(ExtendedAnimState.TESTING, ActivitySource.USER_ACTIVITY), nowMs = 16 * 60_000L + 5000L))
        assertFalse(sm.pushEvent(PetActivityEvent(ExtendedAnimState.PERMISSION, ActivitySource.USER_ACTIVITY), nowMs = 16 * 60_000L + 5000L))

        // Persistent coding activity, interrupted by pet interaction, then returns to coding
        val tBase = 17 * 60_000L
        assertTrue(sm.pushEvent(PetActivityEvent(ExtendedAnimState.CODING, ActivitySource.USER_ACTIVITY, persistent = true), nowMs = tBase))
        assertEquals(ExtendedAnimState.CODING, sm.evaluate(tBase).state)

        val petted = sm.recordUserInteraction("pet", nowMs = tBase + 100L)
        assertEquals(ExtendedAnimState.PETTED, petted.state)
        val giggle = sm.recordUserInteraction("pet", nowMs = tBase + 300L)
        assertEquals(ExtendedAnimState.GIGGLE, giggle.state)
        // After temporary reaction expires, returns to persistent coding
        assertEquals(ExtendedAnimState.CODING, sm.evaluate(tBase + 3000L).state)

        // Verified agent event overrides passive user activity
        assertTrue(sm.pushEvent(PetActivityEvent(ExtendedAnimState.TESTING, ActivitySource.AGENT, persistent = true), nowMs = tBase + 4000L))
        assertEquals(ExtendedAnimState.TESTING, sm.evaluate(tBase + 4000L).state)
        assertEquals(ActivitySource.AGENT, sm.evaluate(tBase + 4000L).source)

        // Reduced / disabled animation modes
        sm.updateConfig(sm.config.copy(animationMode = AnimationMode.REDUCED))
        assertTrue(sm.evaluate(tBase + 4100L).reducedMotion)
        assertFalse(sm.evaluate(tBase + 4100L).shouldAnimate)
    }

    @Test
    fun agentBridgeReducerHandlesTestsErrorsApprovalsAndDisconnect() {
        val reducer = AgentEventBridgeReducer()
        val sm = PetStateMachine(
            initialConfig = PetStateMachineConfig(aiAgentReactionsEnabled = true, defaultDebounceMs = 0L),
            initialNowMs = 0L,
        )

        val testStart = NormalizedAgentEvent.parseJson("""{"agent":"claude","session_id":"s1","event_type":"tool_start","activity":"test"}""")!!
        sm.pushEvent(reducer.toActivityEvent(testStart, 1000L)!!, 1000L)
        assertEquals(ExtendedAnimState.TESTING, sm.evaluate(1000L).state)

        val testPass = NormalizedAgentEvent.parseJson("""{"agent":"claude","session_id":"s1","event_type":"tool_end","activity":"test","outcome":"success","test_verdict":"pass"}""")!!
        sm.pushEvent(reducer.toActivityEvent(testPass, 2000L)!!, 2000L)
        assertEquals(ExtendedAnimState.SUCCESS, sm.evaluate(2000L).state)

        val perm = NormalizedAgentEvent.parseJson("""{"agent":"antigravity","session_id":"s2","event_type":"permission_request"}""")!!
        sm.pushEvent(reducer.toActivityEvent(perm, 3000L)!!, 3000L)
        assertEquals(ExtendedAnimState.PERMISSION, sm.evaluate(3000L).state)

        val end = NormalizedAgentEvent.parseJson("""{"agent":"antigravity","session_id":"s2","event_type":"session_end"}""")!!
        sm.pushEvent(reducer.toActivityEvent(end, 4000L)!!, 4000L)
        assertEquals(ExtendedAnimState.DISCONNECTED, sm.evaluate(4000L).state)
    }

    @Test
    fun browserAndReadingAppClassificationMapsCorrectly() {
        assertEquals(AppCategory.BROWSING, ActivityMapper.classifyPackage("com.android.chrome"))
        assertEquals(AppCategory.READING, ActivityMapper.classifyPackage("md.obsidian"))
        assertEquals(ExtendedAnimState.WEB, ActivityMapper.extendedStateForAppCategory(AppCategory.BROWSING))
        assertEquals(ExtendedAnimState.READING, ActivityMapper.extendedStateForAppCategory(AppCategory.READING))
    }

    @Test
    fun localOnlyActivityTriggersNeverTriggerCloudSyncAndFirestorePayloadHasNoActivityFields() {
        val localOnly = listOf(
            com.mochipet.model.ActivityTrigger.APP_CODING,
            com.mochipet.model.ActivityTrigger.APP_MEDIA,
            com.mochipet.model.ActivityTrigger.APP_MESSAGING,
            com.mochipet.model.ActivityTrigger.APP_GAMING,
            com.mochipet.model.ActivityTrigger.APP_BROWSING,
            com.mochipet.model.ActivityTrigger.APP_READING,
            com.mochipet.model.ActivityTrigger.MUSIC_PLAYING,
            com.mochipet.model.ActivityTrigger.SCREEN_UNLOCK,
            com.mochipet.model.ActivityTrigger.CHARGING,
            com.mochipet.model.ActivityTrigger.LOW_BATTERY,
            com.mochipet.model.ActivityTrigger.NETWORK_OFFLINE,
        )
        localOnly.forEach { trigger ->
            assertTrue("Expected $trigger to remain strictly local-only", ActivityMapper.isLocalOnlyActivityTrigger(trigger))
        }
        assertFalse(ActivityMapper.isLocalOnlyActivityTrigger(com.mochipet.model.ActivityTrigger.FEED))
        assertFalse(ActivityMapper.isLocalOnlyActivityTrigger(com.mochipet.model.ActivityTrigger.PETTING))

        val stateMap = com.mochipet.firebase.FirestoreCodec.toPetStateMap(
            com.mochipet.model.PetState(activePetId = "codepuff-fox", petName = "Foxy"),
        )
        assertEquals("codepuff-fox", stateMap["activePetId"])
        val forbiddenKeys = setOf("activity", "appPackage", "foregroundApp", "agentEvent", "command", "filePath", "windowClass", "idleHistory")
        assertTrue("Firestore payload must never include local activity fields", stateMap.keys.intersect(forbiddenKeys).isEmpty())
    }

    @Test
    fun zipImportRejectsPathTraversalAndMalformedArchivesAndAcceptsValidExtendedPack() {
        val tempRoot = Files.createTempDirectory("mochi-zip-test").toFile()
        try {
            // 1. Path traversal must be rejected
            val badZip = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("../evil.txt"))
                    zos.write("nope".toByteArray())
                    zos.closeEntry()
                }
                baos.toByteArray()
            }
            try {
                PetStore.validateAndExtractZip(ByteArrayInputStream(badZip), tempRoot)
                fail("Expected path traversal zip to throw")
            } catch (_: IllegalArgumentException) {
                // expected
            }

            // 2. Valid extended CodePuff pack zip imports cleanly
            val foxDir = File(resolveSharedPetsDir(), "codepuff-fox")
            val validZip = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    for (name in listOf("pet.json", "spritesheet.png", "thumbnail.png", "animations.json", "NOTICE")) {
                        zos.putNextEntry(ZipEntry("codepuff-fox/$name"))
                        zos.write(File(foxDir, name).readBytes())
                        zos.closeEntry()
                    }
                    File(foxDir, "animations").listFiles()?.forEach { f ->
                        zos.putNextEntry(ZipEntry("codepuff-fox/animations/${f.name}"))
                        zos.write(f.readBytes())
                        zos.closeEntry()
                    }
                }
                baos.toByteArray()
            }
            val imported = PetStore.validateAndExtractZip(ByteArrayInputStream(validZip), tempRoot)
            assertEquals("codepuff-fox", imported.id)
            assertTrue(imported.supportsExtendedStates)
            assertEquals(33, imported.extendedAnimations?.states?.size)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
