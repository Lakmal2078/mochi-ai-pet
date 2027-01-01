package com.mochipet.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.gamification.GamificationEngine
import com.mochipet.model.ActivityTrigger
import com.mochipet.model.PetAction
import com.mochipet.model.PetPackManifest
import com.mochipet.model.PetState
import com.mochipet.sprite.SpriteSheetRenderer
import com.mochipet.ui.theme.MochiColors
import com.mochipet.ui.theme.emotionAccentColor
import com.mochipet.ui.theme.parseHexColor
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    petState: PetState,
    activePack: PetPackManifest,
    previewAction: PetAction,
    overlayActive: Boolean,
    isListening: Boolean,
    onToggleOverlay: (Boolean) -> Unit,
    onActivityTrigger: (ActivityTrigger) -> Unit,
    onVoiceTalkToggle: () -> Unit,
) {
    val context = LocalContext.current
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

    val packAccent = remember(activePack.themeColor) { parseHexColor(activePack.themeColor) }
    val emotionColor by animateColorAsState(
        targetValue = emotionAccentColor(petState.emotions.primaryEmotion),
        animationSpec = tween(450),
        label = "emotionColor",
    )
    val pulseTransition = rememberInfiniteTransition(label = "auraPulse")
    val auraAlpha by pulseTransition.animateFloat(
        initialValue = 0.14f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "auraAlpha",
    )
    val levelProgress = remember(petState.xp) { GamificationEngine.progressWithinLevel(petState.xp) }
    val animatedXp by animateFloatAsState(
        targetValue = levelProgress.fraction,
        animationSpec = tween(500),
        label = "xpBar",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Growth Stage + Level + Streak header strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MochiColors.SurfaceSoft,
                modifier = Modifier.border(1.dp, packAccent.copy(alpha = 0.5f), RoundedCornerShape(999.dp)),
            ) {
                Text(
                    text = "${petState.growthStage.emoji} ${petState.growthStage.displayName} • Lv.${petState.level}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MochiColors.TextPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = emotionColor.copy(alpha = 0.16f),
            ) {
                Text(
                    text = "🔥 ${petState.streakDays}d Streak • ${petState.xp} XP",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MochiColors.TextPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Interactive Companion Stage Card with pulsing emotion aura & 16-way look tracking
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.5.dp, emotionColor.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                .pointerInput(activePack.id) {
                    detectTapGestures(
                        onTap = {
                            lookOffset = null
                            onActivityTrigger(ActivityTrigger.TAP)
                        },
                        onDoubleTap = {
                            lookOffset = null
                            onActivityTrigger(ActivityTrigger.PETTING)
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
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                emotionColor.copy(alpha = 0.10f),
                                MochiColors.SurfaceSoft.copy(alpha = 0.65f),
                                MochiColors.Surface,
                            ),
                        ),
                    )
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = emotionColor.copy(alpha = 0.18f),
                ) {
                    Text(
                        text = "${petState.emotions.primaryEmotion.emoji} Feeling ${petState.emotions.primaryEmotion.label}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MochiColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }

                Spacer(Modifier.height(10.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(174.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(152.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(
                                        emotionColor.copy(alpha = auraAlpha),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )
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
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${petState.petName} (${activePack.displayName})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "🎙️ ${activePack.voice.styleLabel} • ${activePack.specialAction.emoji} ${activePack.specialAction.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MochiColors.Primary,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "Drag finger to move eyes • Tap to greet • Double-tap to pet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )

                Spacer(Modifier.height(12.dp))

                // XP Progress Bar
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Level ${levelProgress.level} Progress",
                            style = MaterialTheme.typography.labelSmall,
                            color = MochiColors.TextMuted,
                        )
                        Text(
                            text = "${levelProgress.currentLevelXp} / ${levelProgress.xpForNextLevel} XP",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MochiColors.Primary,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { animatedXp },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = MochiColors.Primary,
                        trackColor = MochiColors.Blossom.copy(alpha = 0.25f),
                    )
                }

                Spacer(Modifier.height(14.dp))

                // 2x2 Emotional Stat Meters
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StatMeter("⚡ Energy", petState.emotions.energy, MochiColors.Warning, Modifier.weight(1f))
                    StatMeter("😊 Happiness", petState.emotions.happiness, MochiColors.Success, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StatMeter("💖 Affection", petState.emotions.affection, MochiColors.Primary, Modifier.weight(1f))
                    StatMeter("🍙 Fullness", petState.emotions.hunger, MochiColors.Peach, Modifier.weight(1f))
                }
            }
        }

        // Quick Voice & Overlay Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onVoiceTalkToggle,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isListening) MochiColors.Error else MochiColors.Primary,
                ),
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (isListening) "Listening..." else "Talk by Voice")
            }
            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.SPECIAL) },
                modifier = Modifier.weight(1f),
            ) {
                Text("${activePack.specialAction.emoji} ${activePack.specialAction.label}")
            }
        }

        // Floating Overlay Toggle Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
        ) {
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
                        "Autonomous roaming • Tap: greet • 3x Tap: pet • Hold: care menu",
                        style = MaterialTheme.typography.bodySmall,
                        color = MochiColors.TextMuted,
                    )
                }
                Switch(checked = overlayActive, onCheckedChange = onToggleOverlay)
            }
        }

        // 2x3 Care & Action Studio
        Text(
            text = "Care & Action Studio",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Start),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.FEED) },
                modifier = Modifier.weight(1f),
            ) { Text(activePack.careLabels.feed) }

            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.PLAY) },
                modifier = Modifier.weight(1f),
            ) { Text(activePack.careLabels.play) }

            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.WORK) },
                modifier = Modifier.weight(1f),
            ) { Text(activePack.careLabels.work) }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.CELEBRATE) },
                modifier = Modifier.weight(1f),
            ) { Text(activePack.careLabels.party) }

            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.SLEEP) },
                modifier = Modifier.weight(1f),
            ) { Text(activePack.careLabels.sleep) }

            FilledTonalButton(
                onClick = { onActivityTrigger(ActivityTrigger.PETTING) },
                modifier = Modifier.weight(1f),
            ) { Text("💖 Pet") }
        }
    }
}

@Composable
private fun StatMeter(
    label: String,
    value: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(
        targetValue = (value.coerceIn(0, 100) / 100f),
        animationSpec = tween(400),
        label = label,
    )
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MochiColors.TextPrimary)
            Text("$value%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MochiColors.TextMuted)
        }
        Spacer(Modifier.height(3.dp))
        LinearProgressIndicator(
            progress = { animated },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = color,
            trackColor = MochiColors.Blossom.copy(alpha = 0.2f),
        )
    }
}
