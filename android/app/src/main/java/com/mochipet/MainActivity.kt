package com.mochipet

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mochipet.ui.FirebaseAccountCard
import com.mochipet.ui.chat.ChatScreen
import com.mochipet.ui.home.HomeScreen
import com.mochipet.ui.packs.PacksScreen
import com.mochipet.ui.progress.GrowthScreen
import com.mochipet.ui.settings.SettingsScreen
import com.mochipet.ui.theme.MochiAppTheme
import com.mochipet.ui.theme.MochiColors
import com.mochipet.viewmodel.MochiViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialTab = if (intent?.getStringExtra("open_tab") == "chat") 1 else 0
        setContent {
            MochiAppTheme {
                MochiMainScreen(initialTab = initialTab)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MochiMainScreen(
    initialTab: Int = 0,
    vm: MochiViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by vm.uiState.collectAsState()

    var selectedTab by remember { mutableIntStateOf(initialTab) }
    var showAccountDialog by remember { mutableStateOf(false) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            vm.startVoiceInput()
        }
    }

    fun toggleVoiceWithPermission() {
        if (state.isListening) {
            vm.stopVoiceInput()
            return
        }
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            vm.startVoiceInput()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    if (showAccountDialog) {
        AlertDialog(
            onDismissRequest = { if (!state.authBusy) showAccountDialog = false },
            confirmButton = {
                TextButton(
                    onClick = { showAccountDialog = false },
                    enabled = !state.authBusy,
                ) { Text("Close") }
            },
            text = {
                FirebaseAccountCard(
                    user = state.authUser,
                    busy = state.authBusy,
                    errorMessage = state.authError,
                    onEmailSignIn = { email, pwd ->
                        vm.signInWithEmail(email, pwd) { showAccountDialog = false }
                    },
                    onEmailSignUp = { email, pwd, name ->
                        vm.signUpWithEmail(email, pwd, name) { showAccountDialog = false }
                    },
                    onGoogleSignIn = {
                        vm.signInWithGoogle(context) { showAccountDialog = false }
                    },
                    onPasswordReset = { vm.sendPasswordReset(it) },
                    onSyncNow = { vm.triggerSyncNow() },
                    onSignOut = {
                        vm.signOut(context) { showAccountDialog = false }
                    },
                )
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("${state.petState.petName} AI Pet 🐾", fontWeight = FontWeight.Bold)
                        Text(
                            text = "${state.petState.emotions.primaryEmotion.emoji} ${state.petState.emotions.primaryEmotion.label} • Lv.${state.petState.level}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MochiColors.TextMuted,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showAccountDialog = true }) {
                        Icon(
                            imageVector = if (state.authUser != null) Icons.Default.CloudDone else Icons.Default.AccountCircle,
                            contentDescription = "Firebase Account",
                            tint = if (state.authUser != null) MochiColors.Success else MochiColors.Primary,
                        )
                    }
                    IconButton(onClick = { vm.triggerSyncNow() }) {
                        Icon(Icons.Default.Sync, contentDescription = "Sync")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Pets, contentDescription = null) },
                    label = { Text("Pet") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                    label = { Text("Chat") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                    label = { Text("Growth") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Style, contentDescription = null) },
                    label = { Text("Packs") },
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            state.rewardBanner?.let { reward ->
                Surface(
                    color = MochiColors.Primary.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = reward,
                        color = MochiColors.Primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            state.statusBanner?.let { banner ->
                val bannerColor = when {
                    banner.contains("error", ignoreCase = true) || banner.contains("failed", ignoreCase = true) -> MochiColors.Error
                    banner.contains("offline", ignoreCase = true) || banner.contains("permission", ignoreCase = true) || banner.contains("paused", ignoreCase = true) -> MochiColors.Warning
                    banner.contains("saved", ignoreCase = true) || banner.contains("synced", ignoreCase = true) || banner.contains("connected", ignoreCase = true) || banner.contains("enabled", ignoreCase = true) -> MochiColors.Success
                    else -> MochiColors.TextPrimary
                }
                Surface(
                    color = MochiColors.SurfaceSoft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = banner,
                        color = bannerColor,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            when (selectedTab) {
                0 -> HomeScreen(
                    petState = state.petState,
                    activePack = state.activePack,
                    previewAction = state.previewAction,
                    overlayActive = state.overlayActive,
                    isListening = state.isListening,
                    onToggleOverlay = { vm.toggleOverlay(it, context) },
                    onActivityTrigger = { vm.performActivity(it) },
                    onVoiceTalkToggle = { toggleVoiceWithPermission() },
                )

                1 -> ChatScreen(
                    messages = state.messages,
                    petName = state.petState.petName,
                    isThinking = state.isThinking,
                    isListening = state.isListening,
                    isSpeaking = state.isSpeaking,
                    partialTranscript = state.partialTranscript,
                    lastProvider = state.lastProvider,
                    onSend = { vm.sendChatMessage(it) },
                    onToggleVoiceInput = { toggleVoiceWithPermission() },
                    onSpeakMessage = { vm.speakText(it) },
                    onStopSpeaking = { vm.stopSpeaking() },
                )

                2 -> GrowthScreen(
                    petState = state.petState,
                    memories = state.memories,
                    onAddMemory = { fact, category -> vm.addManualMemory(fact, category) },
                    onDeleteMemory = { vm.deleteMemory(it) },
                )

                3 -> PacksScreen(
                    packs = state.petPacks,
                    activePetId = state.petState.activePetId,
                    onSelectPack = { vm.selectPetPack(it) },
                    onImportZip = { vm.importPetZip(it) },
                )

                4 -> SettingsScreen(
                    settings = state.settings,
                    authUser = state.authUser,
                    authBusy = state.authBusy,
                    authError = state.authError,
                    onEmailSignIn = { email, pwd -> vm.signInWithEmail(email, pwd) },
                    onEmailSignUp = { email, pwd, name -> vm.signUpWithEmail(email, pwd, name) },
                    onGoogleSignIn = { vm.signInWithGoogle(context) },
                    onPasswordReset = { vm.sendPasswordReset(it) },
                    onSyncNow = { vm.triggerSyncNow() },
                    onSignOut = { vm.signOut(context) },
                    onSave = { vm.saveSettings(it) },
                )
            }
        }
    }
}
