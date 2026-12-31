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
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.ai.HybridAiEngine
import com.mochipet.data.PetStore
import com.mochipet.firebase.AuthUser
import com.mochipet.firebase.FirebaseAuthManager
import com.mochipet.firebase.FirestoreRepository
import com.mochipet.model.*
import com.mochipet.overlay.ActivityMapper
import com.mochipet.overlay.AppUsageMonitor
import com.mochipet.overlay.PetOverlayService
import com.mochipet.sprite.SpriteSheetMath
import com.mochipet.sprite.SpriteSheetRenderer
import com.mochipet.ui.FirebaseAccountCard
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

private fun parseThemeColor(hex: String): Color {
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }
        .getOrDefault(MochiColors.Blossom)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MochiMainScreen(initialTab: Int = 0) {
    val context = LocalContext.current
    val store = remember { PetStore(context) }
    val aiEngine = remember { HybridAiEngine() }
    val authManager = remember { FirebaseAuthManager() }
    val firestoreRepo = remember { FirestoreRepository() }
    val scope = rememberCoroutineScope()

    val authUser by authManager.observeAuthState().collectAsState(initial = authManager.currentUser)
    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var showAccountDialog by remember { mutableStateOf(false) }

    var selectedTab by remember { mutableIntStateOf(initialTab) }
    var petState by remember { mutableStateOf(store.loadState()) }
    var settings by remember { mutableStateOf(store.loadSettings()) }
    var messages by remember { mutableStateOf(store.loadMessages()) }
    var memories by remember { mutableStateOf(store.loadMemories()) }
    var petPacks by remember { mutableStateOf(store.listPetPacks()) }
    var overlayActive by remember { mutableStateOf(PetOverlayService.isServiceRunning) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var actionSeed by remember { mutableIntStateOf(0) }

    val activePack = remember(petPacks, petState.activePetId) {
        petPacks.firstOrNull { it.id == petState.activePetId } ?: store.getPetPack(petState.activePetId)
    }

    suspend fun syncWithFirestore(user: AuthUser, announce: Boolean = false) {
        firestoreRepo.ensureUserProfile(user)
        val snapResult = firestoreRepo.pullFullSnapshot(user.uid)
        snapResult.onSuccess { snap ->
            val remoteState = snap.state
            if (remoteState != null && remoteState.updatedAt > petState.updatedAt) {
                petState = remoteState
                store.saveState(remoteState)
            } else {
                firestoreRepo.pushPetState(user.uid, petState)
            }

            val remoteMsgIds = snap.messages.map { it.id }.toSet()
            val localOnlyMsgs = messages.filter { it.id !in remoteMsgIds }
            if (localOnlyMsgs.isNotEmpty()) {
                firestoreRepo.saveMessagesBatch(user.uid, localOnlyMsgs)
            }
            if (snap.messages.isNotEmpty()) {
                messages = (messages + snap.messages).distinctBy { it.id }.sortedBy { it.createdAt }
                store.saveMessages(messages)
            }

            if (snap.memories.isNotEmpty()) {
                memories = (memories + snap.memories)
                    .distinctBy { it.id }
                    .sortedByDescending { it.updatedAt }
                store.saveMemories(memories)
            }
            if (announce) {
                statusBanner = "Firebase Firestore Sync සාර්ථකයි! ✨"
            }
        }.onFailure { err ->
            if (announce) {
                statusBanner = "Firestore Sync දෝෂය: ${err.localizedMessage ?: "Offline"}"
            }
        }
    }

    LaunchedEffect(authUser?.uid) {
        val user = authUser ?: return@LaunchedEffect
        syncWithFirestore(user, announce = false)
        firestoreRepo.observePetState(user.uid).collect { remote ->
            if (remote != null && remote.updatedAt > petState.updatedAt) {
                petState = remote
                store.saveState(remote)
            }
        }
    }

    fun handleEmailSignIn(email: String, password: String) {
        scope.launch {
            authBusy = true
            authError = null
            authManager.signInWithEmail(email, password).fold(
                onSuccess = { signedIn ->
                    showAccountDialog = false
                    statusBanner = "ආයුබෝවන් ${signedIn.label}! Firebase සම්බන්ධ විය ✨"
                },
                onFailure = { err ->
                    authError = err.localizedMessage ?: "Sign-in දෝෂයකි."
                },
            )
            authBusy = false
        }
    }

    fun handleEmailSignUp(email: String, password: String, displayName: String) {
        scope.launch {
            authBusy = true
            authError = null
            authManager.signUpWithEmail(email, password, displayName).fold(
                onSuccess = { created ->
                    showAccountDialog = false
                    statusBanner = "ගිණුම සාර්ථකව සාදන ලදී! (${created.label}) ✨"
                },
                onFailure = { err ->
                    authError = err.localizedMessage ?: "ගිණුම සෑදීමේ දෝෂයකි."
                },
            )
            authBusy = false
        }
    }

    fun handleGoogleSignIn() {
        scope.launch {
            authBusy = true
            authError = null
            authManager.signInWithGoogle(context).fold(
                onSuccess = { signedIn ->
                    showAccountDialog = false
                    statusBanner = "Google Sign-In සාර්ථකයි! (${signedIn.label}) ✨"
                },
                onFailure = { err ->
                    authError = err.localizedMessage ?: "Google Sign-In දෝෂයකි."
                },
            )
            authBusy = false
        }
    }

    fun handlePasswordReset(email: String) {
        scope.launch {
            authBusy = true
            authError = null
            authManager.sendPasswordReset(email).fold(
                onSuccess = {
                    statusBanner = "Password reset email යවන ලදී! ✅"
                },
                onFailure = { err ->
                    authError = err.localizedMessage ?: "Reset email යැවීමේ දෝෂයකි."
                },
            )
            authBusy = false
        }
    }

    fun handleSignOut() {
        scope.launch {
            authBusy = true
            authError = null
            authManager.signOut(context)
            showAccountDialog = false
            statusBanner = "Firebase ගිණුමෙන් Sign out විය."
            authBusy = false
        }
    }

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
            statusBanner = "${petState.petName} Floating Overlay සක්‍රීය කළා! 🐾"
        } else {
            context.stopService(Intent(context, PetOverlayService::class.java))
            overlayActive = false
            statusBanner = "Floating Overlay නතර කළා."
        }
    }

    fun triggerSyncNow() {
        scope.launch {
            val signedIn = authUser
            if (signedIn != null) {
                statusBanner = "Firebase Firestore Sync වෙමින් පවතී..."
                syncWithFirestore(signedIn, announce = true)
                return@launch
            }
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
                statusBanner = "Cloud Sync සඳහා Firebase ගිණුමට Sign In වන්න (Account අයිකනය ඔබන්න)."
            }
        }
    }

    if (showAccountDialog) {
        AlertDialog(
            onDismissRequest = { if (!authBusy) showAccountDialog = false },
            confirmButton = {
                TextButton(
                    onClick = { showAccountDialog = false },
                    enabled = !authBusy,
                ) { Text("Close") }
            },
            text = {
                FirebaseAccountCard(
                    user = authUser,
                    busy = authBusy,
                    errorMessage = authError,
                    onEmailSignIn = ::handleEmailSignIn,
                    onEmailSignUp = ::handleEmailSignUp,
                    onGoogleSignIn = ::handleGoogleSignIn,
                    onPasswordReset = ::handlePasswordReset,
                    onSyncNow = { triggerSyncNow() },
                    onSignOut = ::handleSignOut,
                )
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${petState.petName} AI Pet 🐾", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { showAccountDialog = true }) {
                        Icon(
                            imageVector = if (authUser != null) Icons.Default.CloudDone else Icons.Default.AccountCircle,
                            contentDescription = "Firebase Account",
                            tint = if (authUser != null) MochiColors.Success else MochiColors.Primary,
                        )
                    }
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
                    label = { Text("Packs (${petPacks.size})") },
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
                    activePack = activePack,
                    overlayActive = overlayActive,
                    onToggleOverlay = { startOrStopOverlay(it) },
                    onActivityTrigger = { trigger ->
                        val outcome = ActivityMapper.reactionFor(trigger, activePack, seed = actionSeed++)
                        val updated = petState.copy(
                            mood = outcome.mood,
                            affection = (petState.affection + outcome.affectionDelta).coerceIn(0, 100),
                            energy = (petState.energy + outcome.energyDelta).coerceIn(5, 100),
                            updatedAt = System.currentTimeMillis(),
                        )
                        petState = updated
                        store.saveState(updated)
                        statusBanner = "${activePack.shortName}: ${outcome.bubble}"
                        if (overlayActive) {
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    action = PetOverlayService.ACTION_REACT
                                    putExtra(PetOverlayService.EXTRA_PET_ACTION, outcome.action.name)
                                    putExtra(PetOverlayService.EXTRA_BUBBLE, outcome.bubble)
                                },
                            )
                        }
                        scope.launch {
                            authUser?.uid?.let { uid -> firestoreRepo.pushPetState(uid, updated) }
                            aiEngine.pushState(updated, settings)
                        }
                        outcome.action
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
                        if (overlayActive) {
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    action = PetOverlayService.ACTION_REACT
                                    putExtra(PetOverlayService.EXTRA_PET_ACTION, PetAction.RUNNING.name)
                                    putExtra(PetOverlayService.EXTRA_BUBBLE, "Thinking... ✨")
                                },
                            )
                        }
                        scope.launch {
                            authUser?.uid?.let { uid -> firestoreRepo.saveMessage(uid, userMsg) }
                            val reply = aiEngine.sendMessage(text, petState.petName, settings, store.getDeviceId(), activePack)
                            messages = messages + reply.assistantMessage
                            store.saveMessages(messages)
                            val updatedPetState = petState.copy(
                                mood = reply.newMood,
                                affection = (petState.affection + 1).coerceAtMost(100),
                                updatedAt = System.currentTimeMillis(),
                            )
                            petState = updatedPetState
                            store.saveState(updatedPetState)
                            authUser?.uid?.let { uid ->
                                firestoreRepo.saveMessage(uid, reply.assistantMessage)
                                firestoreRepo.pushPetState(uid, updatedPetState)
                            }
                            if (overlayActive) {
                                val reactAction = SpriteSheetMath.actionForMood(reply.newMood)
                                context.startService(
                                    Intent(context, PetOverlayService::class.java).apply {
                                        action = PetOverlayService.ACTION_REACT
                                        putExtra(PetOverlayService.EXTRA_PET_ACTION, reactAction.name)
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
                        petState = petState.copy(
                            activePetId = pack.id,
                            petName = pack.shortName,
                            mood = "happy",
                            updatedAt = System.currentTimeMillis(),
                        )
                        store.saveState(petState)
                        if (overlayActive) {
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    action = PetOverlayService.ACTION_RELOAD
                                },
                            )
                            context.startService(
                                Intent(context, PetOverlayService::class.java).apply {
                                    action = PetOverlayService.ACTION_REACT
                                    putExtra(PetOverlayService.EXTRA_PET_ACTION, PetAction.WAVE.name)
                                    putExtra(PetOverlayService.EXTRA_BUBBLE, "Hi! I'm ${pack.shortName}! ✨")
                                },
                            )
                        }
                        scope.launch {
                            authUser?.uid?.let { uid -> firestoreRepo.pushPetState(uid, petState) }
                            aiEngine.pushState(petState, settings)
                        }
                        statusBanner = "${pack.displayName} තෝරා ගත්තා! ✨"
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
                    authUser = authUser,
                    authBusy = authBusy,
                    authError = authError,
                    onEmailSignIn = ::handleEmailSignIn,
                    onEmailSignUp = ::handleEmailSignUp,
                    onGoogleSignIn = ::handleGoogleSignIn,
                    onPasswordReset = ::handlePasswordReset,
                    onSyncNow = { triggerSyncNow() },
                    onSignOut = ::handleSignOut,
                    onAddMemory = { fact ->
                        val clean = fact.trim().take(300)
                        if (clean.isNotEmpty()) {
                            val mem = PetMemory(
                                id = UUID.randomUUID().toString(),
                                fact = clean,
                                category = "user",
                                updatedAt = System.currentTimeMillis(),
                            )
                            memories = listOf(mem) + memories
                            store.saveMemories(memories)
                            scope.launch {
                                authUser?.uid?.let { uid -> firestoreRepo.saveMemory(uid, mem) }
                            }
                            statusBanner = "Memory සුරකින ලදී! ✨"
                        }
                    },
                    onDeleteMemory = { memId ->
                        memories = memories.filterNot { it.id == memId }
                        store.saveMemories(memories)
                        scope.launch {
                            authUser?.uid?.let { uid -> firestoreRepo.deleteMemory(uid, memId) }
                        }
                    },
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
    activePack: PetPackManifest,
    overlayActive: Boolean,
    onToggleOverlay: (Boolean) -> Unit,
    onActivityTrigger: (ActivityTrigger) -> PetAction,
) {
    val context = LocalContext.current
    var previewAction by remember(activePack.id) { mutableStateOf(PetAction.IDLE) }
    var frame by remember { mutableIntStateOf(0) }
    var lookOffset by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    val renderer = remember(activePack.id) {
        SpriteSheetRenderer.loadForPet(context, activePack.id)
    }
    DisposableEffect(renderer) {
        onDispose { renderer?.recycle() }
    }

    LaunchedEffect(activePack.id, previewAction) {
        while (true) {
            delay(145L)
            frame++
        }
    }

    val accent = remember(activePack.themeColor) { parseThemeColor(activePack.themeColor) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Interactive Preview Card with 16-way look tracking
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.5.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                .pointerInput(activePack.id) {
                    detectTapGestures(
                        onTap = {
                            lookOffset = null
                            previewAction = onActivityTrigger(ActivityTrigger.TAP)
                        },
                    )
                }
                .pointerInput(activePack.id) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            lookOffset = Pair(offset.x - size.width / 2f, offset.y - size.height / 2f)
                        },
                        onDrag = { change, _ ->
                            lookOffset = Pair(
                                change.position.x - size.width / 2f,
                                change.position.y - size.height / 2f,
                            )
                        },
                        onDragEnd = { lookOffset = null },
                        onDragCancel = { lookOffset = null },
                    )
                },
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                    Text(
                        activePack.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MochiColors.TextMuted,
                    )
                }
                Spacer(Modifier.height(6.dp))
                val currentLook = lookOffset
                val bmp = remember(renderer, previewAction, frame, currentLook) {
                    if (currentLook != null) {
                        renderer?.getLookFrameBitmap(currentLook.first, currentLook.second)
                    } else {
                        renderer?.getFrameBitmap(previewAction, frame)
                    }
                }
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = petState.petName,
                        modifier = Modifier.size(156.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "${petState.petName} • Mood: ${petState.mood}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "ඇඟිල්ල ගෙනියන්න — ඇස් හැරී බලනවා • Tap කරන්න",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("⚡ Energy: ${petState.energy}%", fontWeight = FontWeight.Medium)
                    Text("💖 Affection: ${petState.affection}%", fontWeight = FontWeight.Medium)
                }
            }
        }

        // Overlay Toggle Card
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
                        "Tap: greet • 3x Tap: pet • Shake: dizzy • Hold: care menu",
                        style = MaterialTheme.typography.bodySmall,
                        color = MochiColors.TextMuted,
                    )
                }
                Switch(checked = overlayActive, onCheckedChange = onToggleOverlay)
            }
        }

        // 2x3 Care & Action Studio
        Text(
            "Care & Action Studio",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Start),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { previewAction = onActivityTrigger(ActivityTrigger.FEED) },
                modifier = Modifier.weight(1f),
            ) { Text("🍙 Feed") }

            FilledTonalButton(
                onClick = { previewAction = onActivityTrigger(ActivityTrigger.PLAY) },
                modifier = Modifier.weight(1f),
            ) { Text("🎾 Play") }

            FilledTonalButton(
                onClick = { previewAction = onActivityTrigger(ActivityTrigger.WORK) },
                modifier = Modifier.weight(1f),
            ) { Text("💻 Work") }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { previewAction = onActivityTrigger(ActivityTrigger.CELEBRATE) },
                modifier = Modifier.weight(1f),
            ) { Text("🎉 Party") }

            FilledTonalButton(
                onClick = { previewAction = onActivityTrigger(ActivityTrigger.SLEEP) },
                modifier = Modifier.weight(1f),
            ) { Text("💤 Rest") }

            FilledTonalButton(
                onClick = { previewAction = onActivityTrigger(ActivityTrigger.SHAKE_DIZZY) },
                modifier = Modifier.weight(1f),
            ) { Text("😵 Dizzy") }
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
                            color = if (isUser) Color.White else MochiColors.TextPrimary,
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
                placeholder = { Text("$petName ට පණිවිඩයක් ලියන්න...") },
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
    val context = LocalContext.current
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

        Text(
            "Built-in & Custom Companions (${packs.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(packs, key = { it.id }) { pack ->
                val isSelected = pack.id == activePetId
                val accent = remember(pack.themeColor) { parseThemeColor(pack.themeColor) }
                val thumb = remember(pack.id) {
                    SpriteSheetRenderer.loadPreviewThumbnail(context, pack.id)
                }

                Card(
                    onClick = { onSelectPack(pack) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) accent else MochiColors.Blossom.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(14.dp),
                        ),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb.asImageBitmap(),
                                    contentDescription = pack.displayName,
                                    modifier = Modifier.size(54.dp),
                                )
                            } else {
                                Icon(Icons.Default.Pets, contentDescription = null, tint = accent)
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(accent),
                                )
                                Text(pack.displayName, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                pack.description.ifBlank { pack.id },
                                style = MaterialTheme.typography.bodySmall,
                                color = MochiColors.TextMuted,
                            )
                            Text(
                                "Species: ${pack.species} • Speed: ${pack.walkSpeed}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MochiColors.TextMuted,
                            )
                        }
                        if (isSelected) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = "Active",
                                tint = MaterialTheme.colorScheme.primary,
                            )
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
    authUser: AuthUser?,
    authBusy: Boolean,
    authError: String?,
    onEmailSignIn: (String, String) -> Unit,
    onEmailSignUp: (String, String, String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onPasswordReset: (String) -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onSave: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    var syncUrl by remember(settings) { mutableStateOf(settings.syncServerUrl) }
    var syncToken by remember(settings) { mutableStateOf(settings.syncToken) }
    var ollamaUrl by remember(settings) { mutableStateOf(settings.ollamaUrl) }
    var autoWalk by remember(settings) { mutableStateOf(settings.autoWalk) }
    var showBubbles by remember(settings) { mutableStateOf(settings.showBubbles) }
    var deviceEvents by remember(settings) { mutableStateOf(settings.deviceEventReactions) }
    var appAware by remember(settings) { mutableStateOf(settings.appAwareReactions) }
    var scale by remember(settings) { mutableFloatStateOf(settings.overlayScale) }
    var usageGranted by remember { mutableStateOf(AppUsageMonitor.hasUsageAccess(context)) }
    var newMemoryText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FirebaseAccountCard(
            user = authUser,
            busy = authBusy,
            errorMessage = authError,
            onEmailSignIn = onEmailSignIn,
            onEmailSignUp = onEmailSignUp,
            onGoogleSignIn = onGoogleSignIn,
            onPasswordReset = onPasswordReset,
            onSyncNow = onSyncNow,
            onSignOut = onSignOut,
        )

        HorizontalDivider()
        Text("Activity & Device Reactions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Device Event Reactions", fontWeight = FontWeight.Medium)
                Text(
                    "Charger, Low Battery, Screen Unlock, Music & Wi-Fi",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )
            }
            Switch(checked = deviceEvents, onCheckedChange = { deviceEvents = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("App-Aware Reactions (Optional)", fontWeight = FontWeight.Medium)
                Text(
                    "Coding, Music/Video, Chat & Game apps වලට අනුව react වේ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )
            }
            Switch(
                checked = appAware,
                onCheckedChange = { enabled ->
                    usageGranted = AppUsageMonitor.hasUsageAccess(context)
                    appAware = enabled
                },
            )
        }

        if (appAware) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (usageGranted) "Usage Access: ලබා දී ඇත ✅" else "Usage Access අවසරය අවශ්‍යයි",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (usageGranted) MochiColors.Success else MochiColors.Warning,
                )
                FilledTonalButton(
                    onClick = {
                        AppUsageMonitor.openUsageAccessSettings(context)
                        usageGranted = AppUsageMonitor.hasUsageAccess(context)
                    },
                ) {
                    Text(if (usageGranted) "Refresh" else "Grant Access")
                }
            }
        }

        HorizontalDivider()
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
                        deviceEventReactions = deviceEvents,
                        appAwareReactions = appAware,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save Settings")
        }

        HorizontalDivider()
        Text("Memories (${memories.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newMemoryText,
                onValueChange = { newMemoryText = it },
                label = { Text("Add a memory for Mochi") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            FilledTonalButton(
                onClick = {
                    if (newMemoryText.isNotBlank()) {
                        onAddMemory(newMemoryText)
                        newMemoryText = ""
                    }
                },
            ) {
                Text("Add")
            }
        }
        memories.forEach { mem ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "• ${mem.fact}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onDeleteMemory(mem.id) }) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete memory",
                        tint = MochiColors.TextMuted,
                    )
                }
            }
        }
    }
}
