package com.mochipet.ai

data class LocalReply(val text: String, val mood: String)

object LocalPersonality {
    fun reply(message: String, petName: String = "Mochi"): LocalReply {
        val text = message.lowercase()
        return when {
            listOf("hello", "hi", "hey", "ආයුබෝවන්", "හායි", "හෙලෝ").any { text.contains(it) } ->
                LocalReply("Mrrp! හෙලෝ! මම $petName. අද අපි මොනවද කරන්නේ? ฅ^•ﻌ•^ฅ", "happy")

            listOf("sleep", "tired", "නිදි", "නිදා", "මහන්සි").any { text.contains(it) } ->
                LocalReply("Mmm... මටත් ටිකක් නිදිමතයි. පොඩි විවේකයක් ගමුද? 💤", "sleepy")

            listOf("work", "code", "coding", "වැඩ", "කෝඩ්", "build").any { text.contains(it) } ->
                LocalReply("ඔයාට පුළුවන්! මම මෙතනින් cheer කරනවා. Nyaa! ✨", "working")

            listOf("name", "නම").any { text.contains(it) } ->
                LocalReply("මගේ නම $petName! ඔයාගේ Linux සහ Android දෙකේම ඉන්න පුංචි AI යාළුවා. 🐾", "happy")

            listOf("love", "cute", "හොඳයි", "ලස්සන", "ආදරෙයි").any { text.contains(it) } ->
                LocalReply("Purrr~ ස්තූතියි! ඔයාත් හරිම හොඳයි! 💖🐾", "excited")

            else ->
                LocalReply("Nyaa~ මට තව කියන්න! ඔයා කියන දේ අහගෙන ඉන්න මම කැමතියි. 🐾", "idle")
        }
    }
}
