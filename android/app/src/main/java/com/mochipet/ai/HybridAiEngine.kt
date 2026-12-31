package com.mochipet.ai

import com.mochipet.model.AiMode
import com.mochipet.model.AppSettings
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ChatTurnResult(
    val assistantMessage: ChatMessage,
    val newMood: String,
    val provider: String,
    val synced: Boolean,
)

data class SyncSnapshot(
    val state: PetState?,
    val messages: List<ChatMessage>,
    val memories: List<PetMemory>,
    val serverTime: Long,
)

class HybridAiEngine(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun sendMessage(
        userText: String,
        petName: String,
        settings: AppSettings,
        deviceId: String,
        pack: PetPackManifest? = null,
    ): ChatTurnResult = withContext(Dispatchers.IO) {
        // 1. Try Cloud Backend (Gemini + D1 Sync)
        if (settings.aiMode in listOf(AiMode.HYBRID, AiMode.CLOUD_ONLY) &&
            settings.syncServerUrl.isNotBlank() &&
            settings.syncToken.isNotBlank()
        ) {
            val cloud = callCloudChat(userText, settings, deviceId)
            if (cloud != null) return@withContext cloud
        }

        // 2. Try Optional LAN/Local Ollama
        if (settings.aiMode in listOf(AiMode.HYBRID, AiMode.OLLAMA_ONLY) &&
            settings.ollamaUrl.isNotBlank()
        ) {
            val ollama = callOllama(userText, petName, settings, pack)
            if (ollama != null) return@withContext ollama
        }

        // 3. Offline Sinhala/English Fallback
        val local = LocalPersonality.reply(userText, petName, pack)
        ChatTurnResult(
            assistantMessage = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                content = local.text,
                moodTag = local.mood,
                deviceId = "offline",
            ),
            newMood = local.mood,
            provider = "offline",
            synced = false,
        )
    }

    suspend fun pullSync(settings: AppSettings, since: Long = 0L): SyncSnapshot? = withContext(Dispatchers.IO) {
        if (settings.syncServerUrl.isBlank() || settings.syncToken.isBlank()) return@withContext null
        val url = "${settings.syncServerUrl.trimEnd('/')}/v1/sync?since=$since"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${settings.syncToken}")
            .get()
            .build()

        runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val body = res.body?.string() ?: return@use null
                val root = JSONObject(body)

                val stObj = root.optJSONObject("state")
                val state = stObj?.let {
                    PetState(
                        activePetId = it.optString("active_pet_id", "mochi-cat"),
                        petName = it.optString("pet_name", "Mochi"),
                        mood = it.optString("mood", "idle"),
                        energy = it.optInt("energy", 100),
                        affection = it.optInt("affection", 50),
                        scale = it.optDouble("scale", 1.0).toFloat(),
                        updatedAt = it.optLong("updated_at", System.currentTimeMillis()),
                    )
                }

                val messages = mutableListOf<ChatMessage>()
                val msgArr = root.optJSONArray("messages") ?: JSONArray()
                for (i in 0 until msgArr.length()) {
                    val m = msgArr.getJSONObject(i)
                    messages.add(
                        ChatMessage(
                            id = m.getString("id"),
                            role = m.getString("role"),
                            content = m.getString("content"),
                            moodTag = m.optString("mood_tag").ifBlank { null },
                            deviceId = m.optString("device_id", "cloud"),
                            createdAt = m.optLong("created_at", System.currentTimeMillis()),
                        ),
                    )
                }

                val memories = mutableListOf<PetMemory>()
                val memArr = root.optJSONArray("memories") ?: JSONArray()
                for (i in 0 until memArr.length()) {
                    val mem = memArr.getJSONObject(i)
                    memories.add(
                        PetMemory(
                            id = mem.getString("id"),
                            fact = mem.getString("fact"),
                            category = mem.optString("category", "general"),
                            updatedAt = mem.optLong("updated_at", System.currentTimeMillis()),
                        ),
                    )
                }

                SyncSnapshot(
                    state = state,
                    messages = messages,
                    memories = memories,
                    serverTime = root.optLong("serverTime", System.currentTimeMillis()),
                )
            }
        }.getOrNull()
    }

    suspend fun pushState(state: PetState, settings: AppSettings): Boolean = withContext(Dispatchers.IO) {
        if (settings.syncServerUrl.isBlank() || settings.syncToken.isBlank()) return@withContext false
        val url = "${settings.syncServerUrl.trimEnd('/')}/v1/state"
        val payload = JSONObject().apply {
            put("activePetId", state.activePetId)
            put("petName", state.petName)
            put("mood", state.mood)
            put("energy", state.energy)
            put("affection", state.affection)
            put("scale", state.scale.toDouble())
            put("updatedAt", state.updatedAt)
        }
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${settings.syncToken}")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        runCatching {
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun pushOfflineMessages(messages: List<ChatMessage>, settings: AppSettings): Boolean =
        withContext(Dispatchers.IO) {
            if (messages.isEmpty() || settings.syncServerUrl.isBlank() || settings.syncToken.isBlank()) {
                return@withContext false
            }
            val arr = JSONArray()
            messages.takeLast(50).forEach { m ->
                arr.put(
                    JSONObject().apply {
                        put("id", m.id)
                        put("deviceId", m.deviceId)
                        put("role", m.role)
                        put("content", m.content)
                        put("moodTag", m.moodTag)
                        put("createdAt", m.createdAt)
                    },
                )
            }
            val payload = JSONObject().apply { put("messages", arr) }
            val url = "${settings.syncServerUrl.trimEnd('/')}/v1/sync/push"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${settings.syncToken}")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()

            runCatching {
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    private fun callCloudChat(
        userText: String,
        settings: AppSettings,
        deviceId: String,
    ): ChatTurnResult? {
        val url = "${settings.syncServerUrl.trimEnd('/')}/v1/chat"
        val payload = JSONObject().apply {
            put("message", userText)
            put("deviceId", deviceId)
        }
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${settings.syncToken}")
            .header("X-Device-Id", deviceId)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val json = JSONObject(res.body?.string() ?: return@use null)
                val msg = json.getJSONObject("assistantMessage")
                val mood = msg.optString("mood_tag", "happy")
                ChatTurnResult(
                    assistantMessage = ChatMessage(
                        id = msg.getString("id"),
                        role = "assistant",
                        content = msg.getString("content"),
                        moodTag = mood,
                        deviceId = "cloud",
                        createdAt = msg.optLong("created_at", System.currentTimeMillis()),
                    ),
                    newMood = mood,
                    provider = json.optString("provider", "gemini"),
                    synced = true,
                )
            }
        }.getOrNull()
    }

    private fun callOllama(
        userText: String,
        petName: String,
        settings: AppSettings,
        pack: PetPackManifest? = null,
    ): ChatTurnResult? {
        val roleDesc = pack?.personality?.role ?: "cheerful anime companion"
        val payload = JSONObject().apply {
            put("model", settings.ollamaModel)
            put("stream", false)
            put(
                "messages",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("role", "system")
                            put(
                                "content",
                                "You are $petName, a $roleDesc on the user's Android phone and Linux desktop. Reply concisely in the user's language (Sinhala or English).",
                            )
                        },
                    )
                    put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", userText)
                        },
                    )
                },
            )
        }
        val req = Request.Builder()
            .url(settings.ollamaUrl)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()

        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val json = JSONObject(res.body?.string() ?: return@use null)
                val content = json.optJSONObject("message")?.optString("content")?.trim()
                if (content.isNullOrBlank()) return@use null
                ChatTurnResult(
                    assistantMessage = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        content = content,
                        moodTag = "happy",
                        deviceId = "ollama",
                    ),
                    newMood = "happy",
                    provider = "ollama",
                    synced = false,
                )
            }
        }.getOrNull()
    }
}
