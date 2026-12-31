package com.mochipet

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.ai.HybridAiEngine
import com.mochipet.data.PetStore
import com.mochipet.model.*
import com.mochipet.overlay.PetOverlayService
import com.mochipet.sprite.SpriteSheetRenderer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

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

@Composable
fun MochiAppTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = MochiColors.Primary,
        onPrimary = MochiColors.Surface,
        secondary = MochiColors.TextMuted,
        tertiary = MochiColors.Blossom,
        background = MochiColors.Background,
        onBackground = MochiColors.TextPrimary,
        surface = MochiColors.Surface,
        onSurface = MochiColors.TextPrimary,
        surfaceVariant = MochiColors.SurfaceSoft,
        onSurfaceVariant = MochiColors.TextPrimary,
        error = MochiColors.Error,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

object MochiColors {
    val Primary = Color(0xFFD96C8A)
    val PrimaryHover = Color(0xFFC25775)
    val Blossom = Color(0xFFF2B8C1)
    val Peach = Color(0xFFE8B7A8)
    val Background = Color(0xFFFFFAF7)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceSoft = Color(0xFFFFF0EC)
    val TextPrimary = Color(0xFF493642)
    val TextMuted = Color(0xFF8B6571)
    val Success = Color(0xFF5FA882)
    val Warning = Color(0xFFE09F5A)
    val Error = Color(0xFFD65A65)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MochiMainScreen(initialTab: Int = 0) {
    val context = LocalContext.current
    val store = remember { PetStore(context) }
    val aiEngine = remember { HybridAiEngine() }
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(initialTab) }
    var petState by remember { mutableStateOf(store.loadState()) }
    var settings by remember { mutableStateOf(store.loadSettings()) }
    var messages by remember { mutableStateOf(store.loadMessages()) }
    var memories by remember { mutableStateOf(store.loadMemories()) }
    var petPacks by remember { mutableStateOf(store.listPetPacks()) }
    var overlayActive by remember { mutableStateOf(PetOverlayService.isServiceRunning) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    fun startOrStopOverlay(enable: Boolean) {
        if (enable) {
            if (!Settings.canDrawOverlays(context)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                )
                context.startActivity(intent)
                statusBanner = "කරුණාකර 'Display over other apps' අවසරය ලබා දී නැවත උත්සාහ කරන්න."
                return
            }
            val svc = Intent(context, PetOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc)
            } else {
                context.startService(svc)
            }
            overlayActive = true
            statusBanner = "Mochi Floating Overlay සක්‍රීය කළා! 🐾"
        } else {
            context.stopService(Intent(context, PetOverlayService::class.java))
            overlayActive = false
            statusBanner = "Floating Overlay නතර කළා."
        }
    }

    fun triggerSyncNow() {
        scope.launch {
            statusBanner = "Cloud Sync වෙමින් පවතී..."
            val snap = aiEngine.pullSync(settings)
            if (snap != null) {
                snap.state?.let {
                    petState = it
                    store.saveState(it)
                }
                if (snap.messages.isNotEmpty()) {
                    messages = (messages + snap.messages).distinctBy { it.id }.sortedBy { it.createdAt }
                    store.saveMessages(messages)
                }
                if (snap.memories.isNotEmpty()) {
                    memories = snap.memories
                    store.saveMemories(memories)
                }
                statusBanner = "Cloud Sync සාර්ථකයි! ✨"
            } else {
                statusBanner = "Sync Server වින්‍යාස කර නැත හෝ offline (Local mode ක්‍රියාත්මකයි)."
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${petState.petName} AI Pet 🐾", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { triggerSyncNow() }) {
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
                    icon = { Icon(Icons.Default.Style, contentDescription = null) },
                    label = { Text("Packs") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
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
            statusBanner?.let { banner ->
                val bannerColor = when {
                    banner.contains("දෝෂය") || banner.contains("error", ignoreCase = true) -> MochiColors.Error
                    banner.contains("offline", ignoreCase = true) || banner.contains("අවසරය") || banner.contains("නතර කළා") -> MochiColors.Warning
                    banner.contains("සාර්ථක") || banner.contains("සුරකින") || banner.contains("සක්‍රීය") || banner.contains("තෝරා ගත්තා") -> MochiColors.Success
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
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            when (selectedTab) {
                0 -> PetHomeTab(
                    petState = petState,
                    overlayActive = overlayActive,
                    onToggleOverlay = { startOrStopOverlay(it) },
                    onQuickAction = { action, mood, bubble ->
                        val updated = petState.copy(
                            mood = mood,
                            affection = (petState.affection + 2).coerceAtMost(100),
                            energy = if (mood == "sleepy") 100 else (petState.energy - 1).coerceAtLeast(10),
                            updatedAt = System.currentTimeMillis(),
                        )
                        petState = updated
                        store.saveState(updated)
                        if (overlayActive) {
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    this.action = PetOverlayService.ACTION_REACT
                                    putExtra(PetOverlayService.EXTRA_PET_ACTION, action.name)
                                    putExtra(PetOverlayService.EXTRA_BUBBLE, bubble)
                                },
                            )
                        }
                        scope.launch { aiEngine.pushState(updated, settings) }
                    },
                )

                1 -> ChatTab(
                    messages = messages,
                    petName = petState.petName,
                    onSend = { text ->
                        val userMsg = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = "user",
                            content = text,
                            deviceId = store.getDeviceId(),
                        )
                        messages = messages + userMsg
                        store.saveMessages(messages)
                        scope.launch {
                            val reply = aiEngine.sendMessage(text, petState.petName, settings, store.getDeviceId())
                            messages = messages + reply.assistantMessage
                            store.saveMessages(messages)
                            petState = petState.copy(
                                mood = reply.newMood,
                                affection = (petState.affection + 1).coerceAtMost(100),
                                updatedAt = System.currentTimeMillis(),
                            )
                            store.saveState(petState)
                            if (overlayActive) {
                                context.startService(
                                    Intent(context, PetOverlayService::class.java).apply {
                                        this.action = PetOverlayService.ACTION_REACT
                                        putExtra(PetOverlayService.EXTRA_PET_ACTION, PetAction.WAVE.name)
                                        putExtra(PetOverlayService.EXTRA_BUBBLE, reply.assistantMessage.content)
                                    },
                                )
                            }
                        }
                    },
                )

                2 -> PetPacksTab(
                    packs = petPacks,
                    activePetId = petState.activePetId,
                    onSelectPack = { pack ->
                        petState = petState.copy(activePetId = pack.id, updatedAt = System.currentTimeMillis())
                        store.saveState(petState)
                        if (overlayActive) {
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    action = PetOverlayService.ACTION_RELOAD
                                },
                            )
                        }
                        scope.launch { aiEngine.pushState(petState, settings) }
                        statusBanner = "${pack.displayName} තෝරා ගත්තා!"
                    },
                    onImportZip = { uri ->
                        store.importPetZip(uri).fold(
                            onSuccess = { imported ->
                                petPacks = store.listPetPacks()
                                statusBanner = "${imported.displayName} සාර්ථකව import කළා!"
                            },
                            onFailure = { err ->
                                statusBanner = "Import දෝෂය: ${err.message}"
                            },
                        )
                    },
                )

                3 -> SettingsTab(
                    settings = settings,
                    memories = memories,
                    onSave = { updated ->
                        settings = updated
                        store.saveSettings(updated)
                        if (overlayActive) {
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    action = PetOverlayService.ACTION_RELOAD
                                },
                            )
                        }
                        statusBanner = "සැකසුම් සුරකින ලදී! ✅"
                    },
                )
            }
        }
    }
}

