package com.mochipet.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mochipet.MochiApplication
import com.mochipet.emotion.EmotionEngine
import com.mochipet.firebase.AuthUser
import com.mochipet.gamification.GamificationAction
import com.mochipet.gamification.GamificationEngine
import com.mochipet.gamification.GamificationReward
import com.mochipet.memory.MemoryManager
import com.mochipet.model.*
import com.mochipet.overlay.ActivityMapper
import com.mochipet.overlay.PetOverlayService
import com.mochipet.sprite.SpriteSheetMath
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class MochiUiState(
    val petState: PetState = PetState(),
    val settings: AppSettings = AppSettings(),
    val messages: List<ChatMessage> = emptyList(),
    val memories: List<PetMemory> = emptyList(),
    val petPacks: List<PetPackManifest> = emptyList(),
    val activePack: PetPackManifest = PetPackManifest(id = "mochi-cat", displayName = "Mochi Cat", shortName = "Mochi", species = "cat"),
    val overlayActive: Boolean = false,
    val authUser: AuthUser? = null,
    val authBusy: Boolean = false,
    val authError: String? = null,
    val isThinking: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val partialTranscript: String = "",
    val lastProvider: String = "firebase-ai",
    val previewAction: PetAction = PetAction.IDLE,
    val statusBanner: String? = null,
    val rewardBanner: String? = null,
)

class MochiViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val container = (application as MochiApplication).container
    private val store = container.store
    private val brain = container.companionBrain
    private val legacyAi = container.hybridAiEngine
    private val authManager = container.authManager
    private val firestoreRepo = container.firestoreRepo
    private val voiceManager = container.voiceManager

    private val _uiState = MutableStateFlow(loadInitialUiState())
    val uiState: StateFlow<MochiUiState> = _uiState.asStateFlow()

    private var actionSeed = 0
    private var remoteObserverJob: Job? = null

    init {
        observeAuthAndVoice()
    }

    private fun loadInitialUiState(): MochiUiState {
        val rawState = store.loadState()
        val decayedEmotions = EmotionEngine.applyTimeDecay(rawState.emotions, System.currentTimeMillis())
        val decayedState = rawState.copy(
            mood = decayedEmotions.primaryEmotion.wireKey,
            energy = decayedEmotions.energy,
            affection = decayedEmotions.affection,
            emotions = decayedEmotions,
        )
        store.saveState(decayedState)

        val packs = store.listPetPacks()
        val activePack = packs.firstOrNull { it.id == decayedState.activePetId } ?: store.getPetPack(decayedState.activePetId)

        return MochiUiState(
            petState = decayedState,
            settings = store.loadSettings(),
            messages = store.loadMessages(),
            memories = store.loadMemories(),
            petPacks = packs,
            activePack = activePack,
            overlayActive = PetOverlayService.isServiceRunning,
            authUser = runCatching { authManager.currentUser }.getOrNull(),
        )
    }

    private fun observeAuthAndVoice() {
        viewModelScope.launch {
            runCatching {
                authManager.observeAuthState().collect { user ->
                    _uiState.update { it.copy(authUser = user) }
                    remoteObserverJob?.cancel()
                    if (user != null) {
                        syncWithFirestore(user, announce = false)
                        remoteObserverJob = viewModelScope.launch {
                            firestoreRepo.observePetState(user.uid).collect { remote ->
                                val current = _uiState.value.petState
                                if (remote != null && remote.updatedAt > current.updatedAt) {
                                    store.saveState(remote)
                                    val pack = _uiState.value.petPacks.firstOrNull { it.id == remote.activePetId }
                                        ?: store.getPetPack(remote.activePetId)
                                    _uiState.update { it.copy(petState = remote, activePack = pack) }
                                }
                            }
                        }
                    }
                }
            }
        }

        viewModelScope.launch {
            voiceManager.isListening.collect { listening ->
                _uiState.update { it.copy(isListening = listening) }
            }
        }
        viewModelScope.launch {
            voiceManager.isSpeaking.collect { speaking ->
                _uiState.update { it.copy(isSpeaking = speaking) }
            }
        }
        viewModelScope.launch {
            voiceManager.partialTranscript.collect { partial ->
                _uiState.update { it.copy(partialTranscript = partial) }
            }
        }
    }

    fun dismissBanners() {
        _uiState.update { it.copy(statusBanner = null, rewardBanner = null) }
    }

    fun toggleOverlay(enable: Boolean, activityContext: Context) {
        if (enable) {
            if (!Settings.canDrawOverlays(activityContext)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${activityContext.packageName}"),
                )
                activityContext.startActivity(intent)
                _uiState.update {
                    it.copy(statusBanner = "Please enable 'Display over other apps' permission and try again.")
                }
                return
            }
            val svc = Intent(appContext, PetOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(svc)
            } else {
                appContext.startService(svc)
            }
            _uiState.update {
                it.copy(
                    overlayActive = true,
                    statusBanner = "${it.petState.petName} floating overlay enabled! 🐾",
                )
            }
        } else {
            appContext.stopService(Intent(appContext, PetOverlayService::class.java))
            _uiState.update {
                it.copy(overlayActive = false, statusBanner = "Floating overlay paused.")
            }
        }
    }

    fun performActivity(trigger: ActivityTrigger): PetAction {
        val current = _uiState.value
        val now = System.currentTimeMillis()
        val outcome = ActivityMapper.reactionFor(trigger, current.activePack, seed = actionSeed++)
        val nextEmotions = EmotionEngine.applyInteraction(current.petState.emotions, trigger, now)

        val baseUpdated = current.petState.copy(
            mood = nextEmotions.primaryEmotion.wireKey,
            energy = nextEmotions.energy,
            affection = nextEmotions.affection,
            emotions = nextEmotions,
            updatedAt = now,
        )

        val gAction = when (trigger) {
            ActivityTrigger.FEED -> GamificationAction.FEED
            ActivityTrigger.PLAY, ActivityTrigger.SPECIAL -> GamificationAction.PLAY
            ActivityTrigger.PETTING, ActivityTrigger.TAP -> GamificationAction.PET
            ActivityTrigger.WORK -> GamificationAction.WORK
            ActivityTrigger.SLEEP -> GamificationAction.SLEEP
            ActivityTrigger.CELEBRATE -> GamificationAction.CELEBRATE
            else -> GamificationAction.PET
        }
        val reward = GamificationEngine.applyAction(
            state = baseUpdated,
            action = gAction,
            totalMemoriesCount = current.memories.size,
        )
        val finalState = reward.updatedState
        store.saveState(finalState)

        _uiState.update {
            it.copy(
                petState = finalState,
                previewAction = outcome.action,
                statusBanner = "${current.activePack.shortName}: ${outcome.bubble}",
                rewardBanner = formatRewardBanner(reward),
            )
        }

        if (current.overlayActive) {
            notifyOverlayReact(outcome.action, outcome.bubble)
        }
        if (current.settings.voiceAutoSpeakOverlay) {
            voiceManager.speak(outcome.bubble, current.activePack.voice, current.settings.voiceLocale)
        }

        viewModelScope.launch {
            current.authUser?.uid?.let { uid -> firestoreRepo.pushPetState(uid, finalState) }
            legacyAi.pushState(finalState, current.settings)
        }
        return outcome.action
    }

    fun sendChatMessage(rawText: String, fromVoice: Boolean = false) {
        val text = rawText.trim()
        if (text.isEmpty() || _uiState.value.isThinking) return

        val snap = _uiState.value
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = text,
            deviceId = store.getDeviceId(),
        )
        val withUser = (snap.messages + userMsg).takeLast(150)
        store.saveMessages(withUser)

        _uiState.update {
            it.copy(
                messages = withUser,
                isThinking = true,
                previewAction = PetAction.RUNNING,
            )
        }
        if (snap.overlayActive) {
            notifyOverlayReact(PetAction.RUNNING, snap.activePack.personality.thinking)
        }

        viewModelScope.launch {
            snap.authUser?.uid?.let { uid -> firestoreRepo.saveMessage(uid, userMsg) }

            val turn = brain.respond(
                userText = text,
                state = _uiState.value.petState,
                pack = _uiState.value.activePack,
                recentMessages = withUser.dropLast(1),
                memories = _uiState.value.memories,
                settings = _uiState.value.settings,
                deviceId = store.getDeviceId(),
            )

            val allMessages = (_uiState.value.messages + turn.assistantMessage).takeLast(150)
            store.saveMessages(allMessages)

            // Merge any learned long-term memory
            var updatedMemories = _uiState.value.memories
            var learnedNewMemory = false
            var savedMemoryObj: PetMemory? = null
            if (!turn.extractedMemoryFact.isNullOrBlank()) {
                val merge = MemoryManager.mergeMemory(
                    existing = updatedMemories,
                    fact = turn.extractedMemoryFact,
                    category = turn.extractedMemoryCategory ?: "general",
                    importance = if (turn.extractedMemoryCategory == "name") 5 else 4,
                    source = "ai",
                )
                updatedMemories = merge.memories
                learnedNewMemory = merge.isNew
                savedMemoryObj = merge.addedOrUpdated
                store.saveMemories(updatedMemories)
            }

            // Update emotions + XP/Levels/Badges
            val now = System.currentTimeMillis()
            val curState = _uiState.value.petState
            val nextEmotions = EmotionEngine.applyAiSentiment(
                profile = curState.emotions,
                emotionKey = turn.emotion.wireKey,
                affectionDelta = turn.affectionDelta,
                nowMs = now,
            )
            val stateWithEmotion = curState.copy(
                mood = nextEmotions.primaryEmotion.wireKey,
                energy = nextEmotions.energy,
                affection = nextEmotions.affection,
                emotions = nextEmotions,
                updatedAt = now,
            )
            val actionType = when {
                learnedNewMemory -> GamificationAction.MEMORY_LEARNED
                fromVoice -> GamificationAction.VOICE_CHAT
                else -> GamificationAction.CHAT
            }
            val reward = GamificationEngine.applyAction(
                state = stateWithEmotion,
                action = actionType,
                totalMemoriesCount = updatedMemories.size,
            )
            val finalState = reward.updatedState
            store.saveState(finalState)

            val reactAction = turn.suggestedAction
                ?.let { SpriteSheetMath.actionForMood(it) }
                ?: SpriteSheetMath.actionForMood(turn.emotion.wireKey)

            val memoryBanner = if (learnedNewMemory && savedMemoryObj != null) {
                "New memory saved: ${savedMemoryObj.fact}"
            } else {
                null
            }

            _uiState.update {
                it.copy(
                    messages = allMessages,
                    memories = updatedMemories,
                    petState = finalState,
                    isThinking = false,
                    lastProvider = turn.provider,
                    previewAction = reactAction,
                    statusBanner = memoryBanner ?: it.statusBanner,
                    rewardBanner = formatRewardBanner(reward) ?: it.rewardBanner,
                )
            }

            if (_uiState.value.overlayActive) {
                notifyOverlayReact(reactAction, turn.bubbleText)
            }
            if (_uiState.value.settings.voiceRepliesEnabled || fromVoice) {
                voiceManager.speak(
                    text = turn.assistantMessage.content,
                    voiceProfile = _uiState.value.activePack.voice,
                    localeTag = _uiState.value.settings.voiceLocale,
                )
            }

            _uiState.value.authUser?.uid?.let { uid ->
                firestoreRepo.saveMessage(uid, turn.assistantMessage)
                firestoreRepo.pushPetState(uid, finalState)
                savedMemoryObj?.let { mem -> firestoreRepo.saveMemory(uid, mem) }
            }
        }
    }

    fun startVoiceInput() {
        val locale = _uiState.value.settings.voiceLocale
        voiceManager.startListening(
            localeTag = locale,
            onResult = { spoken ->
                sendChatMessage(spoken, fromVoice = true)
            },
            onError = { err ->
                _uiState.update { it.copy(statusBanner = err) }
            },
        )
    }

    fun stopVoiceInput() {
        voiceManager.stopListening()
    }

    fun speakText(text: String) {
        val cur = _uiState.value
        voiceManager.speak(text, cur.activePack.voice, cur.settings.voiceLocale)
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
    }

    fun selectPetPack(pack: PetPackManifest) {
        val cur = _uiState.value
        val now = System.currentTimeMillis()
        val updatedBase = cur.petState.copy(
            activePetId = pack.id,
            petName = pack.shortName,
            mood = PetEmotion.HAPPY.wireKey,
            emotions = cur.petState.emotions.copy(
                primaryEmotion = PetEmotion.HAPPY,
                lastInteractionAt = now,
            ),
            updatedAt = now,
        )
        val reward = GamificationEngine.applyAction(
            state = updatedBase,
            action = GamificationAction.SWITCH_PACK,
            totalMemoriesCount = cur.memories.size,
        )
        val finalState = reward.updatedState
        store.saveState(finalState)

        _uiState.update {
            it.copy(
                petState = finalState,
                activePack = pack,
                previewAction = PetAction.WAVE,
                statusBanner = "Switched companion to ${pack.displayName}! ✨",
                rewardBanner = formatRewardBanner(reward) ?: it.rewardBanner,
            )
        }

        if (cur.overlayActive) {
            appContext.startService(
                Intent(appContext, PetOverlayService::class.java).apply {
                    action = PetOverlayService.ACTION_RELOAD
                },
            )
            notifyOverlayReact(PetAction.WAVE, pack.personality.intro)
        }
        if (cur.settings.voiceRepliesEnabled || cur.settings.voiceAutoSpeakOverlay) {
            voiceManager.speak(pack.personality.intro, pack.voice, cur.settings.voiceLocale)
        }

        viewModelScope.launch {
            cur.authUser?.uid?.let { uid -> firestoreRepo.pushPetState(uid, finalState) }
            legacyAi.pushState(finalState, cur.settings)
        }
    }

    fun importPetZip(uri: Uri) {
        store.importPetZip(uri).fold(
            onSuccess = { imported ->
                _uiState.update {
                    it.copy(
                        petPacks = store.listPetPacks(),
                        statusBanner = "Imported ${imported.displayName} successfully!",
                    )
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(statusBanner = "Import error: ${err.message ?: "Invalid zip"}")
                }
            },
        )
    }

    fun addManualMemory(fact: String, category: String = "general") {
        val cur = _uiState.value
        val merge = MemoryManager.mergeMemory(
            existing = cur.memories,
            fact = fact,
            category = category,
            importance = 4,
            source = "user",
        )
        val saved = merge.addedOrUpdated ?: return
        store.saveMemories(merge.memories)

        val reward = GamificationEngine.applyAction(
            state = cur.petState,
            action = GamificationAction.MEMORY_LEARNED,
            totalMemoriesCount = merge.memories.size,
        )
        store.saveState(reward.updatedState)

        _uiState.update {
            it.copy(
                memories = merge.memories,
                petState = reward.updatedState,
                statusBanner = "Saved memory: ${saved.fact}",
                rewardBanner = formatRewardBanner(reward) ?: it.rewardBanner,
            )
        }

        viewModelScope.launch {
            cur.authUser?.uid?.let { uid ->
                firestoreRepo.saveMemory(uid, saved)
                firestoreRepo.pushPetState(uid, reward.updatedState)
            }
        }
    }

    fun deleteMemory(memoryId: String) {
        val cur = _uiState.value
        val updated = cur.memories.filterNot { it.id == memoryId }
        store.saveMemories(updated)
        _uiState.update { it.copy(memories = updated, statusBanner = "Memory removed.") }
        viewModelScope.launch {
            cur.authUser?.uid?.let { uid -> firestoreRepo.deleteMemory(uid, memoryId) }
        }
    }

    fun saveSettings(updated: AppSettings) {
        store.saveSettings(updated)
        _uiState.update {
            it.copy(settings = updated, statusBanner = "Settings saved! ✅")
        }
        if (_uiState.value.overlayActive) {
            appContext.startService(
                Intent(appContext, PetOverlayService::class.java).apply {
                    action = PetOverlayService.ACTION_RELOAD
                },
            )
        }
    }

    fun clearLocalActivityState() {
        if (_uiState.value.overlayActive) {
            appContext.startService(
                Intent(appContext, PetOverlayService::class.java).apply {
                    action = PetOverlayService.ACTION_CLEAR_ACTIVITY
                },
            )
        }
        _uiState.update {
            it.copy(statusBanner = "Local activity state cleared 🔒")
        }
    }

    fun triggerSyncNow() {
        viewModelScope.launch {
            val signedIn = _uiState.value.authUser
            if (signedIn != null) {
                _uiState.update { it.copy(statusBanner = "Syncing with Firebase Firestore...") }
                syncWithFirestore(signedIn, announce = true)
                return@launch
            }
            _uiState.update { it.copy(statusBanner = "Syncing...") }
            val snap = legacyAi.pullSync(_uiState.value.settings)
            if (snap != null) {
                snap.state?.let {
                    store.saveState(it)
                    _uiState.update { s -> s.copy(petState = it) }
                }
                if (snap.messages.isNotEmpty()) {
                    val merged = (_uiState.value.messages + snap.messages).distinctBy { it.id }.sortedBy { it.createdAt }
                    store.saveMessages(merged)
                    _uiState.update { s -> s.copy(messages = merged) }
                }
                if (snap.memories.isNotEmpty()) {
                    store.saveMemories(snap.memories)
                    _uiState.update { s -> s.copy(memories = snap.memories) }
                }
                _uiState.update { it.copy(statusBanner = "Cloud sync complete! ✨") }
            } else {
                _uiState.update {
                    it.copy(statusBanner = "Sign in with Firebase Account to enable cloud sync.")
                }
            }
        }
    }

    fun signInWithEmail(email: String, password: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            authManager.signInWithEmail(email, password).fold(
                onSuccess = { user ->
                    _uiState.update {
                        it.copy(authBusy = false, statusBanner = "Welcome back, ${user.label}! Firebase connected ✨")
                    }
                    onSuccess()
                },
                onFailure = { err ->
                    _uiState.update { it.copy(authBusy = false, authError = err.localizedMessage ?: "Sign-in failed.") }
                },
            )
        }
    }

    fun signUpWithEmail(email: String, password: String, displayName: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            authManager.signUpWithEmail(email, password, displayName).fold(
                onSuccess = { user ->
                    _uiState.update {
                        it.copy(authBusy = false, statusBanner = "Account created for ${user.label}! ✨")
                    }
                    onSuccess()
                },
                onFailure = { err ->
                    _uiState.update { it.copy(authBusy = false, authError = err.localizedMessage ?: "Sign-up failed.") }
                },
            )
        }
    }

    fun signInWithGoogle(activityContext: Context, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            authManager.signInWithGoogle(activityContext).fold(
                onSuccess = { user ->
                    _uiState.update {
                        it.copy(authBusy = false, statusBanner = "Signed in with Google (${user.label})! ✨")
                    }
                    onSuccess()
                },
                onFailure = { err ->
                    val msg = err.localizedMessage ?: "Google Sign-In failed."
                    _uiState.update { it.copy(authBusy = false, authError = msg, statusBanner = "Google Sign-In error: $msg") }
                },
            )
        }
    }

    fun sendPasswordReset(email: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            authManager.sendPasswordReset(email).fold(
                onSuccess = {
                    _uiState.update { it.copy(authBusy = false, statusBanner = "Password reset email sent! ✅") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(authBusy = false, authError = err.localizedMessage ?: "Could not send reset email.") }
                },
            )
        }
    }

    fun signOut(activityContext: Context, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(authBusy = true, authError = null) }
            authManager.signOut(activityContext)
            _uiState.update { it.copy(authBusy = false, statusBanner = "Signed out of Firebase.") }
            onDone()
        }
    }

    private suspend fun syncWithFirestore(user: AuthUser, announce: Boolean) {
        firestoreRepo.ensureUserProfile(user)
        firestoreRepo.pullFullSnapshot(user.uid).fold(
            onSuccess = { snap ->
                val cur = _uiState.value
                var nextState = cur.petState
                val remoteState = snap.state
                if (remoteState != null && remoteState.updatedAt > cur.petState.updatedAt) {
                    nextState = remoteState
                    store.saveState(remoteState)
                } else {
                    firestoreRepo.pushPetState(user.uid, cur.petState)
                }

                val remoteMsgIds = snap.messages.map { it.id }.toSet()
                val localOnlyMsgs = cur.messages.filter { it.id !in remoteMsgIds }
                if (localOnlyMsgs.isNotEmpty()) {
                    firestoreRepo.saveMessagesBatch(user.uid, localOnlyMsgs)
                }
                val mergedMsgs = (cur.messages + snap.messages).distinctBy { it.id }.sortedBy { it.createdAt }
                store.saveMessages(mergedMsgs)

                val mergedMems = (cur.memories + snap.memories)
                    .distinctBy { it.id }
                    .sortedByDescending { it.updatedAt }
                store.saveMemories(mergedMems)

                val activePack = cur.petPacks.firstOrNull { it.id == nextState.activePetId }
                    ?: store.getPetPack(nextState.activePetId)

                _uiState.update {
                    it.copy(
                        petState = nextState,
                        activePack = activePack,
                        messages = mergedMsgs,
                        memories = mergedMems,
                        statusBanner = if (announce) "Firebase Firestore synced! ✨" else it.statusBanner,
                    )
                }
            },
            onFailure = { err ->
                if (announce) {
                    _uiState.update {
                        it.copy(statusBanner = "Firestore sync error: ${err.localizedMessage ?: "Offline"}")
                    }
                }
            },
        )
    }

    private fun notifyOverlayReact(action: PetAction, bubble: String) {
        appContext.startService(
            Intent(appContext, PetOverlayService::class.java).apply {
                this.action = PetOverlayService.ACTION_REACT
                putExtra(PetOverlayService.EXTRA_PET_ACTION, action.name)
                putExtra(PetOverlayService.EXTRA_BUBBLE, bubble)
            },
        )
    }

    private fun formatRewardBanner(reward: GamificationReward): String? {
        val parts = mutableListOf<String>()
        if (reward.evolvedStage != null) {
            parts.add("${reward.evolvedStage.emoji} Evolved to ${reward.evolvedStage.displayName}!")
        } else if (reward.leveledUp) {
            parts.add("🎉 Level Up! Reached Level ${reward.newLevel}!")
        }
        if (reward.newlyUnlockedBadges.isNotEmpty()) {
            val names = reward.newlyUnlockedBadges.joinToString(", ") { "${it.emoji} ${it.title}" }
            parts.add("Badge unlocked: $names")
        }
        if (parts.isEmpty() && reward.streakBonusXp > 0) {
            parts.add("🔥 Daily streak bonus +${reward.streakBonusXp} XP!")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
    }

    override fun onCleared() {
        remoteObserverJob?.cancel()
        voiceManager.stopListening()
        super.onCleared()
    }
}
