package com.mochipet.ai

import com.mochipet.model.PetPackManifest

data class LocalReply(val text: String, val mood: String)

object LocalPersonality {

    fun reply(message: String, petName: String = "Mochi"): LocalReply {
        return reply(message, petName, null)
    }

    fun reply(message: String, petName: String, pack: PetPackManifest?): LocalReply {
        val text = message.lowercase()
        val species = pack?.species?.lowercase() ?: "cat"
        val voice = speciesVoice(species)

        return when {
            listOf("hello", "hi", "hey", "ආයුබෝවන්", "හායි", "හෙලෝ").any { text.contains(it) } ->
                LocalReply("${voice.greeting} හෙලෝ! මම $petName. අද අපි මොනවද කරන්නේ? ${voice.emoji}", "happy")

            listOf("sleep", "tired", "නිදි", "නිදා", "මහන්සි").any { text.contains(it) } ->
                LocalReply(pack?.personality?.sleep?.firstOrNull()
                    ?: "Mmm... මටත් ටිකක් නිදිමතයි. පොඩි විවේකයක් ගමුද? 💤", "sleepy")

            listOf("work", "code", "coding", "වැඩ", "කෝඩ්", "build").any { text.contains(it) } ->
                LocalReply(pack?.personality?.coding?.firstOrNull()
                    ?: "ඔයාට පුළුවන්! මම මෙතනින් cheer කරනවා. ${voice.cheer} ✨", "working")

            listOf("music", "song", "සින්දු", "ගීත").any { text.contains(it) } ->
                LocalReply(pack?.personality?.music?.firstOrNull()
                    ?: "සින්දු අහමුද? මාත් තාලෙට නටනවා! 🎵 ${voice.emoji}", "excited")

            listOf("game", "play", "සෙල්ලම්").any { text.contains(it) } ->
                LocalReply(pack?.personality?.gaming?.firstOrNull()
                    ?: "සෙල්ලම් කරමු! ${voice.cheer} 🎮", "playful")

            listOf("food", "eat", "hungry", "කෑම", "බඩගිනි").any { text.contains(it) } ->
                LocalReply(pack?.personality?.feed?.firstOrNull()
                    ?: "රසයි! තව ඕනෙ! 🍙 ${voice.emoji}", "excited")

            listOf("name", "නම").any { text.contains(it) } ->
                LocalReply("මගේ නම $petName! ඔයාගේ Linux සහ Android දෙකේම ඉන්න පුංචි AI යාළුවා. ${voice.emoji}", "happy")

            listOf("love", "cute", "හොඳයි", "ලස්සන", "ආදරෙයි").any { text.contains(it) } ->
                LocalReply("${voice.happy} ස්තූතියි! ඔයාත් හරිම හොඳයි! 💖${voice.emoji}", "excited")

            else ->
                LocalReply("${voice.cheer} මට තව කියන්න! ඔයා කියන දේ අහගෙන ඉන්න මම කැමතියි. ${voice.emoji}", "idle")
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
