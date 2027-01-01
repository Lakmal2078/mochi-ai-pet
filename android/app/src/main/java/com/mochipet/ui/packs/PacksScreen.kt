package com.mochipet.ui.packs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.model.PetPackManifest
import com.mochipet.sprite.SpriteSheetRenderer
import com.mochipet.ui.theme.MochiColors
import com.mochipet.ui.theme.parseHexColor

@Composable
fun PacksScreen(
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
            text = "Built-in & Custom Companions (${packs.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(packs, key = { it.id }) { pack ->
                val isSelected = pack.id == activePetId
                val accent = remember(pack.themeColor) { parseHexColor(pack.themeColor) }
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
                                text = pack.description.ifBlank { pack.id },
                                style = MaterialTheme.typography.bodySmall,
                                color = MochiColors.TextMuted,
                            )
                            Text(
                                text = "🎙️ ${pack.voice.styleLabel} • ${pack.specialAction.emoji} ${pack.specialAction.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MochiColors.Primary,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "Species: ${pack.species} • Speed: ${pack.walkSpeed}",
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
