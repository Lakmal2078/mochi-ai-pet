package com.mochipet.data

import android.content.Context
import android.net.Uri
import com.mochipet.model.AiMode
import com.mochipet.model.AppSettings
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetState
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
        // Migrate legacy plain-text sync_token to encrypted storage if present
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
            .apply()
    }

    fun loadState(): PetState = PetState(
        activePetId = prefs.getString("active_pet_id", "mochi-cat") ?: "mochi-cat",
        petName = prefs.getString("pet_name", "Mochi") ?: "Mochi",
        mood = prefs.getString("mood", "idle") ?: "idle",
        energy = prefs.getInt("energy", 100),
        affection = prefs.getInt("affection", 50),
        scale = prefs.getFloat("overlay_scale", 1.0f),
        updatedAt = prefs.getLong("state_updated_at", System.currentTimeMillis()),
    )

    fun saveState(state: PetState) {
        prefs.edit()
            .putString("active_pet_id", state.activePetId)
            .putString("pet_name", state.petName)
            .putString("mood", state.mood)
            .putInt("energy", state.energy.coerceIn(0, 100))
            .putInt("affection", state.affection.coerceIn(0, 100))
            .putLong("state_updated_at", state.updatedAt)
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
                },
            )
        }
        prefs.edit().putString("pet_memories_json", arr.toString()).apply()
    }

    fun listPetPacks(): List<PetPackManifest> {
        val result = mutableListOf<PetPackManifest>()
        // 1. Built-in Mochi Cat from assets
        runCatching {
            val txt = context.assets.open("pets/mochi-cat/pet.json").bufferedReader().use { it.readText() }
            val j = JSONObject(txt)
            result.add(
                PetPackManifest(
                    id = j.optString("id", "mochi-cat"),
                    displayName = j.optString("displayName", "Mochi Cat (මෝචි)"),
                    description = j.optString("description", ""),
                    themeColor = j.optString("themeColor", "#F2B8C1"),
                    isBuiltIn = true,
                ),
            )
        }
        // 2. Imported custom pet packs in filesDir/pets/
        val petsDir = File(context.filesDir, "pets")
        petsDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val manifestFile = File(dir, "pet.json")
            if (manifestFile.exists()) {
                runCatching {
                    val j = JSONObject(manifestFile.readText())
                    val id = j.optString("id", dir.name)
                    if (result.none { it.id == id }) {
                        result.add(
                            PetPackManifest(
                                id = id,
                                displayName = j.optString("displayName", id),
                                description = j.optString("description", ""),
                                themeColor = j.optString("themeColor", "#F2B8C1"),
                                isBuiltIn = false,
                            ),
                        )
                    }
                }
            }
        }
        return result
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

        PetPackManifest(
            id = petId,
            displayName = j.optString("displayName", petId),
            description = j.optString("description", ""),
            themeColor = j.optString("themeColor", "#F2B8C1"),
            isBuiltIn = false,
        )
    }
}
