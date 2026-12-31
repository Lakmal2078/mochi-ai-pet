package com.mochipet.ai

import com.mochipet.model.PetEmotion
import com.mochipet.model.PetPackManifest

data class LocalReply(val text: String, val mood: String)

object LocalPersonality {

    fun reply(message: String, petName: String = "Mochi"): LocalReply {
        return reply(message, petName, null, PetEmotion.HAPPY, null)
    }

    fun reply(message: String, petName: String, pack: PetPackManifest?): LocalReply {
        return reply(message, petName, pack, PetEmotion.HAPPY, null)
    }

    fun reply(
        message: String,
        petName: String,
        pack: PetPackManifest?,
        currentEmotion: PetEmotion,
        ownerName: String? = null,
    ): LocalReply {
        val text = message.lowercase()
        val species = pack?.species?.lowercase() ?: "cat"
        val voice = speciesVoice(species)
        val friendPrefix = ownerName?.takeIf { it.isNotBlank() }?.let { "$it, " } ?: ""

        return when {
            listOf("hello", "hi", "hey", "ආයුබෝවන්", "හායි", "හෙලෝ").any { text.contains(it) } -> {
                val extra = when (currentEmotion) {
                    PetEmotion.SAD -> "I missed you so much!"
                    PetEmotion.SLEEPY -> "I was just napping, glad you're here!"
                    PetEmotion.ANGRY -> "Hmph, finally checking in on me? Okay, I forgive you!"
                    else -> "What are we up to today?"
                }
                LocalReply("${voice.greeting} Hello ${friendPrefix.trimEnd(',', ' ').ifBlank { "there" }}! I'm $petName. $extra ${voice.emoji}", "happy")
            }

            listOf("sad", "lonely", "stressed", "upset", "bad day").any { text.contains(it) } ->
                LocalReply("${voice.happy} Hey ${friendPrefix}I'm right here beside you. Take a deep breath — we'll get through this together! 💖${voice.emoji}", "love")

            listOf("sleep", "tired", "නිදි", "නිදා", "මහන්සි").any { text.contains(it) } ->
                LocalReply(
                    pack?.personality?.sleep?.firstOrNull()
                        ?: "Mmm... I'm feeling sleepy too. Shall we take a quick break? 💤",
                    "sleepy",
                )

            listOf("work", "code", "coding", "වැඩ", "කෝඩ්", "build").any { text.contains(it) } ->
                LocalReply(
                    pack?.personality?.coding?.firstOrNull()
                        ?: "You've got this, ${friendPrefix}I'm cheering you on from right here! ${voice.cheer} ✨",
                    "proud",
                )

            listOf("music", "song", "සින්දු", "ගීත").any { text.contains(it) } ->
                LocalReply(
                    pack?.personality?.music?.firstOrNull()
                        ?: "Listening to music? I'm dancing to the beat! 🎵 ${voice.emoji}",
                    "excited",
                )

            listOf("game", "play", "සෙල්ලම්").any { text.contains(it) } ->
                LocalReply(
                    pack?.personality?.gaming?.firstOrNull()
                        ?: "Let's play! ${voice.cheer} 🎮",
                    "excited",
                )

            listOf("food", "eat", "hungry", "කෑම", "බඩගිනි").any { text.contains(it) } ->
                LocalReply(
                    pack?.personality?.feed?.firstOrNull()
                        ?: "Yummy! I'd love a snack! 🍙 ${voice.emoji}",
                    "excited",
                )

            listOf("name", "නම").any { text.contains(it) } ->
                LocalReply(
                    if (ownerName != null) {
                        "My name is $petName, and I remember you're $ownerName! Your little AI companion on Android and Linux. ${voice.emoji}"
                    } else {
                        "My name is $petName! Your little AI companion on both Android and Linux. ${voice.emoji}"
                    },
                    "happy",
                )

            listOf("love", "cute", "හොඳයි", "ලස්සන", "ආදරෙයි").any { text.contains(it) } ->
                LocalReply("${voice.happy} Thank you, ${friendPrefix}you're the absolute best! 💖${voice.emoji}", "love")

            else -> {
                val tone = when (currentEmotion) {
                    PetEmotion.SLEEPY -> "Yawn~ Tell me more while I curl up nearby! 💤"
                    PetEmotion.LOVE -> "${voice.happy} I love hearing from you, ${friendPrefix}tell me more! 💖"
                    else -> "${voice.cheer} Tell me more, ${friendPrefix}I love listening to you! ${voice.emoji}"
                }
                LocalReply(tone, "curious")
            }
        }
    }

    private data class SpeciesVoice(
        val greeting: String,
        val cheer: String,
        val happy: String,
        val emoji: String,
    )

    private fun speciesVoice(species: String): SpeciesVoice = when (species) {
        "dog" -> SpeciesVoice("Woof!", "Bork!", "Arf arf~", "🐕")
        "fox" -> SpeciesVoice("Yip!", "Zap!", "Cyber purr~", "🦊")
        "dragon" -> SpeciesVoice("Rawr!", "Roar!", "Rrrr~", "🐉")
        "robot" -> SpeciesVoice("Beep-boop!", "Roger!", "Happy telemetry~", "🚀")
        "ghost" -> SpeciesVoice("Boo~!", "Ooh~", "Spooky happy~", "👻")
        "android" -> SpeciesVoice("Droid!", "Build green!", "Bzzzt~", "🤖")
        "bird" -> SpeciesVoice("Chirp!", "Tweet!", "Happy flaps~", "🐦")
        else -> SpeciesVoice("Mrrp!", "Nyaa~", "Purrr~", "🐾")
    }
}
