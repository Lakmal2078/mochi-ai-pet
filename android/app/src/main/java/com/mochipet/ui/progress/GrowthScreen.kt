package com.mochipet.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.mochipet.gamification.GamificationEngine
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetState
import com.mochipet.ui.theme.MochiTheme
import java.text.NumberFormat

@Composable
fun GrowthScreen(
    petState: PetState,
    memories: List<PetMemory>,
    onAddMemory: (fact: String, category: String) -> Unit,
    onDeleteMemory: (String) -> Unit,
) {
    val colors = MochiTheme.colors
    val intFormat = remember { NumberFormat.getIntegerInstance() }
    val progress = remember(petState.xp) { GamificationEngine.progressWithinLevel(petState.xp) }

    var selectedCategory by rememberSaveable { mutableStateOf("all") }
    var newMemoryFact by rememberSaveable { mutableStateOf("") }
    var newMemoryCategory by rememberSaveable { mutableStateOf("preference") }
    var factError by remember { mutableStateOf<String?>(null) }
    var pendingDeleteMemory by remember { mutableStateOf<PetMemory?>(null) }

    val categories = listOf("all", "name", "preference", "work", "goal", "routine", "general")
    val filteredMemories = remember(memories, selectedCategory) {
        if (selectedCategory == "all") memories else memories.filter { it.category == selectedCategory }
    }

    fun submitMemory() {
        val trimmed = newMemoryFact.trim()
        if (trimmed.isEmpty()) {
            factError = "Enter a fact for ${petState.petName} to remember."
            return
        }
        factError = null
        onAddMemory(trimmed, newMemoryCategory)
        newMemoryFact = ""
    }

    pendingDeleteMemory?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMemory = null },
            title = { Text("Delete Memory?") },
            text = { Text("Remove “${target.fact}” from ${petState.petName}’s memory?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteMemory(target.id)
                        pendingDeleteMemory = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error),
                ) { Text("Delete Memory") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteMemory = null }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Companion Growth Hero Card
        item(key = "growth_hero") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = colors.surfaceSoft),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${petState.growthStage.emoji} ${petState.growthStage.displayName}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = petState.growthStage.tagline,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.primary,
                        ) {
                            Text(
                                text = "Lv.${intFormat.format(petState.level)}",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = colors.onPrimary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .semantics {
                                contentDescription = "${progress.currentLevelXp} of ${progress.xpForNextLevel} XP to Level ${petState.level + 1}"
                            },
                        color = colors.primary,
                        trackColor = colors.surface,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${intFormat.format(progress.currentLevelXp)} / ${intFormat.format(progress.xpForNextLevel)} XP to Level ${intFormat.format(petState.level + 1)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.textMuted,
                        )
                        Text(
                            text = "🔥 ${intFormat.format(petState.streakDays)}-day streak",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = colors.primary,
                        )
                    }

                    // Growth Evolution Stages Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PetGrowthStage.entries.forEach { stage ->
                            val reached = petState.level >= stage.minLevel
                            val stageState = if (reached) "Unlocked" else "Locked"
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "${stage.displayName}, Level ${stage.minLevel} and above, $stageState"
                                    },
                                shape = RoundedCornerShape(10.dp),
                                color = if (reached) colors.surface else colors.surface.copy(alpha = 0.45f),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(stage.emoji, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "Lv.${stage.minLevel}+",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                                        color = if (reached) colors.primary else colors.textMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Achievement Badges Section
        item(key = "achievements_header") {
            Text(
                text = "Achievements (${petState.unlockedBadges.size}/${GamificationEngine.BADGE_CATALOG.size})",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
            )
        }

        item(key = "achievements_grid") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GamificationEngine.BADGE_CATALOG.chunked(2).forEach { rowBadges ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowBadges.forEach { badge ->
                            val unlocked = badge.id in petState.unlockedBadges
                            val statusText = if (unlocked) "Unlocked" else "Locked"
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "${badge.title}, $statusText. ${badge.description}"
                                    }
                                    .border(
                                        width = if (unlocked) 1.5.dp else 1.dp,
                                        color = if (unlocked) colors.primary else colors.blossom.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(14.dp),
                                    ),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (unlocked) colors.surfaceSoft else colors.surface,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "${if (unlocked) badge.emoji else "🔒"} ${badge.title}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (unlocked) colors.textPrimary else colors.textMuted,
                                    )
                                    Text(
                                        text = badge.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted,
                                    )
                                }
                            }
                        }
                        if (rowBadges.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        item(key = "memories_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Long-Term Memories (${memories.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${petState.petName} automatically remembers facts from your chats and uses them to personalize replies.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newMemoryFact,
                        onValueChange = {
                            newMemoryFact = it
                            if (factError != null) factError = null
                        },
                        label = { Text("Teach ${petState.petName} a fact…") },
                        placeholder = { Text("e.g., I love matcha tea…") },
                        isError = factError != null,
                        supportingText = factError?.let { err -> { Text(err) } },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitMemory() }),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    FilledTonalButton(
                        onClick = { submitMemory() },
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Text("Save Memory")
                    }
                }

                // Category Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = {
                                selectedCategory = cat
                                if (cat != "all") newMemoryCategory = cat
                            },
                            label = { Text(cat.replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
            }
        }

        if (filteredMemories.isEmpty()) {
            item(key = "memories_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceSoft)
                        .padding(16.dp),
                ) {
                    Text(
                        text = "No memories in this category yet. Chat with ${petState.petName} or add one above!",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
            }
        } else {
            items(filteredMemories, key = { it.id }) { mem ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mem.fact,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "${mem.category.replaceFirstChar { it.uppercase() }} • ${if (mem.source == "ai") "Learned from chat" else "Added by you"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted,
                            )
                        }
                        IconButton(onClick = { pendingDeleteMemory = mem }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete memory: ${mem.fact}",
                                tint = colors.textMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}
