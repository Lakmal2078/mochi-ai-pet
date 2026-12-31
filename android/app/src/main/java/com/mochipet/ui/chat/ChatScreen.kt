package com.mochipet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetEmotion
import com.mochipet.ui.theme.MochiColors

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    petName: String,
    isThinking: Boolean,
    isListening: Boolean,
    isSpeaking: Boolean,
    partialTranscript: String,
    lastProvider: String,
    onSend: (String) -> Unit,
    onToggleVoiceInput: () -> Unit,
    onSpeakMessage: (String) -> Unit,
    onStopSpeaking: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, isThinking) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    val quickPrompts = remember(petName) {
        listOf(
            "Hey $petName, how are you feeling?",
            "Cheer me on while I code!",
            "Remember that I love matcha tea",
            "Tell me something fun",
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // AI Brain provider + Voice status bar
        Surface(
            color = MochiColors.SurfaceSoft,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val brainLabel = when (lastProvider) {
                    "firebase-ai" -> "🧠 Firebase AI (Gemini)"
                    "gemini" -> "☁️ Cloud Gemini"
                    "ollama" -> "🖥️ Local Ollama"
                    else -> "🐾 Offline Personality"
                }
                Text(
                    text = "$brainLabel • English & Sinhala chat",
                    style = MaterialTheme.typography.labelSmall,
                    color = MochiColors.TextMuted,
                )
                if (isSpeaking) {
                    TextButton(
                        onClick = onStopSpeaking,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("Stop Voice", style = MaterialTheme.typography.labelSmall, color = MochiColors.Error)
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MochiColors.SurfaceSoft),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Chat or talk with $petName 🐾",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Write or speak in English or Sinhala. $petName remembers facts about you, reacts emotionally, and earns XP as you bond!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MochiColors.TextMuted,
                            )
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                val isUser = msg.role == "user"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 18.dp,
                            topEnd = 18.dp,
                            bottomStart = if (isUser) 18.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 18.dp,
                        ),
                        color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.widthIn(max = 290.dp),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                text = msg.content,
                                color = if (isUser) Color.White else MochiColors.TextPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (!isUser) {
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    msg.moodTag?.takeIf { it.isNotBlank() }?.let { tag ->
                                        val em = PetEmotion.fromKey(tag)
                                        Text(
                                            text = "${em.emoji} ${em.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MochiColors.TextMuted,
                                        )
                                    }
                                    IconButton(
                                        onClick = { onSpeakMessage(msg.content) },
                                        modifier = Modifier.size(22.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                            contentDescription = "Speak reply",
                                            tint = MochiColors.Primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isThinking) {
                item(key = "thinking_indicator") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MochiColors.SurfaceSoft,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MochiColors.Primary,
                            )
                            Text(
                                text = "$petName is thinking...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MochiColors.TextMuted,
                            )
                        }
                    }
                }
            }
        }

        // Live voice listening bar
        if (isListening) {
            Surface(
                color = MochiColors.Primary.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (partialTranscript.isNotBlank()) "🎙️ \"$partialTranscript\"" else "🎙️ Listening... speak now",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MochiColors.Primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Quick suggestion chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            quickPrompts.forEach { prompt ->
                SuggestionChip(
                    onClick = { onSend(prompt) },
                    enabled = !isThinking,
                    label = { Text(prompt, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        // Input Dock with Mic + Send
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onToggleVoiceInput,
                enabled = !isThinking,
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = if (isListening) "Stop listening" else "Voice input",
                    tint = if (isListening) MochiColors.Error else MochiColors.Primary,
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Message $petName...") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = !isThinking,
            )
            Spacer(Modifier.width(6.dp))
            IconButton(
                enabled = !isThinking && input.isNotBlank(),
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        input = ""
                        onSend(text)
                    }
                },
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send",
                    tint = if (!isThinking && input.isNotBlank()) MochiColors.Primary else MochiColors.TextMuted,
                )
            }
        }
    }
}
