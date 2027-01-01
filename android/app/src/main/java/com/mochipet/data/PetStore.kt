package com.mochipet.data

import android.content.Context
import android.net.Uri
import com.mochipet.model.AiMode
import com.mochipet.model.AppSettings
import com.mochipet.model.ChatMessage
import com.mochipet.model.EmotionProfile
import com.mochipet.model.PetActionChoreography
import com.mochipet.model.PetCareLabels
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetPersonalityProfile
import com.mochipet.model.PetSpecialAction
import com.mochipet.model.PetState
import com.mochipet.model.PetVoiceProfile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

class PetStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("mochi_ai_pet_store", Context.MODE_PRIVATE)

    fun getDeviceId(): String {
        val existing = prefs.getString("device_id", null)
        if (existing != null) return existing
        val created = "android-${UUID.randomUUID().toString().take(8)}"
        prefs.edit().putString("device_id", created).apply()
        return created
    }

    fun loadSettings(): AppSettings {
        val legacyPlain = prefs.getString("sync_token", null)
        val encrypted = prefs.getString("sync_token_enc", null)
        val resolvedToken = when {
            !encrypted.isNullOrBlank() -> SecureTokenStorage.decrypt(encrypted)
            !legacyPlain.isNullOrBlank() -> {
                val enc = SecureTokenStorage.encrypt(legacyPlain)
                if (enc.isNotBlank()) {
                    prefs.edit().putString("sync_token_enc", enc).remove("sync_token").apply()
                }
                legacyPlain
            }
            else -> ""
        }
        return AppSettings(
            syncServerUrl = prefs.getString("sync_server_url", "") ?: "",
            syncToken = resolvedToken,
            ollamaUrl = prefs.getString("ollama_url", "http://127.0.0.1:11434/api/chat") ?: "",
            ollamaModel = prefs.getString("ollama_model", "qwen2.5:3b") ?: "qwen2.5:3b",
            aiMode = runCatching { AiMode.valueOf(prefs.getString("ai_mode", "HYBRID") ?: "HYBRID") }
                .getOrDefault(AiMode.HYBRID),
            overlayScale = prefs.getFloat("overlay_scale", 1.0f),
            autoWalk = prefs.getBoolean("auto_walk", true),
            showBubbles = prefs.getBoolean("show_bubbles", true),
            deviceEventReactions = prefs.getBoolean("device_event_reactions", true),
            appAwareReactions = prefs.getBoolean("app_aware_reactions", false),
            voiceRepliesEnabled = prefs.getBoolean("voice_replies_enabled", false),
            voiceAutoSpeakOverlay = prefs.getBoolean("voice_auto_speak_overlay", false),
            voiceLocale = prefs.getString("voice_locale", "en-US") ?: "en-US",
        )
    }

    fun saveSettings(settings: AppSettings) {
        val trimmedToken = settings.syncToken.trim()
        val encryptedToken = if (trimmedToken.isNotEmpty()) SecureTokenStorage.encrypt(trimmedToken) else ""
        prefs.edit()
            .putString("sync_server_url", settings.syncServerUrl.trim())
            .putString("sync_token_enc", encryptedToken)
            .remove("sync_token")
            .putString("ollama_url", settings.ollamaUrl.trim())
            .putString("ollama_model", settings.ollamaModel.trim())
            .putString("ai_mode", settings.aiMode.name)
            .putFloat("overlay_scale", settings.overlayScale.coerceIn(0.6f, 2.0f))
            .putBoolean("auto_walk", settings.autoWalk)
            .putBoolean("show_bubbles", settings.showBubbles)
            .putBoolean("device_event_reactions", settings.deviceEventReactions)
            .putBoolean("app_aware_reactions", settings.appAwareReactions)
            .putBoolean("voice_replies_enabled", settings.voiceRepliesEnabled)
            .putBoolean("voice_auto_speak_overlay", settings.voiceAutoSpeakOverlay)
            .putString("voice_locale", settings.voiceLocale.ifBlank { "en-US" })
            .apply()
    }

    fun loadState(): PetState {
        val energy = prefs.getInt("energy", 92).coerceIn(0, 100)
        val affection = prefs.getInt("affection", 55).coerceIn(0, 100)
        val mood = prefs.getString("mood", "happy") ?: "happy"
        val updatedAt = prefs.getLong("state_updated_at", System.currentTimeMillis())
        val level = prefs.getInt("pet_level", 1).coerceIn(1, 50)
        val stage = PetGrowthStage.fromKey(prefs.getString("pet_growth_stage", null), level)
        val primaryEmotion = PetEmotion.fromKey(prefs.getString("emotion_primary", mood))
        val emotions = EmotionProfile(
            happiness = prefs.getInt("emotion_happiness", 78).coerceIn(0, 100),
            affection = affection,
            energy = energy,
            hunger = prefs.getInt("emotion_hunger", 82).coerceIn(0, 100),
            calmness = prefs.getInt("emotion_calmness", 85).coerceIn(0, 100),
            curiosity = prefs.getInt("emotion_curiosity", 72).coerceIn(0, 100),
            primaryEmotion = primaryEmotion,
            lastInteractionAt = prefs.getLong("emotion_last_interaction_at", updatedAt),
        )
        val badgesJson = prefs.getString("unlocked_badges_json", "[]") ?: "[]"
        val badges = buildList {
            val arr = runCatching { JSONArray(badgesJson) }.getOrDefault(JSONArray())
            for (i in 0 until arr.length()) {
                val b = arr.optString(i).trim()
                if (b.isNotEmpty()) add(b)
            }
        }
        return PetState(
            activePetId = prefs.getString("active_pet_id", "mochi-cat") ?: "mochi-cat",
            petName = prefs.getString("pet_name", "Mochi") ?: "Mochi",
            mood = mood,
            energy = energy,
            affection = affection,
            scale = prefs.getFloat("overlay_scale", 1.0f),
            updatedAt = updatedAt,
            emotions = emotions,
            xp = prefs.getInt("pet_xp", 0).coerceAtLeast(0),
            level = level,
            growthStage = stage,
            streakDays = prefs.getInt("pet_streak_days", 1).coerceAtLeast(1),
            lastCheckInDate = prefs.getString("pet_last_checkin_date", "") ?: "",
            unlockedBadges = badges,
        )
    }

    fun saveState(state: PetState) {
        val badgesArr = JSONArray().apply {
            state.unlockedBadges.distinct().take(32).forEach { put(it) }
        }
        val syncedEnergy = state.emotions.energy.coerceIn(0, 100)
        val syncedAffection = state.emotions.affection.coerceIn(0, 100)
        prefs.edit()
            .putString("active_pet_id", state.activePetId)
            .putString("pet_name", state.petName)
            .putString("mood", state.mood)
            .putInt("energy", syncedEnergy)
            .putInt("affection", syncedAffection)
            .putLong("state_updated_at", state.updatedAt)
            .putInt("emotion_happiness", state.emotions.happiness.coerceIn(0, 100))
            .putInt("emotion_hunger", state.emotions.hunger.coerceIn(0, 100))
            .putInt("emotion_calmness", state.emotions.calmness.coerceIn(0, 100))
            .putInt("emotion_curiosity", state.emotions.curiosity.coerceIn(0, 100))
            .putString("emotion_primary", state.emotions.primaryEmotion.wireKey)
            .putLong("emotion_last_interaction_at", state.emotions.lastInteractionAt)
            .putInt("pet_xp", state.xp.coerceAtLeast(0))
            .putInt("pet_level", state.level.coerceIn(1, 50))
            .putString("pet_growth_stage", state.growthStage.wireKey)
            .putInt("pet_streak_days", state.streakDays.coerceAtLeast(1))
            .putString("pet_last_checkin_date", state.lastCheckInDate)
            .putString("unlocked_badges_json", badgesArr.toString())
            .apply()
    }

    fun loadMessages(): List<ChatMessage> {
        val raw = prefs.getString("chat_messages_json", "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val list = mutableListOf<ChatMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                ChatMessage(
                    id = o.getString("id"),
                    role = o.getString("role"),
                    content = o.getString("content"),
                    moodTag = o.optString("moodTag").ifBlank { null },
                    deviceId = o.optString("deviceId", "android"),
                    createdAt = o.optLong("createdAt", 0L),
                ),
            )
        }
        return list.sortedBy { it.createdAt }
    }

    fun saveMessages(messages: List<ChatMessage>) {
        val trimmed = messages.distinctBy { it.id }.sortedBy { it.createdAt }.takeLast(150)
        val arr = JSONArray()
        for (m in trimmed) {
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("role", m.role)
                    put("content", m.content)
                    put("moodTag", m.moodTag ?: "")
                    put("deviceId", m.deviceId)
                    put("createdAt", m.createdAt)
                },
            )
        }
        prefs.edit().putString("chat_messages_json", arr.toString()).apply()
    }

    fun loadMemories(): List<PetMemory> {
        val raw = prefs.getString("pet_memories_json", "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val list = mutableListOf<PetMemory>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                PetMemory(
                    id = o.getString("id"),
                    fact = o.getString("fact"),
                    category = o.optString("category", "general"),
                    updatedAt = o.optLong("updatedAt", 0L),
                    importance = o.optInt("importance", 3).coerceIn(1, 5),
                    source = o.optString("source", "user").ifBlank { "user" },
                ),
            )
        }
        return list
    }

    fun saveMemories(memories: List<PetMemory>) {
        val arr = JSONArray()
        for (m in memories.distinctBy { it.id }.take(50)) {
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("fact", m.fact)
                    put("category", m.category)
                    put("updatedAt", m.updatedAt)
                    put("importance", m.importance.coerceIn(1, 5))
                    put("source", m.source)
                },
            )
        }
        prefs.edit().putString("pet_memories_json", arr.toString()).apply()
    }

    fun listPetPacks(): List<PetPackManifest> {
        val builtIns = mutableListOf<PetPackManifest>()
        // 1. Dynamically discover all built-in pet packs bundled under assets/pets/
        val assetDirs = runCatching { context.assets.list("pets")?.toList().orEmpty() }.getOrDefault(emptyList())
        for (dirName in assetDirs.sorted()) {
            runCatching {
                val txt = context.assets.open("pets/$dirName/pet.json").bufferedReader().use { it.readText() }
                builtIns.add(parseManifest(JSONObject(txt), fallbackId = dirName, isBuiltIn = true))
            }
        }
        // Keep mochi-cat first as flagship companion, rest sorted by displayName
        val sortedBuiltIns = builtIns.sortedWith(
            compareBy<PetPackManifest> { if (it.id == "mochi-cat") 0 else 1 }
                .thenBy { it.displayName.lowercase() },
        )

        val result = sortedBuiltIns.toMutableList()

        // 2. Imported custom pet packs in filesDir/pets/
        val petsDir = File(context.filesDir, "pets")
        petsDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { dir ->
            val manifestFile = File(dir, "pet.json")
            if (manifestFile.exists()) {
                runCatching {
                    val manifest = parseManifest(
                        JSONObject(manifestFile.readText()),
                        fallbackId = dir.name,
                        isBuiltIn = false,
                    )
                    if (result.none { it.id == manifest.id }) {
                        result.add(manifest)
                    }
                }
            }
        }
        return result
    }

    fun getPetPack(petId: String): PetPackManifest {
        val packs = listPetPacks()
        return packs.firstOrNull { it.id == petId }
            ?: packs.firstOrNull()
            ?: PetPackManifest(id = "mochi-cat", displayName = "Mochi Cat", shortName = "Mochi", species = "cat")
    }

    fun importPetZip(uri: Uri): Result<PetPackManifest> = runCatching {
        val tempDir = File(context.cacheDir, "pet-import-${System.currentTimeMillis()}").apply { mkdirs() }
        val canonicalRoot = tempDir.canonicalPath
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val fileName = File(entry.name).name
                        if (fileName == "pet.json" || fileName == "spritesheet.png") {
                            val outFile = File(tempDir, fileName)
                            require(outFile.canonicalPath.startsWith(canonicalRoot)) { "Unsafe zip entry" }
                            outFile.outputStream().use { zis.copyTo(it) }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } ?: error("Cannot open selected zip file")

        val manifestFile = File(tempDir, "pet.json")
        val sheetFile = File(tempDir, "spritesheet.png")
        require(manifestFile.exists() && sheetFile.exists()) {
            "Zip must contain both pet.json and spritesheet.png"
        }

        val j = JSONObject(manifestFile.readText())
        val petId = j.optString("id").replace(Regex("[^a-z0-9_-]"), "").ifBlank { "custom-pet" }
        val destDir = File(context.filesDir, "pets/$petId").apply { mkdirs() }
        manifestFile.copyTo(File(destDir, "pet.json"), overwrite = true)
        sheetFile.copyTo(File(destDir, "spritesheet.png"), overwrite = true)
        tempDir.deleteRecursively()

        parseManifest(j, fallbackId = petId, isBuiltIn = false)
    }

    companion object {
        internal fun parseManifest(j: JSONObject, fallbackId: String, isBuiltIn: Boolean): PetPackManifest {
            val id = j.optString("id").ifBlank { fallbackId }
            val displayName = j.optString("displayName").ifBlank { id }
            val shortName = j.optString("shortName").ifBlank {
                displayName.substringBefore(" (").trim().ifBlank { id }
            }
            val species = j.optString("species").ifBlank { "companion" }
            val description = j.optString("description", "")
            val themeColor = j.optString("themeColor").ifBlank { "#F2B8C1" }
            val walkSpeed = j.optInt("walkSpeed", 4).coerceIn(2, 9)
            val spriteVersion = j.optInt("spriteVersionNumber", 3)
            val sheetPath = j.optString("spritesheetPath").ifBlank { "spritesheet.png" }
            val voice = parseVoice(j.optJSONObject("voice"))
            val specialAction = parseSpecialAction(j.optJSONObject("specialAction"))
            val careLabels = parseCareLabels(j.optJSONObject("careLabels"))
            val actions = parseActionChoreography(j.optJSONObject("actions"))
            val personality = parsePersonality(j.optJSONObject("personality"))
            return PetPackManifest(
                id = id,
                displayName = displayName,
                shortName = shortName,
                species = species,
                description = description,
                themeColor = themeColor,
                walkSpeed = walkSpeed,
                spriteVersionNumber = spriteVersion,
                spritesheetPath = sheetPath,
                isBuiltIn = isBuiltIn,
                voice = voice,
                specialAction = specialAction,
                careLabels = careLabels,
                actions = actions,
                personality = personality,
            )
        }

        private fun parseVoice(obj: JSONObject?): PetVoiceProfile {
            if (obj == null) return PetVoiceProfile()
            return PetVoiceProfile(
                pitch = obj.optDouble("pitch", 1.15).toFloat().coerceIn(0.6f, 1.8f),
                speechRate = obj.optDouble("speechRate", 1.02).toFloat().coerceIn(0.65f, 1.6f),
                styleLabel = obj.optString("styleLabel").ifBlank { "Warm & Playful" },
                preferDeepVoice = obj.optBoolean("preferDeepVoice", false),
            )
        }

        private fun parseSpecialAction(obj: JSONObject?): PetSpecialAction {
            if (obj == null) return PetSpecialAction()
            val d = PetSpecialAction()
            return PetSpecialAction(
                label = obj.optString("label").ifBlank { d.label },
                emoji = obj.optString("emoji").ifBlank { d.emoji },
                action = obj.optString("action").ifBlank { d.action },
                mood = obj.optString("mood").ifBlank { d.mood },
                energyDelta = obj.optInt("energyDelta", d.energyDelta),
                affectionDelta = obj.optInt("affectionDelta", d.affectionDelta),
                happinessDelta = obj.optInt("happinessDelta", d.happinessDelta),
                lines = jsonStringList(obj, "lines", d.lines),
            )
        }

        private fun parseCareLabels(obj: JSONObject?): PetCareLabels {
            if (obj == null) return PetCareLabels()
            val d = PetCareLabels()
            return PetCareLabels(
                feed = obj.optString("feed").ifBlank { d.feed },
                play = obj.optString("play").ifBlank { d.play },
                work = obj.optString("work").ifBlank { d.work },
                party = obj.optString("party").ifBlank { d.party },
                sleep = obj.optString("sleep").ifBlank { d.sleep },
            )
        }

        private fun parseActionChoreography(obj: JSONObject?): PetActionChoreography {
            if (obj == null) return PetActionChoreography()
            val d = PetActionChoreography()
            return PetActionChoreography(
                tap = obj.optString("tap").ifBlank { d.tap },
                pet = obj.optString("pet").ifBlank { d.pet },
                feed = obj.optString("feed").ifBlank { d.feed },
                play = obj.optString("play").ifBlank { d.play },
                work = obj.optString("work").ifBlank { d.work },
                celebrate = obj.optString("celebrate").ifBlank { d.celebrate },
                sleep = obj.optString("sleep").ifBlank { d.sleep },
            )
        }

        private fun parsePersonality(obj: JSONObject?): PetPersonalityProfile {
            if (obj == null) return PetPersonalityProfile.DEFAULT
            val d = PetPersonalityProfile.DEFAULT
            val offlineMap = mutableMapOf<String, String>()
            obj.optJSONObject("offlineReplies")?.let { repliesObj ->
                val keys = repliesObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = repliesObj.optString(k).trim()
                    if (v.isNotEmpty()) offlineMap[k] = v
                }
            }
            return PetPersonalityProfile(
                role = obj.optString("role").ifBlank { d.role },
                speechStyle = obj.optString("speechStyle").ifBlank { d.speechStyle },
                intro = obj.optString("intro").ifBlank { d.intro },
                thinking = obj.optString("thinking").ifBlank { d.thinking },
                longPress = obj.optString("longPress").ifBlank { d.longPress },
                morning = obj.optString("morning").ifBlank { d.morning },
                afternoon = obj.optString("afternoon").ifBlank { d.afternoon },
                evening = obj.optString("evening").ifBlank { d.evening },
                lateNight = obj.optString("lateNight").ifBlank { d.lateNight },
                napping = jsonStringList(obj, "napping", d.napping),
                hungry = jsonStringList(obj, "hungry", d.hungry),
                sulking = jsonStringList(obj, "sulking", d.sulking),
                attention = jsonStringList(obj, "attention", d.attention),
                celebrating = jsonStringList(obj, "celebrating", d.celebrating),
                curious = jsonStringList(obj, "curious", d.curious),
                offlineReplies = offlineMap,
                tap = jsonStringList(obj, "tap", d.tap),
                pet = jsonStringList(obj, "pet", d.pet),
                drag = jsonStringList(obj, "drag", d.drag),
                dizzy = jsonStringList(obj, "dizzy", d.dizzy),
                charging = jsonStringList(obj, "charging", d.charging),
                unplugged = jsonStringList(obj, "unplugged", d.unplugged),
                lowBattery = jsonStringList(obj, "lowBattery", d.lowBattery),
                unlock = jsonStringList(obj, "unlock", d.unlock),
                music = jsonStringList(obj, "music", d.music),
                coding = jsonStringList(obj, "coding", d.coding),
                gaming = jsonStringList(obj, "gaming", d.gaming),
                chatting = jsonStringList(obj, "chatting", d.chatting),
                offline = jsonStringList(obj, "offline", d.offline),
                online = jsonStringList(obj, "online", d.online),
                feed = jsonStringList(obj, "feed", d.feed),
                sleep = jsonStringList(obj, "sleep", d.sleep),
            )
        }

        private fun jsonStringList(obj: JSONObject, key: String, fallback: List<String>): List<String> {
            val arr = obj.optJSONArray(key) ?: return fallback
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) out.add(item)
            }
            return if (out.isEmpty()) fallback else out
        }
    }
}
