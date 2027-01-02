package com.mochipet.ui.packs

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mochipet.model.AnimationMode
import com.mochipet.model.ExtendedAnimState
import com.mochipet.model.PetPackManifest
import com.mochipet.sprite.ExtendedSpriteRenderer
import com.mochipet.sprite.SpriteSheetRenderer
import com.mochipet.ui.theme.MochiTheme
import com.mochipet.ui.theme.isReducedMotionEnabled
import com.mochipet.ui.theme.parseHexColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun PacksScreen(
    packs: List<PetPackManifest>,
    activePetId: String,
    animationMode: AnimationMode = AnimationMode.FULL,
    onSelectPack: (PetPackManifest) -> Unit,
    onImportZip: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val colors = MochiTheme.colors
    val systemReduced = remember(context) { isReducedMotionEnabled(context) }
    val reducedMotion = systemReduced || animationMode != AnimationMode.FULL

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportZip(uri)
    }

    val activePack = remember(packs, activePetId) {
        packs.firstOrNull { it.id == activePetId } ?: packs.firstOrNull()
    }
    var selectedPreviewStateName by rememberSaveable { mutableStateOf(ExtendedAnimState.IDLE.name) }
    val previewState = remember(selectedPreviewStateName) {
        runCatching { ExtendedAnimState.valueOf(selectedPreviewStateName) }.getOrDefault(ExtendedAnimState.IDLE)
    }
    var showGallery by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { launcher.launch(arrayOf("application/zip", "*/*")) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Import Pet Pack (.zip)", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(onClick = { showGallery = !showGallery }) {
                Text(if (showGallery) "Hide Gallery" else "33-State Gallery")
            }
        }

        if (showGallery && activePack != null) {
            AnimationPreviewGalleryCard(
                pack = activePack,
                previewState = previewState,
                reducedMotion = reducedMotion,
                onSelectState = { selectedPreviewStateName = it.name },
            )
        }

        Text(
            text = "Built-in & Custom Companions (${packs.size})",
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
        )

        if (packs.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = colors.surfaceSoft),
            ) {
                Text(
                    text = "No companion packs found. Import an Antigravity Pet v3 or extended .zip pack above to add one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(packs, key = { it.id }) { pack ->
                    val isSelected = pack.id == activePetId
                    val accent = remember(pack.themeColor) { parseHexColor(pack.themeColor) }
                    val thumb by produceState<Bitmap?>(initialValue = null, pack.id) {
                        value = withContext(Dispatchers.IO) {
                            SpriteSheetRenderer.loadPreviewThumbnail(context, pack.id)
                        }
                    }

                    Card(
                        onClick = { onSelectPack(pack) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { selected = isSelected }
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) accent else colors.blossom.copy(alpha = 0.4f),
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
                                val loadedThumb = thumb
                                if (loadedThumb != null) {
                                    Image(
                                        bitmap = loadedThumb.asImageBitmap(),
                                        contentDescription = null,
                                        filterQuality = if (pack.isPixelArt) FilterQuality.None else FilterQuality.Low,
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
                                    Text(
                                        text = pack.displayName,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (pack.supportsExtendedStates) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = accent.copy(alpha = 0.2f),
                                        ) {
                                            Text(
                                                text = "33 States",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textPrimary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = pack.description.ifBlank { pack.id },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "🎙️ ${pack.voice.styleLabel} • ${pack.specialAction.emoji} ${pack.specialAction.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.primary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Species: ${pack.species} • Speed: ${pack.walkSpeed}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Active companion",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimationPreviewGalleryCard(
    pack: PetPackManifest,
    previewState: ExtendedAnimState,
    reducedMotion: Boolean,
    onSelectState: (ExtendedAnimState) -> Unit,
) {
    val context = LocalContext.current
    val colors = MochiTheme.colors
    val accent = remember(pack.themeColor) { parseHexColor(pack.themeColor) }

    val extRenderer = remember(pack.id) { ExtendedSpriteRenderer.loadForPack(context, pack) }
    DisposableEffect(extRenderer) {
        onDispose { extRenderer.recycle() }
    }

    var elapsedMs by remember(pack.id, previewState) { mutableLongStateOf(0L) }
    var fallbackTick by remember(pack.id, previewState) { mutableIntStateOf(0) }

    LaunchedEffect(pack.id, previewState, reducedMotion) {
        if (reducedMotion) {
            elapsedMs = 0L
            fallbackTick = 0
            return@LaunchedEffect
        }
        val start = SystemClock.elapsedRealtime()
        while (true) {
            elapsedMs = SystemClock.elapsedRealtime() - start
            fallbackTick++
            delay(100L)
        }
    }

    val frameBmp = remember(extRenderer, previewState, elapsedMs, fallbackTick, reducedMotion) {
        extRenderer.getFrameBitmap(previewState, elapsedMs, fallbackTick, reducedMotion)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceSoft),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.blossom.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (frameBmp != null) {
                        Image(
                            bitmap = frameBmp.asImageBitmap(),
                            contentDescription = "${pack.displayName} ${previewState.label} preview",
                            filterQuality = if (pack.isPixelArt) FilterQuality.None else FilterQuality.Low,
                            modifier = Modifier.size(76.dp),
                        )
                    } else {
                        Icon(Icons.Default.Pets, contentDescription = null, tint = accent)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${pack.displayName} — Animation Gallery",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "State: ${previewState.label} (${previewState.wireKey})",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (extRenderer.supportsState(previewState)) {
                            "Native extended animation (${pack.extendedAnimations?.states?.size ?: 0} states)"
                        } else {
                            "Mapped to v3 action: ${previewState.v3Fallback.name.lowercase()}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ExtendedAnimState.entries.forEach { state ->
                    FilterChip(
                        selected = state == previewState,
                        onClick = { onSelectState(state) },
                        label = { Text(state.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }
    }
}