@Composable
fun PetHomeTab(
    petState: PetState,
    overlayActive: Boolean,
    onToggleOverlay: (Boolean) -> Unit,
    onQuickAction: (PetAction, String, String) -> Unit,
) {
    val context = LocalContext.current
    var previewAction by remember { mutableStateOf(PetAction.IDLE) }
    var frame by remember { mutableIntStateOf(0) }
    val renderer = remember(petState.activePetId) {
        SpriteSheetRenderer.loadForPet(context, petState.activePetId)
    }

    LaunchedEffect(petState.activePetId, previewAction) {
        while (true) {
            delay(150L)
            frame++
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val bmp = remember(renderer, previewAction, frame) {
                    renderer?.getFrameBitmap(previewAction, frame)
                }
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = petState.petName,
                        modifier = Modifier.size(160.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "${petState.petName} • Mood: ${petState.mood}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("⚡ Energy: ${petState.energy}%")
                    Text("💖 Affection: ${petState.affection}%")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Floating Pet Overlay", fontWeight = FontWeight.Bold)
                    Text(
                        "අනෙක් apps උඩ මෝචි පාවෙමින් සිටී",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = overlayActive, onCheckedChange = onToggleOverlay)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    previewAction = PetAction.WAVE
                    onQuickAction(PetAction.WAVE, "happy", "හෙලෝ! ฅ^•ﻌ•^ฅ")
                },
                modifier = Modifier.weight(1f),
            ) { Text("👋 Wave") }

            FilledTonalButton(
                onClick = {
                    previewAction = PetAction.JUMP
                    onQuickAction(PetAction.JUMP, "excited", "Yay! ✨")
                },
                modifier = Modifier.weight(1f),
            ) { Text("🐾 Jump") }

            FilledTonalButton(
                onClick = {
                    previewAction = PetAction.RUNNING
                    onQuickAction(PetAction.RUNNING, "working", "වැඩ කරමු! 💻")
                },
                modifier = Modifier.weight(1f),
            ) { Text("💻 Work") }
        }
    }
}

