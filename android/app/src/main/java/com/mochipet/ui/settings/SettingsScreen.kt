package com.mochipet.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.firebase.AuthUser
import com.mochipet.model.AiMode
import com.mochipet.model.AppSettings
import com.mochipet.overlay.AppUsageMonitor
import com.mochipet.ui.FirebaseAccountCard
import com.mochipet.ui.theme.MochiColors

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
    onSave: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    var aiMode by remember(settings) { mutableStateOf(settings.aiMode) }
    var voiceReplies by remember(settings) { mutableStateOf(settings.voiceRepliesEnabled) }
    var voiceOverlay by remember(settings) { mutableStateOf(settings.voiceAutoSpeakOverlay) }
    var voiceLocale by remember(settings) { mutableStateOf(settings.voiceLocale) }
    var syncUrl by remember(settings) { mutableStateOf(settings.syncServerUrl) }
    var syncToken by remember(settings) { mutableStateOf(settings.syncToken) }
    var ollamaUrl by remember(settings) { mutableStateOf(settings.ollamaUrl) }
    var autoWalk by remember(settings) { mutableStateOf(settings.autoWalk) }
    var showBubbles by remember(settings) { mutableStateOf(settings.showBubbles) }
    var deviceEvents by remember(settings) { mutableStateOf(settings.deviceEventReactions) }
    var appAware by remember(settings) { mutableStateOf(settings.appAwareReactions) }
    var scale by remember(settings) { mutableFloatStateOf(settings.overlayScale) }
    var usageGranted by remember { mutableStateOf(AppUsageMonitor.hasUsageAccess(context)) }
    var showAdvancedEndpoints by remember { mutableStateOf(false) }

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
                    onClick = { aiMode = mode },
                    label = { Text(label) },
                )
            }
        }

        HorizontalDivider()
        Text("Voice Interaction (STT & TTS)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Auto-Speak Chat Replies", fontWeight = FontWeight.Medium)
                Text(
                    "Read companion replies aloud using species-tuned TTS",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )
            }
            Switch(checked = voiceReplies, onCheckedChange = { voiceReplies = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Speak Overlay Reactions", fontWeight = FontWeight.Medium)
                Text(
                    "Speak short care/activity reactions aloud",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )
            }
            Switch(checked = voiceOverlay, onCheckedChange = { voiceOverlay = it })
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Voice Input Language:", style = MaterialTheme.typography.bodySmall, color = MochiColors.TextMuted)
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
        Text("Activity & Device Reactions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Device Event Reactions", fontWeight = FontWeight.Medium)
                Text(
                    "Charger, low battery, screen unlock, music & Wi-Fi",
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
                    "React when coding, listening to media, chatting, or gaming",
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
                    text = if (usageGranted) "Usage Access: Granted ✅" else "Usage Access permission required",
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
        Text("Overlay Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Overlay Scale: ${"%.1f".format(scale)}x")
        Slider(value = scale, onValueChange = { scale = it }, valueRange = 0.6f..2.0f)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Autonomous Roaming & Behaviors")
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

        TextButton(onClick = { showAdvancedEndpoints = !showAdvancedEndpoints }) {
            Text(if (showAdvancedEndpoints) "Hide Optional Ollama / Custom Sync" else "Show Optional Ollama / Custom Sync")
        }

        if (showAdvancedEndpoints) {
            OutlinedTextField(
                value = ollamaUrl,
                onValueChange = { ollamaUrl = it },
                label = { Text("Optional Ollama URL") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = syncUrl,
                onValueChange = { syncUrl = it },
                label = { Text("Optional Sync Worker URL (https://...)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = syncToken,
                onValueChange = { syncToken = it },
                label = { Text("Optional Sync Bearer Token") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }

        Button(
            onClick = {
                onSave(
                    settings.copy(
                        aiMode = aiMode,
                        voiceRepliesEnabled = voiceReplies,
                        voiceAutoSpeakOverlay = voiceOverlay,
                        voiceLocale = voiceLocale,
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
    }
}
