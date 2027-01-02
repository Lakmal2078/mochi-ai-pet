package com.mochipet

import com.mochipet.ai.LocalPersonality
import com.mochipet.data.PetStore
import com.mochipet.firebase.FirestoreCodec
import com.mochipet.model.ActivityTrigger
import com.mochipet.model.ChatMessage
import com.mochipet.model.EmotionProfile
import com.mochipet.model.PetAction
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetState
import com.mochipet.voice.VoiceInteractionManager
import com.mochipet.overlay.ActivityMapper
import com.mochipet.overlay.AppCategory
import com.mochipet.overlay.OverlayBoundsMath
import com.mochipet.overlay.ReactionCooldownGate
import com.mochipet.overlay.ShakeDetector
import com.mochipet.overlay.SpeechBubbleLayoutMath
import com.mochipet.overlay.TapComboDetector
import com.mochipet.sprite.SpriteSheetMath
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MochiUnitTest {

    @Test
    fun spriteSheetCellBoundsMatchV3Spec() {
        val first = SpriteSheetMath.cellBounds(0, 0)
        assertArrayEquals(intArrayOf(0, 0, 192, 208), first)

        val waveCol2 = SpriteSheetMath.cellBounds(PetAction.WAVE.row, 2)
        assertArrayEquals(intArrayOf(384, 624, 576, 832), waveCol2)
    }

    @Test
    fun lookDirectionMapsAllCardinalAndDiagonalSectors() {
        // East (0 deg) -> row 9, col 0
        assertEquals(Pair(9, 0), SpriteSheetMath.lookCellForDelta(10f, 0f))
        // South-East (45 deg) -> row 9, col 2
        assertEquals(Pair(9, 2), SpriteSheetMath.lookCellForDelta(10f, 10f))
        // South (90 deg) -> row 9, col 4
        assertEquals(Pair(9, 4), SpriteSheetMath.lookCellForDelta(0f, 10f))
        // West (180 deg) -> row 10, col 0
        assertEquals(Pair(10, 0), SpriteSheetMath.lookCellForDelta(-10f, 0f))
        // North (270 deg) -> row 10, col 4
        assertEquals(Pair(10, 4), SpriteSheetMath.lookCellForDelta(0f, -10f))
    }

    @Test
    fun moodMapsToExpectedAction() {
        assertEquals(PetAction.WAVE, SpriteSheetMath.actionForMood("happy"))
        assertEquals(PetAction.READY, SpriteSheetMath.actionForMood("excited"))
        assertEquals(PetAction.RUNNING, SpriteSheetMath.actionForMood("working"))
        assertEquals(PetAction.BLOCKED, SpriteSheetMath.actionForMood("dizzy"))
        assertEquals(PetAction.NEEDS_INPUT, SpriteSheetMath.actionForMood("needs_input"))
        assertEquals(PetAction.JUMP, SpriteSheetMath.actionForMood("playful"))
    }

    @Test
    fun localPersonalityRespondsInSinhalaAndAdaptsToSpecies() {
        val hi = LocalPersonality.reply("ආයුබෝවන් මෝචි", "Mochi")
        assertEquals("happy", hi.mood)
        assertTrue(hi.text.contains("Mochi"))

        val work = LocalPersonality.reply("මම කෝඩ් කරනවා", "Mochi")
        assertEquals("proud", work.mood)

        val dogPack = PetPackManifest(id = "shiba-dog", displayName = "Shiba Dog", shortName = "Shiba", species = "dog")
        val dogHi = LocalPersonality.reply("hello", "Shiba", dogPack)
        assertTrue(dogHi.text.contains("Woof!"))

        val dragonPack = PetPackManifest(id = "pixel-dragon", displayName = "Pixel Dragon", shortName = "Dragon", species = "dragon")
        val dragonHi = LocalPersonality.reply("hi", "Dragon", dragonPack)
        assertTrue(dragonHi.text.contains("Rawr!"))

        val botPack = PetPackManifest(id = "astro-bot", displayName = "Astro Bot", shortName = "Astro", species = "robot")
        val botHi = LocalPersonality.reply("hi", "Astro", botPack)
        assertTrue(botHi.text.contains("Beep-boop!"))
    }

    @Test
    fun overlayBoundsClampingKeepsPetOnScreen() {
        assertEquals(Pair(0, 0), OverlayBoundsMath.clampPosition(-50, -20, 300, 400, 1080, 2400))
        assertEquals(Pair(780, 2000), OverlayBoundsMath.clampPosition(999, 2500, 300, 400, 1080, 2400))
        assertEquals(Pair(200, 500), OverlayBoundsMath.clampPosition(200, 500, 300, 400, 1080, 2400))
    }

    @Test
    fun appPackageClassifierCategorizesUserActivities() {
        assertEquals(AppCategory.CODING, ActivityMapper.classifyPackage("com.termux"))
        assertEquals(AppCategory.CODING, ActivityMapper.classifyPackage("com.github.android"))
        assertEquals(AppCategory.MEDIA, ActivityMapper.classifyPackage("com.google.android.youtube"))
        assertEquals(AppCategory.MEDIA, ActivityMapper.classifyPackage("com.spotify.music"))
        assertEquals(AppCategory.MESSAGING, ActivityMapper.classifyPackage("com.whatsapp"))
        assertEquals(AppCategory.MESSAGING, ActivityMapper.classifyPackage("org.telegram.messenger"))
        assertEquals(AppCategory.GAMING, ActivityMapper.classifyPackage("com.mojang.minecraftpe"))
        assertEquals(AppCategory.GAMING, ActivityMapper.classifyPackage("com.example.custom", isGameCategory = true))
        assertEquals(AppCategory.OTHER, ActivityMapper.classifyPackage("com.mochipet"))
        assertEquals(AppCategory.OTHER, ActivityMapper.classifyPackage("com.android.systemui"))
    }

    @Test
    fun activityMapperMapsTriggersToAnimationsAndStats() {
        val pack = PetPackManifest(id = "cyber-fox", displayName = "Cyber Fox", shortName = "CyberFox", species = "fox")
        val charging = ActivityMapper.reactionFor(ActivityTrigger.CHARGING, pack)
        assertEquals(PetAction.READY, charging.action)
        assertTrue(charging.energyDelta > 0)

        val dizzy = ActivityMapper.reactionFor(ActivityTrigger.SHAKE_DIZZY, pack)
        assertEquals(PetAction.BLOCKED, dizzy.action)
        assertEquals("dizzy", dizzy.mood)

        val coding = ActivityMapper.reactionFor(ActivityTrigger.APP_CODING, pack)
        assertEquals(PetAction.RUNNING, coding.action)

        val morning = ActivityMapper.reactionFor(ActivityTrigger.SCREEN_UNLOCK, pack, hourOfDay = 8)
        assertEquals(PetAction.WAVE, morning.action)
        assertTrue(morning.bubble.contains("Good morning!"))

        val feed = ActivityMapper.reactionFor(ActivityTrigger.FEED, pack)
        assertTrue(feed.energyDelta > 0 && feed.affectionDelta > 0)
    }

    @Test
    fun shakeDetectorAndTapComboAndCooldownWorkAccurately() {
        val shake = ShakeDetector(minStepPx = 10f, windowMs = 600L, reversalsThreshold = 3)
        // Smooth one-direction drag does not trigger dizzy
        assertFalse(shake.recordDelta(20f, 100L))
        assertFalse(shake.recordDelta(25f, 150L))
        assertFalse(shake.recordDelta(18f, 200L))
        // Rapid reversals trigger dizzy on 3rd reversal
        assertFalse(shake.recordDelta(-22f, 250L))
        assertFalse(shake.recordDelta(24f, 320L))
        assertTrue(shake.recordDelta(-26f, 400L))

        val combo = TapComboDetector(windowMs = 1500L, comboThreshold = 3)
        assertFalse(combo.recordTap(1000L))
        assertFalse(combo.recordTap(1300L))
        assertTrue(combo.recordTap(1600L))

        val gate = ReactionCooldownGate()
        assertTrue(gate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 10_000L, 1_000L))
        assertFalse(gate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 10_000L, 5_000L))
        assertTrue(gate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 10_000L, 12_000L))
    }

    @Test
    fun allSeventeenSharedPetManifestsParseCleanly() {
        val sharedPetsDir = listOf(File("../../shared/pets"), File("../shared/pets")).firstOrNull { it.exists() }
            ?: return
        val expectedIds = setOf(
            "mochi-cat",
            "shiba-dog",
            "cyber-fox",
            "pixel-dragon",
            "astro-bot",
            "byte-ghost",
            "shadow-cat",
            "android-bugdroid",
            "flutter-dash",
            "codepuff-classic",
            "codepuff-alpha",
            "codepuff-fox",
            "codepuff-bot",
            "codepuff-slime",
            "codepuff-mage",
            "codepuff-penny",
            "codepuff-orange",
        )
        val parsed = mutableSetOf<String>()
        sharedPetsDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val manifestFile = File(dir, "pet.json")
            val sheetFile = File(dir, "spritesheet.png")
            assertTrue("Missing pet.json in ${dir.name}", manifestFile.exists())
            assertTrue("Missing spritesheet.png in ${dir.name}", sheetFile.exists())
            val m = PetStore.parseManifest(JSONObject(manifestFile.readText()), dir.name, isBuiltIn = true)
            assertTrue(m.displayName.isNotBlank())
            assertTrue(m.shortName.isNotBlank())
            assertTrue(m.personality.tap.isNotEmpty())
            assertTrue(m.personality.coding.isNotEmpty())
            val allBubbleLines = listOf(
                m.personality.tap,
                m.personality.pet,
                m.personality.drag,
                m.personality.dizzy,
                m.personality.charging,
                m.personality.unplugged,
                m.personality.lowBattery,
                m.personality.unlock,
                m.personality.music,
                m.personality.coding,
                m.personality.gaming,
                m.personality.chatting,
                m.personality.offline,
                m.personality.online,
                m.personality.feed,
                m.personality.sleep,
            ).flatten()
            allBubbleLines.forEach { line ->
                assertFalse(
                    "Speech bubble in ${dir.name} must be strictly English, found: $line",
                    line.any { ch -> ch in '\u0D80'..'\u0DFF' },
                )
            }
            parsed.add(m.id)
        }
        assertEquals(expectedIds, parsed)
    }

    @Test
    fun allSeventeenPetsHaveDistinctVoicesActionsAndMessages() {
        val sharedPetsDir = listOf(File("../../shared/pets"), File("../shared/pets")).firstOrNull { it.exists() }
            ?: return

        val packs = sharedPetsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "pet.json").exists() }
            ?.map { dir ->
                PetStore.parseManifest(JSONObject(File(dir, "pet.json").readText()), dir.name, isBuiltIn = true)
            }
            .orEmpty()
        assertEquals(17, packs.size)

        // 1. Every pet has a distinct voice (pitch, speechRate) and styleLabel
        assertEquals(17, packs.map { Pair(it.voice.pitch, it.voice.speechRate) }.toSet().size)
        assertEquals(17, packs.map { it.voice.styleLabel }.toSet().size)

        // 2. Every pet has a distinct signature special action & bubble
        assertEquals(17, packs.map { it.specialAction.label }.toSet().size)
        val specialBubbles = packs.map { ActivityMapper.reactionFor(ActivityTrigger.SPECIAL, it, seed = 0).bubble }
        assertEquals(17, specialBubbles.toSet().size)

        // 3. Every pet has distinct intro, thinking, longPress, morning, napping, hungry, attention, and offline greeting messages
        assertEquals(17, packs.map { it.personality.intro }.toSet().size)
        assertEquals(17, packs.map { it.personality.thinking }.toSet().size)
        assertEquals(17, packs.map { it.personality.longPress }.toSet().size)
        assertEquals(17, packs.map { it.personality.morning }.toSet().size)
        assertEquals(17, packs.map { it.personality.napping.first() }.toSet().size)
        assertEquals(17, packs.map { it.personality.hungry.first() }.toSet().size)
        assertEquals(17, packs.map { it.personality.attention.first() }.toSet().size)
        assertEquals(17, packs.map { LocalPersonality.reply("hello", it.shortName, it).text }.toSet().size)

        // 4. Multiple distinct action choreographies across pets
        val actionSignatures = packs.map {
            listOf(it.actions.tap, it.actions.pet, it.actions.feed, it.actions.play, it.actions.work, it.specialAction.action)
        }.toSet()
        assertTrue("Expected diverse action choreographies across pets, found ${actionSignatures.size}", actionSignatures.size >= 6)

        // 5. All English personality/special lines remain strictly English (no Sinhala codepoints)
        packs.forEach { p ->
            val lines = listOf(
                p.personality.intro,
                p.personality.thinking,
                p.personality.longPress,
                p.personality.morning,
                p.personality.afternoon,
                p.personality.evening,
                p.personality.lateNight,
            ) + p.personality.napping + p.personality.hungry + p.personality.sulking +
                p.personality.attention + p.personality.celebrating + p.personality.curious +
                p.specialAction.lines + p.personality.offlineReplies.values
            lines.forEach { line ->
                assertFalse("Found Sinhala in ${p.id}: $line", line.any { it in '\u0D80'..'\u0DFF' })
            }
        }
    }

    @Test
    fun allActivityTriggersAndLocalRepliesAreStrictlyEnglish() {
        val defaultPack = PetPackManifest(id = "mochi-cat", displayName = "Mochi Cat", shortName = "Mochi", species = "cat")
        ActivityTrigger.entries.forEach { trigger ->
            for (hour in listOf(8, 14, 19, 23)) {
                val bubble = ActivityMapper.reactionFor(trigger, defaultPack, seed = 0, hourOfDay = hour).bubble
                assertFalse("Bubble for $trigger contained Sinhala: $bubble", bubble.any { it in '\u0D80'..'\u0DFF' })
            }
        }
        listOf("hello", "sleep", "code", "music", "game", "food", "name", "love", "random").forEach { prompt ->
            val reply = LocalPersonality.reply(prompt, "Mochi", defaultPack).text
            assertFalse("Local reply for '$prompt' contained Sinhala: $reply", reply.any { it in '\u0D80'..'\u0DFF' })
        }
    }

    @Test
    fun speechBubbleLayoutDynamicallyExpandsAndPreservesPetAnchor() {
        val longMsg = "Hello there! This is a much longer speech bubble message that previously would have been cut off after forty-four characters."
        val sanitized = SpeechBubbleLayoutMath.sanitizeBubbleText(longMsg)
        assertEquals(longMsg, sanitized)
        assertTrue(SpeechBubbleLayoutMath.durationTicksForText(longMsg, 20) > SpeechBubbleLayoutMath.durationTicksForText("Hi!", 20))

        val veryLong = "a".repeat(300)
        val trimmed = SpeechBubbleLayoutMath.sanitizeBubbleText(veryLong)
        assertEquals(SpeechBubbleLayoutMath.DEFAULT_MAX_CHARS, trimmed.length)
        assertTrue(trimmed.endsWith("…"))

        // Collapsed state (no bubble) matches petSizePx x petSizePx
        val collapsed = SpeechBubbleLayoutMath.computeGeometry(
            petSizePx = 300,
            currentX = 200,
            currentY = 600,
            currentWidth = 300,
            currentHeight = 300,
            screenWidth = 1080,
            screenHeight = 2400,
            measuredTextWidth = 0,
            measuredTextHeight = 0,
            horizontalPadPx = 48,
            verticalPadPx = 32,
            minBubbleWidthPx = 260,
            maxBubbleWidthPx = 680,
            minBubbleHeightPx = 80,
            tailHeightPx = 18,
            bubbleGapPx = 10,
            outerMarginPx = 12,
        )
        assertEquals(300, collapsed.windowWidth)
        assertEquals(300, collapsed.windowHeight)
        assertEquals(200, collapsed.windowX)
        assertEquals(600, collapsed.windowY)

        // Expanded multi-line bubble grows wider and taller while keeping pet's bottom-center anchored
        val expanded = SpeechBubbleLayoutMath.computeGeometry(
            petSizePx = 300,
            currentX = collapsed.windowX,
            currentY = collapsed.windowY,
            currentWidth = collapsed.windowWidth,
            currentHeight = collapsed.windowHeight,
            screenWidth = 1080,
            screenHeight = 2400,
            measuredTextWidth = 520,
            measuredTextHeight = 140,
            horizontalPadPx = 48,
            verticalPadPx = 32,
            minBubbleWidthPx = 260,
            maxBubbleWidthPx = 680,
            minBubbleHeightPx = 80,
            tailHeightPx = 18,
            bubbleGapPx = 10,
            outerMarginPx = 12,
        )
        assertEquals(568, expanded.bubbleWidth)
        assertEquals(172, expanded.bubbleHeight)
        assertTrue(expanded.windowWidth > 300)
        assertTrue(expanded.windowHeight > 300)
        // Bottom-center stays anchored at (200 + 150 = 350, 600 + 300 = 900)
        assertEquals(350, expanded.windowX + expanded.windowWidth / 2)
        assertEquals(900, expanded.windowY + expanded.windowHeight)

        // Near top-left screen edge: clamps safely inside [0, screenWidth] x [0, screenHeight]
        val clamped = SpeechBubbleLayoutMath.computeGeometry(
            petSizePx = 300,
            currentX = 0,
            currentY = 20,
            currentWidth = 300,
            currentHeight = 300,
            screenWidth = 1080,
            screenHeight = 2400,
            measuredTextWidth = 520,
            measuredTextHeight = 160,
            horizontalPadPx = 48,
            verticalPadPx = 32,
            minBubbleWidthPx = 260,
            maxBubbleWidthPx = 680,
            minBubbleHeightPx = 80,
            tailHeightPx = 18,
            bubbleGapPx = 10,
            outerMarginPx = 12,
        )
        assertTrue(clamped.windowX >= 0)
        assertTrue(clamped.windowY >= 0)
        assertTrue(clamped.windowX + clamped.windowWidth <= 1080)
        assertTrue(clamped.windowY + clamped.windowHeight <= 2400)
    }

    @Test
    fun firestoreCodecMatchesSecurityRulesSchemaAndBounds() {
        val rawState = PetState(
            activePetId = "Mochi-Cat!!",
            petName = "  Mochi  ",
            mood = "unknown-mood",
            energy = 150,
            affection = -10,
            scale = 5.0f,
            updatedAt = 0L,
            emotions = EmotionProfile(
                happiness = 120,
                affection = -10,
                energy = 150,
                hunger = 85,
                calmness = 75,
                curiosity = 88,
                primaryEmotion = PetEmotion.LOVE,
                lastInteractionAt = 12345L,
            ),
            xp = 420,
            level = 3,
            growthStage = PetGrowthStage.PLAYFUL,
            streakDays = 5,
            lastCheckInDate = "2026-12-31",
            unlockedBadges = listOf("first_chat", "streak_3"),
        )
        val stateMap = FirestoreCodec.toPetStateMap(rawState)
        assertEquals("mochi-cat", stateMap["activePetId"])
        assertEquals("Mochi", stateMap["petName"])
        assertEquals("idle", stateMap["mood"])
        assertEquals(100, stateMap["energy"])
        assertEquals(0, stateMap["affection"])
        assertEquals(100, stateMap["happiness"])
        assertEquals("love", stateMap["primaryEmotion"])
        assertEquals(420, stateMap["xp"])
        assertEquals(3, stateMap["level"])
        assertEquals("playful", stateMap["growthStage"])
        assertEquals(5, stateMap["streakDays"])
        assertEquals(3.0, stateMap["scale"] as Double, 0.0001)
        assertTrue((stateMap["updatedAt"] as Long) > 0L)

        val roundTripState = FirestoreCodec.fromPetStateMap(stateMap)
        assertEquals("mochi-cat", roundTripState.activePetId)
        assertEquals("idle", roundTripState.mood)
        assertEquals(100, roundTripState.energy)
        assertEquals(PetEmotion.LOVE, roundTripState.emotions.primaryEmotion)
        assertEquals(PetGrowthStage.PLAYFUL, roundTripState.growthStage)
        assertEquals(listOf("first_chat", "streak_3"), roundTripState.unlockedBadges)

        val msg = ChatMessage(
            id = "msg-1",
            role = "user",
            content = "Hello Mochi!",
            moodTag = "happy",
            deviceId = "android-test",
            createdAt = 123456789L,
        )
        val msgMap = FirestoreCodec.toChatMessageMap(msg)
        assertEquals(setOf("id", "role", "content", "moodTag", "deviceId", "createdAt"), msgMap.keys)
        val parsedMsg = FirestoreCodec.fromChatMessageMap("msg-1", msgMap)
        assertEquals(msg, parsedMsg)

        val mem = PetMemory(id = "mem-1", fact = "Loves matcha", category = "preference", updatedAt = 999L, importance = 4, source = "ai")
        val memMap = FirestoreCodec.toPetMemoryMap(mem)
        assertEquals(setOf("id", "fact", "category", "updatedAt", "importance", "source"), memMap.keys)
        assertEquals(mem, FirestoreCodec.fromPetMemoryMap("mem-1", memMap))

        assertTrue(FirestoreCodec.validateEmailPassword("", "123456") != null)
        assertTrue(FirestoreCodec.validateEmailPassword("not-an-email", "123456") != null)
        assertTrue(FirestoreCodec.validateEmailPassword("user@example.com", "123") != null)
        assertEquals(null, FirestoreCodec.validateEmailPassword("user@example.com", "secure123"))

        assertEquals("Hello there!", VoiceInteractionManager.sanitizeForSpeech("Hello there! 🐾✨ ฅ^•ﻌ•^ฅ"))
    }
}