@Composable
fun ChatTab(
    messages: List<ChatMessage>,
    petName: String,
    onSend: (String) -> Unit,
) {
    var input by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        "$petName සමඟ සිංහලෙන් හෝ English වලින් කතා කරන්න! 🐾",
                        modifier = Modifier.padding(16.dp),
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
                        shape = RoundedCornerShape(16.dp),
                        color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.widthIn(max = 280.dp),
                    ) {
                        Text(
                            text = msg.content,
                            color = if (isUser) Color.White else Color(0xFF493642),
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("මෝචිට පණිවිඩයක් ලියන්න...") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        input = ""
                        onSend(text)
                    }
                },
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
fun PetPacksTab(
    packs: List<PetPackManifest>,
    activePetId: String,
    onSelectPack: (PetPackManifest) -> Unit,
    onImportZip: (Uri) -> Unit,
) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = { launcher.launch(arrayOf("application/zip", "*/*")) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.FileUpload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Import Antigravity Pet v3 (.zip)")
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(packs, key = { it.id }) { pack ->
                val isSelected = pack.id == activePetId
                Card(
                    onClick = { onSelectPack(pack) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pack.displayName, fontWeight = FontWeight.Bold)
                            Text(pack.description.ifBlank { pack.id }, style = MaterialTheme.typography.bodySmall)
                        }
                        if (isSelected) {
                            Icon(Icons.Default.CheckCircle, contentDescription = "Active", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsTab(
    settings: AppSettings,
    memories: List<PetMemory>,
    onSave: (AppSettings) -> Unit,
) {
    var syncUrl by remember(settings) { mutableStateOf(settings.syncServerUrl) }
    var syncToken by remember(settings) { mutableStateOf(settings.syncToken) }
    var ollamaUrl by remember(settings) { mutableStateOf(settings.ollamaUrl) }
    var autoWalk by remember(settings) { mutableStateOf(settings.autoWalk) }
    var showBubbles by remember(settings) { mutableStateOf(settings.showBubbles) }
    var scale by remember(settings) { mutableFloatStateOf(settings.overlayScale) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Cloudflare Sync & Hybrid AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = syncUrl,
            onValueChange = { syncUrl = it },
            label = { Text("Sync Worker URL (https://...workers.dev)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = syncToken,
            onValueChange = { syncToken = it },
            label = { Text("Sync Bearer Token") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = ollamaUrl,
            onValueChange = { ollamaUrl = it },
            label = { Text("Optional Ollama URL") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Text("Overlay Scale: ${"%.1f".format(scale)}x")
        Slider(value = scale, onValueChange = { scale = it }, valueRange = 0.6f..2.0f)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Auto-Walk Roaming")
            Switch(checked = autoWalk, onCheckedChange = { autoWalk = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Speech Bubbles")
            Switch(checked = showBubbles, onCheckedChange = { showBubbles = it })
        }

        Button(
            onClick = {
                onSave(
                    settings.copy(
                        syncServerUrl = syncUrl,
                        syncToken = syncToken,
                        ollamaUrl = ollamaUrl,
                        overlayScale = scale,
                        autoWalk = autoWalk,
                        showBubbles = showBubbles,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save Settings")
        }

        if (memories.isNotEmpty()) {
            HorizontalDivider()
            Text("Mochi's Memories (${memories.size})", fontWeight = FontWeight.Bold)
            memories.forEach { mem ->
                Text("• ${mem.fact}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
