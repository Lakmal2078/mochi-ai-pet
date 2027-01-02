package com.mochipet.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mochipet.firebase.AuthUser
import com.mochipet.model.AiMode
import com.mochipet.model.AnimationMode
import com.mochipet.model.AppSettings
import com.mochipet.overlay.AppUsageMonitor
import com.mochipet.ui.FirebaseAccountCard
import com.mochipet.ui.theme.MochiTheme
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    authUser: AuthUser?,
    authBusy: Boolean,
    authError: String?,
    onEmailSignIn: (String, String) -> Unit,
    onEmailSignUp: (String, String, String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onPasswordReset: (String) -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    onClearLocalActivity: () -> Unit = {},
    onSave: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val colors = MochiTheme.colors
    val scaleFormat = remember {
        NumberFormat.getNumberInstance().apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
        }
    }

    var aiModeName by rememberSaveable(settings) { mutableStateOf(settings.aiMode.name) }
    val aiMode = remember(aiModeName) { runCatching { AiMode.valueOf(aiModeName) }.getOrDefault(settings.aiMode) }
    var voiceReplies by rememberSaveable(settings) { mutableStateOf(settings.voiceRepliesEnabled) }
    var voiceOverlay by rememberSaveable(settings) { mutableStateOf(settings.voiceAutoSpeakOverlay) }
    var voiceLocale by rememberSaveable(settings) { mutableStateOf(settings.voiceLocale) }
    var syncUrl by rememberSaveable(settings) { mutableStateOf(settings.syncServerUrl) }
    var syncToken by remember(settings) { mutableStateOf(settings.syncToken) }
    var showSyncToken by remember { mutableStateOf(false) }
    var ollamaUrl by rememberSaveable(settings) { mutableStateOf(settings.ollamaUrl) }
    var autoWalk by rememberSaveable(settings) { mutableStateOf(settings.autoWalk) }
    var showBubbles by rememberSaveable(settings) { mutableStateOf(settings.showBubbles) }
    var deviceEvents by rememberSaveable(settings) { mutableStateOf(settings.deviceEventReactions) }
    var appAware by rememberSaveable(settings) { mutableStateOf(settings.appAwareReactions) }
    var aiAgentReactions by rememberSaveable(settings) { mutableStateOf(settings.aiAgentReactions) }
    var breakReminder by rememberSaveable(settings) { mutableStateOf(settings.breakReminderEnabled) }
    var breakMinutes by rememberSaveable(settings) { mutableIntStateOf(settings.breakReminderMinutes) }
    var animModeName by rememberSaveable(settings) { mutableStateOf(settings.animationMode.name) }
    val animMode = remember(animModeName) {
        runCatching { AnimationMode.valueOf(animModeName) }.getOrDefault(settings.animationMode)
    }
    var idleBored by rememberSaveable(settings) { mutableIntStateOf(settings.idleBoredMinutes) }
    var idleCoffee by rememberSaveable(settings) { mutableIntStateOf(settings.idleCoffeeMinutes) }
    var idleSleeping by rememberSaveable(settings) { mutableIntStateOf(settings.idleSleepingMinutes) }
    var scale by rememberSaveable(settings) { mutableFloatStateOf(settings.overlayScale) }
    var usageGranted by remember { mutableStateOf(AppUsageMonitor.hasUsageAccess(context)) }
    var showAdvancedEndpoints by rememberSaveable { mutableStateOf(false) }
    var ollamaUrlError by remember { mutableStateOf<String?>(null) }
    var syncUrlError by remember { mutableStateOf<String?>(null) }

    fun validateUrlOrBlank(raw: String, label: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            null
        } else {
            "$label must start with https:// or http://"
        }
    }

    val hasUnsavedChanges = aiMode != settings.aiMode ||
        voiceReplies != settings.voiceRepliesEnabled ||
        voiceOverlay != settings.voiceAutoSpeakOverlay ||
        voiceLocale != settings.voiceLocale ||
        syncUrl != settings.syncServerUrl ||
        syncToken != settings.syncToken ||
        ollamaUrl != settings.ollamaUrl ||
        autoWalk != settings.autoWalk ||
        showBubbles != settings.showBubbles ||
        deviceEvents != settings.deviceEventReactions ||
        appAware != settings.appAwareReactions ||
        aiAgentReactions != settings.aiAgentReactions ||
        breakReminder != settings.breakReminderEnabled ||
        breakMinutes != settings.breakReminderMinutes ||
        animMode != settings.animationMode ||
        idleBored != settings.idleBoredMinutes ||
        idleCoffee != settings.idleCoffeeMinutes ||
        idleSleeping != settings.idleSleepingMinutes ||
        kotlin.math.abs(scale - settings.overlayScale) > 0.01f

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
        Text("AI Brain Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                AiMode.HYBRID to "Hybrid (Firebase AI)",
                AiMode.FIREBASE_AI to "Firebase AI Only",
                AiMode.OLLAMA_ONLY to "Ollama Only",
                AiMode.OFFLINE_ONLY to "Offline Only",
            ).forEach { (mode, label) ->
                FilterChip(
                    selected = aiMode == mode,
                    onClick = { aiModeName = mode.name },
                    label = { Text(label) },
                )
            }
        }

        HorizontalDivider()
        Text("Smart Activity, AI Agent & Motion", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        SwitchSettingRow(
            title = "Device Event Reactions",
            subtitle = "Charger, low battery, screen unlock, music & Wi-Fi",
            checked = deviceEvents,
            onCheckedChange = { deviceEvents = it },
        )

        SwitchSettingRow(
            title = "Smart Activity Reactions (Opt-In)",
            subtitle = "React persistently when coding, reading, browsing, media, messaging, or gaming",
            checked = appAware,
            onCheckedChange = { enabled ->
                usageGranted = AppUsageMonitor.hasUsageAccess(context)
                appAware = enabled
            },
        )

        if (appAware) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (usageGranted) "Usage Access: Granted ✅" else "Usage Access permission required",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (usageGranted) colors.success else colors.warning,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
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

        SwitchSettingRow(
            title = "AI Agent Reactions",
            subtitle = "Show verified tool, testing, approval, success, and error states from local agent bridges",
            checked = aiAgentReactions,
            onCheckedChange = { aiAgentReactions = it },
        )

        SwitchSettingRow(
            title = "Break Reminder",
            subtitle = "Stretch animation reminder after continuous work (${breakMinutes}m)",
            checked = breakReminder,
            onCheckedChange = { breakReminder = it },
        )

        if (breakReminder) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(30, 45, 60, 90).forEach { mins ->
                    FilterChip(
                        selected = breakMinutes == mins,
                        onClick = { breakMinutes = mins },
                        label = { Text("${mins}m") },
                    )
                }
            }
        }

        Text("Animation Mode", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimationMode.entries.forEach { mode ->
                FilterChip(
                    selected = animMode == mode,
                    onClick = { animModeName = mode.name },
                    label = { Text(mode.label) },
                )
            }
        }

        Text(
            text = "Idle Thresholds — Bored: ${idleBored}m • Coffee: ${idleCoffee}m • Sleeping: ${idleSleeping}m",
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = colors.textMuted,
        )
        Slider(
            value = idleBored.toFloat(),
            onValueChange = {
                val b = it.roundToInt().coerceIn(1, 30)
                idleBored = b
                if (idleCoffee <= b) idleCoffee = b + 2
                if (idleSleeping <= idleCoffee) idleSleeping = idleCoffee + 5
            },
            valueRange = 1f..30f,
            modifier = Modifier.semantics { contentDescription = "Idle bored threshold minutes" },
        )
        Slider(
            value = idleCoffee.toFloat(),
            onValueChange = {
                val c = it.roundToInt().coerceIn(idleBored + 1, 60)
                idleCoffee = c
                if (idleSleeping <= c) idleSleeping = c + 5
            },
            valueRange = 2f..60f,
            modifier = Modifier.semantics { contentDescription = "Idle coffee threshold minutes" },
        )
        Slider(
            value = idleSleeping.toFloat(),
            onValueChange = {
                idleSleeping = it.roundToInt().coerceIn(idleCoffee + 1, 90)
            },
            valueRange = 5f..90f,
            modifier = Modifier.semantics { contentDescription = "Idle sleeping threshold minutes" },
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceSoft),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Privacy Controls (Local-Only)", fontWeight = FontWeight.Bold)
                Text(
                    text = "Device activity, foreground app categories, and AI agent events stay 100% on-device. Raw usage history, paths, and commands are never synced to cloud services.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
                FilledTonalButton(onClick = onClearLocalActivity) {
                    Text("Clear Local Activity State")
                }
            }
        }

        HorizontalDivider()
        Text("Voice Interaction (STT & TTS)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        SwitchSettingRow(
            title = "Auto-Speak Chat Replies",
            subtitle = "Read companion replies aloud using species-tuned TTS",
            checked = voiceReplies,
            onCheckedChange = { voiceReplies = it },
        )

        SwitchSettingRow(
            title = "Speak Overlay Reactions",
            subtitle = "Speak short care/activity reactions aloud",
            checked = voiceOverlay,
            onCheckedChange = { voiceOverlay = it },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Voice Input Language:", style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            FilterChip(
                selected = voiceLocale == "en-US",
                onClick = { voiceLocale = "en-US" },
                label = { Text("English (US)") },
            )
            FilterChip(
                selected = voiceLocale == "si-LK",
                onClick = { voiceLocale = "si-LK" },
                label = { Text("Sinhala (LK)") },
            )
        }

        HorizontalDivider()
        Text("Overlay Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = "Overlay Scale: ${scaleFormat.format(scale)}x",
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        )
        Slider(
            value = scale,
            onValueChange = { scale = it },
            valueRange = 0.6f..2.0f,
            modifier = Modifier.semantics { contentDescription = "Overlay Scale" },
        )

        SwitchSettingRow(
            title = "Autonomous Roaming & Behaviors",
            subtitle = null,
            checked = autoWalk,
            onCheckedChange = { autoWalk = it },
        )

        SwitchSettingRow(
            title = "Speech Bubbles",
            subtitle = null,
            checked = showBubbles,
            onCheckedChange = { showBubbles = it },
        )

        TextButton(onClick = { showAdvancedEndpoints = !showAdvancedEndpoints }) {
            Text(if (showAdvancedEndpoints) "Hide Optional Ollama / Custom Sync" else "Show Optional Ollama / Custom Sync")
        }

        if (showAdvancedEndpoints) {
            OutlinedTextField(
                value = ollamaUrl,
                onValueChange = {
                    ollamaUrl = it
                    if (ollamaUrlError != null) ollamaUrlError = null
                },
                label = { Text("Optional Ollama URL") },
                placeholder = { Text("http://192.168.1.10:11434…") },
                isError = ollamaUrlError != null,
                supportingText = ollamaUrlError?.let { err -> { Text(err) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = syncUrl,
                onValueChange = {
                    syncUrl = it
                    if (syncUrlError != null) syncUrlError = null
                },
                label = { Text("Optional Sync Worker URL") },
                placeholder = { Text("https://mochi-ai-pet-backend.example.workers.dev…") },
                isError = syncUrlError != null,
                supportingText = syncUrlError?.let { err -> { Text(err) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = syncToken,
                onValueChange = { syncToken = it },
                label = { Text("Optional Sync Bearer Token") },
                placeholder = { Text("Paste bearer token…") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                visualTransformation = if (showSyncToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showSyncToken = !showSyncToken }) {
                        Icon(
                            imageVector = if (showSyncToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showSyncToken) "Hide sync token" else "Show sync token",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }

        if (hasUnsavedChanges) {
            Text(
                text = "You have unsaved changes. Tap Save Settings to apply them.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.warning,
            )
        }

        Button(
            onClick = {
                val ollamaErr = validateUrlOrBlank(ollamaUrl, "Ollama URL")
                val syncErr = validateUrlOrBlank(syncUrl, "Sync Worker URL")
                ollamaUrlError = ollamaErr
                syncUrlError = syncErr
                if (ollamaErr != null || syncErr != null) {
                    showAdvancedEndpoints = true
                    return@Button
                }
                val safeCoffee = idleCoffee.coerceAtLeast(idleBored + 1)
                val safeSleep = idleSleeping.coerceAtLeast(safeCoffee + 1)
                onSave(
                    settings.copy(
                        aiMode = aiMode,
                        voiceRepliesEnabled = voiceReplies,
                        voiceAutoSpeakOverlay = voiceOverlay,
                        voiceLocale = voiceLocale,
                        syncServerUrl = syncUrl.trim(),
                        syncToken = syncToken.trim(),
                        ollamaUrl = ollamaUrl.trim(),
                        overlayScale = scale,
                        autoWalk = autoWalk,
                        showBubbles = showBubbles,
                        deviceEventReactions = deviceEvents,
                        appAwareReactions = appAware,
                        aiAgentReactions = aiAgentReactions,
                        breakReminderEnabled = breakReminder,
                        breakReminderMinutes = breakMinutes,
                        animationMode = animMode,
                        idleBoredMinutes = idleBored,
                        idleCoffeeMinutes = safeCoffee,
                        idleSleepingMinutes = safeSleep,
                        privacyLocalOnlyActivity = true,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save Settings")
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MochiTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}
