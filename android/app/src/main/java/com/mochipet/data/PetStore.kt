package com.mochipet.data

import android.content.Context
import android.net.Uri
import com.mochipet.model.AiMode
import com.mochipet.model.AnimationMode
import com.mochipet.model.AppSettings
import com.mochipet.model.ChatMessage
import com.mochipet.model.EmotionProfile
import com.mochipet.model.ExtendedAnimationsManifest
import com.mochipet.model.ExtendedFrameSpec
import com.mochipet.model.ExtendedStateManifest
import com.mochipet.model.PetActionChoreography
import com.mochipet.model.PetAttribution
import com.mochipet.model.PetCareLabels
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetPersonalityProfile
import com.mochipet.model.PetSpecialAction
import com.mochipet.model.PetState
import com.mochipet.model.PetVoiceProfile
import com.mochipet.sprite.SpriteSheetMath
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        val bored = prefs.getInt("idle_bored_minutes", 5).coerceIn(1, 120)
        val coffee = prefs.getInt("idle_coffee_minutes", 10).coerceIn(bored + 1, 180)
        val sleeping = prefs.getInt("idle_sleeping_minutes", 15).coerceIn(coffee + 1, 240)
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
            aiAgentReactions = prefs.getBoolean("ai_agent_reactions", true),
            breakReminderEnabled = prefs.getBoolean("break_reminder_enabled", false),
            breakReminderMinutes = prefs.getInt("break_reminder_minutes", 60).coerceIn(10, 240),
            animationMode = AnimationMode.fromKey(prefs.getString("animation_mode", "full")),
            idleBoredMinutes = bored,
            idleCoffeeMinutes = coffee,
            idleSleepingMinutes = sleeping,
            privacyLocalOnlyActivity = true,
            voiceRepliesEnabled = prefs.getBoolean("voice_replies_enabled", false),
            voiceAutoSpeakOverlay = prefs.getBoolean("voice_auto_speak_overlay", false),
            voiceLocale = prefs.getString("voice_locale", "en-US") ?: "en-US",
        )
    }

    fun saveSettings(settings: AppSettings) {
        val trimmedToken = settings.syncToken.trim()
        val encryptedToken = if (trimmedToken.isNotEmpty()) SecureTokenStorage.encrypt(trimmedToken) else ""
        val bored = settings.idleBoredMinutes.coerceIn(1, 120)
        val coffee = settings.idleCoffeeMinutes.coerceIn(bored + 1, 180)
        val sleeping = settings.idleSleepingMinutes.coerceIn(coffee + 1, 240)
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
            .putBoolean("ai_agent_reactions", settings.aiAgentReactions)
            .putBoolean("break_reminder_enabled", settings.breakReminderEnabled)
            .putInt("break_reminder_minutes", settings.breakReminderMinutes.coerceIn(10, 240))
            .putString("animation_mode", settings.animationMode.wireKey)
            .putInt("idle_bored_minutes", bored)
            .putInt("idle_coffee_minutes", coffee)
            .putInt("idle_sleeping_minutes", sleeping)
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
                val manifestObj = JSONObject(txt)
                val extPath = manifestObj.optString("extendedAnimationsPath").trim().ifBlank { null }
                val extManifest = extPath?.takeIf { isSafeRelativePath(it) }?.let { rel ->
                    runCatching {
                        val animTxt = context.assets.open("pets/$dirName/$rel").bufferedReader().use { it.readText() }
                        parseExtendedAnimations(JSONObject(animTxt))
                    }.getOrNull()
                }
                builtIns.add(
                    parseManifest(
                        j = manifestObj,
                        fallbackId = dirName,
                        isBuiltIn = true,
                        extendedAnimations = extManifest,
                    ),
                )
            }
        }
        // Keep mochi-cat first as default companion, rest sorted by displayName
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
                    val manifestObj = JSONObject(manifestFile.readText())
                    val extPath = manifestObj.optString("extendedAnimationsPath").trim().ifBlank { null }
                    val extManifest = extPath?.takeIf { isSafeRelativePath(it) }?.let { rel ->
                        val f = File(dir, rel)
                        if (f.exists() && f.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                            runCatching { parseExtendedAnimations(JSONObject(f.readText())) }.getOrNull()
                        } else {
                            null
                        }
                    }
                    val manifest = parseManifest(
                        j = manifestObj,
                        fallbackId = dir.name,
                        isBuiltIn = false,
                        extendedAnimations = extManifest,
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
        context.contentResolver.openInputStream(uri)?.use { input ->
            validateAndExtractZip(input, File(context.filesDir, "pets"))
        } ?: error("Cannot open selected zip file")
    }

    companion object {
        const val MAX_ZIP_ENTRIES = 80
        const val MAX_ZIP_TOTAL_BYTES = 40L * 1024L * 1024L
        const val MAX_ZIP_SINGLE_FILE_BYTES = 12L * 1024L * 1024L
        const val MAX_SHEET_DIM = 8192
        const val MAX_EXT_CELL_DIM = 1024

        private val SAFE_PET_ID_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")
        private val SAFE_ANIM_FILE_REGEX = Regex("^animations/[a-z0-9_-]{1,40}\\.png$")
        private val ALLOWED_TOP_FILES = setOf(
            "pet.json",
            "spritesheet.png",
            "thumbnail.png",
            "animations.json",
            "NOTICE",
            "LICENSE",
        )

        internal fun isSafeRelativePath(path: String): Boolean {
            if (path.isBlank() || path.contains('\u0000')) return false
            val norm = path.replace('\\', '/')
            if (norm.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(norm)) return false
            val parts = norm.split("/")
            return parts.none { it == ".." || it == "." || it.isBlank() }
        }

        internal fun normalizeZipEntryPath(rawName: String): String? {
            if (rawName.isBlank() || rawName.contains('\u0000')) return null
            val norm = rawName.replace('\\', '/').removePrefix("./")
            if (norm.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(norm)) return null
            val parts = norm.split("/").filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.any { it == "." || it == ".." }) return null
            return when {
                parts.size == 1 && parts[0] in ALLOWED_TOP_FILES -> parts[0]
                parts.size == 2 && parts[1] in ALLOWED_TOP_FILES -> parts[1]
                parts.size == 2 && parts[0] == "animations" -> {
                    val rel = "animations/${parts[1]}"
                    rel.takeIf { SAFE_ANIM_FILE_REGEX.matches(it) }
                }
                parts.size == 3 && parts[1] == "animations" -> {
                    val rel = "animations/${parts[2]}"
                    rel.takeIf { SAFE_ANIM_FILE_REGEX.matches(it) }
                }
                else -> null
            }
        }

        internal fun readPngDimensions(bytes: ByteArray): Pair<Int, Int>? {
            if (bytes.size < 24) return null
            val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            for (i in sig.indices) {
                if (bytes[i] != sig[i]) return null
            }
            if (bytes[12] != 'I'.code.toByte() ||
                bytes[13] != 'H'.code.toByte() ||
                bytes[14] != 'D'.code.toByte() ||
                bytes[15] != 'R'.code.toByte()
            ) {
                return null
            }
            val buf = ByteBuffer.wrap(bytes, 16, 8).order(ByteOrder.BIG_ENDIAN)
            val w = buf.int
            val h = buf.int
            if (w <= 0 || h <= 0) return null
            return Pair(w, h)
        }

        internal fun validateAndExtractZip(input: InputStream, destRoot: File): PetPackManifest {
            val extracted = LinkedHashMap<String, ByteArray>()
            var entryCount = 0
            var totalBytes = 0L

            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        entryCount++
                        require(entryCount <= MAX_ZIP_ENTRIES) {
                            "Archive contains too many entries (limit $MAX_ZIP_ENTRIES)"
                        }
                        val rawName = entry.name
                        if (rawName.contains("..") || rawName.startsWith("/") || rawName.startsWith("\\")) {
                            throw IllegalArgumentException("Unsafe zip path detected: $rawName")
                        }
                        val rel = normalizeZipEntryPath(rawName)
                        if (rel != null) {
                            val baos = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var fileBytes = 0L
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                fileBytes += read
                                totalBytes += read
                                require(fileBytes <= MAX_ZIP_SINGLE_FILE_BYTES) {
                                    "Archive entry exceeds size limit: $rel"
                                }
                                require(totalBytes <= MAX_ZIP_TOTAL_BYTES) {
                                    "Archive exceeds maximum uncompressed size limit"
                                }
                                baos.write(buf, 0, read)
                            }
                            extracted[rel] = baos.toByteArray()
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val manifestBytes = extracted["pet.json"]
                ?: throw IllegalArgumentException("Zip must contain pet.json")
            val sheetBytes = extracted["spritesheet.png"]
                ?: throw IllegalArgumentException("Zip must contain spritesheet.png")

            val sheetDims = readPngDimensions(sheetBytes)
                ?: throw IllegalArgumentException("spritesheet.png is not a valid PNG")
            require(
                sheetDims.first >= SpriteSheetMath.COLS &&
                    sheetDims.second >= SpriteSheetMath.ROWS &&
                    sheetDims.first % SpriteSheetMath.COLS == 0 &&
                    sheetDims.second % SpriteSheetMath.ROWS == 0 &&
                    sheetDims.first <= MAX_SHEET_DIM &&
                    sheetDims.second <= MAX_SHEET_DIM,
            ) {
                "spritesheet.png must have valid 8x11 grid dimensions"
            }

            val j = JSONObject(manifestBytes.toString(Charsets.UTF_8))
            val rawId = j.optString("id").trim().lowercase().replace(Regex("[^a-z0-9_-]"), "")
            require(SAFE_PET_ID_REGEX.matches(rawId)) {
                "Invalid pet id in pet.json"
            }

            val extRel = j.optString("extendedAnimationsPath").trim().ifBlank { null }
            val extManifest = if (extRel != null) {
                require(isSafeRelativePath(extRel)) { "Invalid extendedAnimationsPath" }
                val extBytes = extracted[extRel]
                    ?: throw IllegalArgumentException("Missing $extRel referenced by pet.json")
                val parsedExt = parseExtendedAnimations(JSONObject(extBytes.toString(Charsets.UTF_8)))
                    ?: throw IllegalArgumentException("Invalid extended animations metadata")
                // Verify every referenced animation strip exists and has exact dimensions
                for ((stateName, st) in parsedExt.states) {
                    require(isSafeRelativePath(st.sheet)) { "Unsafe sheet path in $stateName" }
                    val stripBytes = extracted[st.sheet]
                        ?: throw IllegalArgumentException("Missing animation strip: ${st.sheet}")
                    val stripDims = readPngDimensions(stripBytes)
                        ?: throw IllegalArgumentException("Invalid PNG for animation strip: ${st.sheet}")
                    require(
                        stripDims.first == st.frameCount * parsedExt.cellWidth &&
                            stripDims.second == parsedExt.cellHeight,
                    ) {
                        "Mismatched dimensions for animation strip ${st.sheet}"
                    }
                }
                parsedExt
            } else {
                null
            }

            destRoot.mkdirs()
            val destDir = File(destRoot, rawId)
            val canonicalRoot = destRoot.canonicalPath + File.separator
            require(destDir.canonicalPath.startsWith(canonicalRoot)) { "Unsafe destination directory" }
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()

            val destCanonical = destDir.canonicalPath + File.separator
            for ((rel, bytes) in extracted) {
                val outFile = File(destDir, rel)
                require(outFile.canonicalPath.startsWith(destCanonical)) { "Unsafe zip entry target: $rel" }
                outFile.parentFile?.mkdirs()
                outFile.writeBytes(bytes)
            }

            return parseManifest(j, fallbackId = rawId, isBuiltIn = false, extendedAnimations = extManifest)
        }

        internal fun parseExtendedAnimations(obj: JSONObject): ExtendedAnimationsManifest? {
            val fmt = obj.optInt("formatVersion", 0)
            val cw = obj.optInt("cellWidth", 0)
            val ch = obj.optInt("cellHeight", 0)
            if (fmt != 1 || cw !in 16..MAX_EXT_CELL_DIM || ch !in 16..MAX_EXT_CELL_DIM) return null
            val scale = obj.optInt("pixelScale", 1).coerceIn(1, 8)
            val anchorX = obj.optInt("anchorX", cw / 2)
            val anchorY = obj.optInt("anchorY", ch)
            val defaultState = obj.optString("defaultState", "idle").ifBlank { "idle" }
            val statesObj = obj.optJSONObject("states") ?: return null
            val statesMap = LinkedHashMap<String, ExtendedStateManifest>()
            val keys = statesObj.keys()
            while (keys.hasNext()) {
                val stName = keys.next()
                val stObj = statesObj.optJSONObject(stName) ?: continue
                val sheet = stObj.optString("sheet").trim()
                if (!isSafeRelativePath(sheet)) continue
                val frameCount = stObj.optInt("frameCount", 0)
                if (frameCount < 1) continue
                val framesArr = stObj.optJSONArray("frames") ?: continue
                if (framesArr.length() == 0) continue
                val frames = mutableListOf<ExtendedFrameSpec>()
                var valid = true
                for (i in 0 until framesArr.length()) {
                    val fObj = framesArr.optJSONObject(i)
                    if (fObj == null) {
                        valid = false
                        break
                    }
                    val idx = fObj.optInt("index", -1)
                    val dur = fObj.optInt("durationMs", 0)
                    if (idx !in 0 until frameCount || dur !in 10..60_000) {
                        valid = false
                        break
                    }
                    frames.add(ExtendedFrameSpec(index = idx, durationMs = dur))
                }
                if (!valid || frames.isEmpty()) continue
                val still = stObj.optInt("stillFrame", 0).coerceIn(0, frameCount - 1)
                val totalMs = frames.sumOf { it.durationMs }
                statesMap[stName] = ExtendedStateManifest(
                    state = stName,
                    sheet = sheet,
                    frameCount = frameCount,
                    loop = stObj.optBoolean("loop", true),
                    stillFrame = still,
                    totalDurationMs = totalMs,
                    frames = frames,
                )
            }
            if (statesMap.isEmpty()) return null
            val resolvedDefault = if (defaultState in statesMap) defaultState else statesMap.keys.first()
            return ExtendedAnimationsManifest(
                formatVersion = fmt,
                cellWidth = cw,
                cellHeight = ch,
                pixelScale = scale,
                anchorX = anchorX,
                anchorY = anchorY,
                defaultState = resolvedDefault,
                states = statesMap,
            )
        }

        internal fun parseManifest(
            j: JSONObject,
            fallbackId: String,
            isBuiltIn: Boolean,
            extendedAnimations: ExtendedAnimationsManifest? = null,
        ): PetPackManifest {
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
            val thumbnailPath = j.optString("thumbnailPath").trim().takeIf { it.isNotEmpty() && isSafeRelativePath(it) }
            val extPath = j.optString("extendedAnimationsPath").trim().takeIf { it.isNotEmpty() && isSafeRelativePath(it) }
            val voice = parseVoice(j.optJSONObject("voice"))
            val specialAction = parseSpecialAction(j.optJSONObject("specialAction"))
            val careLabels = parseCareLabels(j.optJSONObject("careLabels"))
            val actions = parseActionChoreography(j.optJSONObject("actions"))
            val personality = parsePersonality(j.optJSONObject("personality"))
            val personalitySi = parsePersonalitySi(j.optJSONObject("personalitySi"))
            val attribution = parseAttribution(j.optJSONObject("attribution"))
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
                thumbnailPath = thumbnailPath,
                extendedAnimationsPath = extPath,
                extendedAnimations = extendedAnimations,
                isBuiltIn = isBuiltIn,
                voice = voice,
                specialAction = specialAction,
                careLabels = careLabels,
                actions = actions,
                personality = personality,
                personalitySi = personalitySi,
                attribution = attribution,
            )
        }

        private fun parseAttribution(obj: JSONObject?): PetAttribution? {
            if (obj == null) return null
            return PetAttribution(
                upstreamProject = obj.optString("upstreamProject"),
                upstreamVersion = obj.optString("upstreamVersion"),
                upstreamCommit = obj.optString("upstreamCommit"),
                copyright = obj.optString("copyright"),
                license = obj.optString("license"),
                noticeFile = obj.optString("noticeFile"),
                provenance = obj.optString("provenance"),
            )
        }

        private fun parsePersonalitySi(obj: JSONObject?): Map<String, List<String>> {
            if (obj == null) return emptyMap()
            val out = LinkedHashMap<String, List<String>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val arr = obj.optJSONArray(k)
                if (arr != null) {
                    val items = buildList {
                        for (i in 0 until arr.length()) {
                            val s = arr.optString(i).trim()
                            if (s.isNotEmpty()) add(s)
                        }
                    }
                    if (items.isNotEmpty()) out[k] = items
                } else {
                    val single = obj.optString(k).trim()
                    if (single.isNotEmpty()) out[k] = listOf(single)
                }
            }
            return out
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
