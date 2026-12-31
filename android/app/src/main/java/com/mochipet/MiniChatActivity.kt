package com.mochipet

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.ai.HybridAiEngine
import com.mochipet.data.PetStore
import com.mochipet.firebase.FirebaseAuthManager
import com.mochipet.firebase.FirestoreRepository
import com.mochipet.model.ChatMessage
import com.mochipet.model.PetAction
import com.mochipet.overlay.PetOverlayService
import com.mochipet.sprite.SpriteSheetMath
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Translucent floating Mini-Chat popup triggered by double-tapping Mochi on screen.
 */
class MiniChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MochiAppTheme {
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
    val store = remember { PetStore(context) }
    val aiEngine = remember { HybridAiEngine() }
    val authManager = remember { FirebaseAuthManager() }
    val firestoreRepo = remember { FirestoreRepository() }
    val scope = rememberCoroutineScope()

    val petState = remember { store.loadState() }
    val activePack = remember(petState.activePetId) { store.getPetPack(petState.activePetId) }
    val settings = remember { store.loadSettings() }
    var messages by remember { mutableStateOf(store.loadMessages().takeLast(6)) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x55000000))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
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
                .heightIn(min = 260.dp, max = 420.dp)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {},
                ),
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
                        text = "${petState.petName} Quick Chat 🐾",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Row {
                        IconButton(onClick = onExpandFullApp) {
                            Icon(Icons.Default.OpenInFull, contentDescription = "Open Full App")
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                }

                HorizontalDivider()
                Spacer(Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                "මෝචිට ඉක්මනින් පණිවිඩයක් යවන්න! ✨",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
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
                                    color = if (isUser) Color.White else Color(0xFF493642),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("මෝචිට කියන්න...") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        enabled = !sending,
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        enabled = !sending && input.isNotBlank(),
                        onClick = {
                            val text = input.trim()
                            input = ""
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
                                        putExtra(PetOverlayService.EXTRA_BUBBLE, "Thinking... ✨")
                                    },
                                )
                            }

                            scope.launch {
                                val uid = authManager.currentUser?.uid
                                if (uid != null) {
                                    firestoreRepo.saveMessage(uid, userMsg)
                                }
                                val res = aiEngine.sendMessage(text, petState.petName, settings, store.getDeviceId(), activePack)
                                val updatedList = store.loadMessages() + res.assistantMessage
                                store.saveMessages(updatedList)
                                messages = updatedList.takeLast(6)
                                val updatedState = petState.copy(
                                    mood = res.newMood,
                                    affection = (petState.affection + 1).coerceAtMost(100),
                                    updatedAt = System.currentTimeMillis(),
                                )
                                store.saveState(updatedState)
                                if (uid != null) {
                                    firestoreRepo.saveMessage(uid, res.assistantMessage)
                                    firestoreRepo.pushPetState(uid, updatedState)
                                }
                                if (PetOverlayService.isServiceRunning) {
                                    val reactAction = SpriteSheetMath.actionForMood(res.newMood)
                                    context.startService(
                                        Intent(context, PetOverlayService::class.java).apply {
                                            action = PetOverlayService.ACTION_REACT
                                            putExtra(PetOverlayService.EXTRA_PET_ACTION, reactAction.name)
                                            putExtra(PetOverlayService.EXTRA_BUBBLE, res.assistantMessage.content)
                                        },
                                    )
                                }
                                sending = false
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                }
            }
        }
    }
}
