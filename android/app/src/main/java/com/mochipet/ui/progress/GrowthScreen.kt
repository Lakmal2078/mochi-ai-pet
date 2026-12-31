package com.mochipet.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochipet.gamification.GamificationEngine
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetMemory
import com.mochipet.model.PetState
import com.mochipet.ui.theme.MochiColors

@Composable
fun GrowthScreen(
    petState: PetState,
    memories: List<PetMemory>,
    onAddMemory: (fact: String, category: String) -> Unit,
    onDeleteMemory: (String) -> Unit,
) {
    val progress = remember(petState.xp) { GamificationEngine.progressWithinLevel(petState.xp) }
    var selectedCategory by remember { mutableStateOf("all") }
    var newMemoryFact by remember { mutableStateOf("") }
    var newMemoryCategory by remember { mutableStateOf("preference") }

    val categories = listOf("all", "name", "preference", "work", "goal", "routine", "general")
    val filteredMemories = remember(memories, selectedCategory) {
        if (selectedCategory == "all") memories else memories.filter { it.category == selectedCategory }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Companion Growth Hero Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MochiColors.SurfaceSoft),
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
                    Column {
                        Text(
                            text = "${petState.growthStage.emoji} ${petState.growthStage.displayName}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = petState.growthStage.tagline,
                            style = MaterialTheme.typography.bodySmall,
                            color = MochiColors.TextMuted,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MochiColors.Primary,
                    ) {
                        Text(
                            text = "Lv. ${petState.level}",
                            color = MochiColors.Surface,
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
                        .clip(RoundedCornerShape(999.dp)),
                    color = MochiColors.Primary,
                    trackColor = MochiColors.Surface,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${progress.currentLevelXp} / ${progress.xpForNextLevel} XP to Level ${petState.level + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MochiColors.TextMuted,
                    )
                    Text(
                        text = "🔥 ${petState.streakDays}-day streak",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MochiColors.Primary,
                    )
                }

                // Growth Evolution Stages Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PetGrowthStage.entries.forEach { stage ->
                        val reached = petState.level >= stage.minLevel
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = if (reached) MochiColors.Surface else MochiColors.Surface.copy(alpha = 0.45f),
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(stage.emoji, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Lv.${stage.minLevel}+",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                                    color = if (reached) MochiColors.Primary else MochiColors.TextMuted,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Achievement Badges Section
        Text(
            text = "Achievements (${petState.unlockedBadges.size}/${GamificationEngine.BADGE_CATALOG.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GamificationEngine.BADGE_CATALOG.chunked(2).forEach { rowBadges ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowBadges.forEach { badge ->
                        val unlocked = badge.id in petState.unlockedBadges
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    width = if (unlocked) 1.5.dp else 1.dp,
                                    color = if (unlocked) MochiColors.Primary else MochiColors.Blossom.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(14.dp),
                                ),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (unlocked) MochiColors.SurfaceSoft else MochiColors.Surface,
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
                                    color = if (unlocked) MochiColors.TextPrimary else MochiColors.TextMuted,
                                )
                                Text(
                                    text = badge.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MochiColors.TextMuted,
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

        HorizontalDivider()

        // Long-Term Memories Section
        Text(
            text = "Long-Term Memories (${memories.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "${petState.petName} automatically remembers facts from your chats and uses them to personalize replies.",
            style = MaterialTheme.typography.bodySmall,
            color = MochiColors.TextMuted,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newMemoryFact,
                onValueChange = { newMemoryFact = it },
                label = { Text("Teach ${petState.petName} a fact...") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            FilledTonalButton(
                onClick = {
                    if (newMemoryFact.isNotBlank()) {
                        onAddMemory(newMemoryFact, newMemoryCategory)
                        newMemoryFact = ""
                    }
                },
            ) {
                Text("Save")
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

        if (filteredMemories.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MochiColors.SurfaceSoft)
                    .padding(16.dp),
            ) {
                Text(
                    text = "No memories in this category yet. Chat with ${petState.petName} or add one above!",
                    style = MaterialTheme.typography.bodySmall,
                    color = MochiColors.TextMuted,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filteredMemories.forEach { mem ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MochiColors.Surface),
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
                                    color = MochiColors.TextPrimary,
                                )
                                Text(
                                    text = "${mem.category.replaceFirstChar { it.uppercase() }} • ${if (mem.source == "ai") "Learned from chat" else "Added by you"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MochiColors.TextMuted,
                                )
                            }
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
        }
    }
}
