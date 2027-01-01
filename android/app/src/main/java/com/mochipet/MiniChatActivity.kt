package com.mochipet

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mochipet.emotion.EmotionEngine
import com.mochipet.gamification.GamificationAction
import com.mochipet.gamification.GamificationEngine
import com.mochipet.memory.MemoryManager
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetAction
import com.mochipet.overlay.PetOverlayService
import com.mochipet.sprite.SpriteSheetMath
import com.mochipet.ui.theme.MochiAppTheme
import com.mochipet.ui.theme.MochiTheme
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Translucent floating Mini-Chat popup triggered by double-tapping Mochi on screen.
 * Powered by CompanionBrain (Firebase AI Logic), EmotionEngine, GamificationEngine, and Voice STT/TTS.
 */
class MiniChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MochiAppTheme(syncSystemBars = false) {
                MiniChatOverlayDialog(
                    onDismiss = { finish() },
                    onExpandFullApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra("open_tab", "chat")
                            },
                        )
                        finish()
                    },
                )
            }
        }
    }
}

@Composable
private fun MiniChatOverlayDialog(
    onDismiss: () -> Unit,
    onExpandFullApp: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = MochiTheme.colors
    val container = remember { (context.applicationContext as MochiApplication).container }
    val store = container.store
    val brain = container.companionBrain
    val authManager = container.authManager
    val firestoreRepo = container.firestoreRepo
    val voiceManager = container.voiceManager
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var petState by remember { mutableStateOf(store.loadState()) }
    val activePack = remember(petState.activePetId) { store.getPetPack(petState.activePetId) }
    val settings = remember { store.loadSettings() }
    var messages by remember { mutableStateOf(store.loadMessages().takeLast(6)) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var voiceError by remember { mutableStateOf<String?>(null) }
    val isListening by voiceManager.isListening.collectAsState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    fun sendQuickMessage(rawText: String, fromVoice: Boolean = false) {
        val text = rawText.trim()
        if (text.isEmpty() || sending) return
        voiceError = null
        sending = true
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = text,
            deviceId = store.getDeviceId(),
        )
        val allBefore = store.loadMessages() + userMsg
        store.saveMessages(allBefore)
        messages = allBefore.takeLast(6)

        if (PetOverlayService.isServiceRunning) {
            context.startService(
                Intent(context, PetOverlayService::class.java).apply {
                    action = PetOverlayService.ACTION_REACT
                    putExtra(PetOverlayService.EXTRA_PET_ACTION, PetAction.RUNNING.name)
                    putExtra(PetOverlayService.EXTRA_BUBBLE, activePack.personality.thinking)
                },
            )
        }

        scope.launch {
            val uid = runCatching { authManager.currentUser?.uid }.getOrNull()
            if (uid != null) firestoreRepo.saveMessage(uid, userMsg)

            val existingMemories = store.loadMemories()
            val turn = brain.respond(
                userText = text,
                state = petState,
                pack = activePack,
                recentMessages = allBefore.dropLast(1),
                memories = existingMemories,
                settings = settings,
                deviceId = store.getDeviceId(),
            )

            val updatedList = store.loadMessages() + turn.assistantMessage
            store.saveMessages(updatedList)
            messages = updatedList.takeLast(6)

            var updatedMemories = existingMemories
            val savedMemory = turn.extractedMemoryFact?.let { fact ->
                val merge = MemoryManager.mergeMemory(
                    existing = existingMemories,
                    fact = fact,
                    category = turn.extractedMemoryCategory ?: "general",
                    source = "ai",
                )
                updatedMemories = merge.memories
                store.saveMemories(updatedMemories)
                merge.addedOrUpdated
            }

            val now = System.currentTimeMillis()
            val nextEmotions = EmotionEngine.applyAiSentiment(
                profile = petState.emotions,
                emotionKey = turn.emotion.wireKey,
                affectionDelta = turn.affectionDelta,
                nowMs = now,
            )
            val reward = GamificationEngine.applyAction(
                state = petState.copy(
                    mood = nextEmotions.primaryEmotion.wireKey,
                    energy = nextEmotions.energy,
                    affection = nextEmotions.affection,
                    emotions = nextEmotions,
                    updatedAt = now,
                ),
                action = if (fromVoice) GamificationAction.VOICE_CHAT else GamificationAction.CHAT,
                totalMemoriesCount = updatedMemories.size,
            )
            petState = reward.updatedState
            store.saveState(petState)

            if (uid != null) {
                firestoreRepo.saveMessage(uid, turn.assistantMessage)
                firestoreRepo.pushPetState(uid, petState)
                savedMemory?.let { firestoreRepo.saveMemory(uid, it) }
            }

            if (PetOverlayService.isServiceRunning) {
                val reactAction = SpriteSheetMath.actionForMood(turn.emotion.wireKey)
                context.startService(
                    Intent(context, PetOverlayService::class.java).apply {
                        action = PetOverlayService.ACTION_REACT
                        putExtra(PetOverlayService.EXTRA_PET_ACTION, reactAction.name)
                        putExtra(PetOverlayService.EXTRA_BUBBLE, turn.bubbleText)
                    },
                )
            }
            if (settings.voiceRepliesEnabled || fromVoice) {
                voiceManager.speak(turn.assistantMessage.content, activePack.voice, settings.voiceLocale)
            }
            sending = false
        }
    }

    fun submitCurrentInput() {
        val text = input.trim()
        if (text.isNotEmpty() && !sending) {
            input = ""
            sendQuickMessage(text)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            voiceError = null
            voiceManager.startListening(
                localeTag = settings.voiceLocale,
                onResult = { spoken -> sendQuickMessage(spoken, fromVoice = true) },
                onError = { err -> voiceError = "$err. Try speaking again or type your message." },
            )
        } else {
            voiceError = "Microphone permission denied. Enable it in Settings or type your message."
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x55000000))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClickLabel = "Close quick chat",
                role = Role.Button,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .heightIn(min = 260.dp, max = 440.dp)
                .pointerInput(Unit) {
                    detectTapGestures { /* Consume taps on sheet without exposing clickable semantics */ }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${petState.petName} Quick Chat ${petState.emotions.primaryEmotion.emoji}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row {
                        IconButton(onClick = onExpandFullApp) {
                            Icon(Icons.Default.OpenInFull, contentDescription = "Open Full App")
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close Quick Chat")
                        }
                    }
                }

                HorizontalDivider()
                Spacer(Modifier.height(6.dp))

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                text = "Send a quick message or tap the mic to talk with ${petState.petName}! ✨",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                    }
                    items(messages, key = { it.id }) { msg ->
                        val isUser = msg.role == "user"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.widthIn(max = 260.dp),
                            ) {
                                Text(
                                    text = msg.content,
                                    color = if (isUser) MaterialTheme.colorScheme.onPrimary else colors.textPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }

                voiceError?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = err,
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        enabled = !sending,
                        onClick = {
                            if (isListening) {
                                voiceManager.stopListening()
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    voiceError = null
                                    voiceManager.startListening(
                                        localeTag = settings.voiceLocale,
                                        onResult = { spoken -> sendQuickMessage(spoken, fromVoice = true) },
                                        onError = { err ->
                                            voiceError = "$err. Try speaking again or type your message."
                                        },
                                    )
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (isListening) "Stop listening" else "Voice input",
                            tint = if (isListening) colors.error else colors.primary,
                        )
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = {
                            Text(if (isListening) "Listening…" else "Say something to ${petState.petName}…")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = "Message ${petState.petName}" },
                        singleLine = true,
                        enabled = !sending,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitCurrentInput() }),
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        enabled = !sending && input.isNotBlank(),
                        onClick = { submitCurrentInput() },
                    ) {
                        if (sending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.primary,
                            )
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Message")
                        }
                    }
                }
            }
        }
    }
}
