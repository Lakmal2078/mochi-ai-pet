package com.mochipet.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class VoiceProfile(
    val pitch: Float,
    val speechRate: Float,
)

/**
 * Native Android Voice Interaction manager providing zero-cost offline-capable
 * Speech-to-Text (`SpeechRecognizer`) and species-tuned Text-to-Speech (`TextToSpeech`).
 */
class VoiceInteractionManager(private val appContext: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    init {
        initTts()
    }

    private fun initTts() {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.language = Locale.US
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isSpeaking.value = true
                        }

                        override fun onDone(utteranceId: String?) {
                            _isSpeaking.value = false
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _isSpeaking.value = false
                        }
                    })
                }
            }
        }
    }

    fun speak(text: String, species: String = "cat", localeTag: String = "en-US") {
        val clean = sanitizeForSpeech(text)
        if (clean.isBlank() || !ttsReady) return
        val engine = tts ?: return
        val profile = voiceProfileForSpecies(species)
        mainHandler.post {
            runCatching {
                val hasSinhala = clean.any { it in '\u0D80'..'\u0DFF' }
                val targetLocale = if (hasSinhala) Locale.forLanguageTag("si-LK") else Locale.forLanguageTag(localeTag)
                val langSupport = engine.isLanguageAvailable(targetLocale)
                if (langSupport >= TextToSpeech.LANG_AVAILABLE) {
                    engine.language = targetLocale
                } else {
                    engine.language = Locale.US
                }
                engine.setPitch(profile.pitch)
                engine.setSpeechRate(profile.speechRate)
                engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            runCatching { tts?.stop() }
            _isSpeaking.value = false
        }
    }

    fun isRecognitionAvailable(): Boolean {
        return runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
    }

    fun startListening(
        localeTag: String = "en-US",
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        mainHandler.post {
            if (!isRecognitionAvailable()) {
                onError("Speech recognition service is unavailable on this device.")
                return@post
            }
            stopSpeaking()
            stopListeningInternal()

            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
            if (sr == null) {
                onError("Could not start voice recognizer.")
                return@post
            }
            recognizer = sr
            _partialTranscript.value = ""
            _isListening.value = true

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isListening.value = true
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    _isListening.value = false
                }

                override fun onError(error: Int) {
                    _isListening.value = false
                    _partialTranscript.value = ""
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — try speaking again."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
                        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs network or offline language pack."
                        else -> "Voice input stopped (code $error)."
                    }
                    onError(msg)
                }

                override fun onResults(results: Bundle?) {
                    _isListening.value = false
                    _partialTranscript.value = ""
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (spoken.isNotEmpty()) {
                        onResult(spoken)
                    } else {
                        onError("Didn't catch that — try again.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        _partialTranscript.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag.ifBlank { "en-US" })
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            runCatching { sr.startListening(intent) }.onFailure {
                _isListening.value = false
                onError("Failed to start microphone listener.")
            }
        }
    }

    fun stopListening() {
        mainHandler.post { stopListeningInternal() }
    }

    private fun stopListeningInternal() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
        _isListening.value = false
        _partialTranscript.value = ""
    }

    fun release() {
        stopListening()
        stopSpeaking()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }

    companion object {
        fun voiceProfileForSpecies(species: String): VoiceProfile = when (species.lowercase()) {
            "cat" -> VoiceProfile(pitch = 1.24f, speechRate = 1.04f)
            "bird" -> VoiceProfile(pitch = 1.32f, speechRate = 1.12f)
            "dog" -> VoiceProfile(pitch = 1.10f, speechRate = 1.08f)
            "fox" -> VoiceProfile(pitch = 1.08f, speechRate = 1.06f)
            "ghost" -> VoiceProfile(pitch = 1.18f, speechRate = 0.96f)
            "dragon" -> VoiceProfile(pitch = 0.90f, speechRate = 0.98f)
            "robot", "android" -> VoiceProfile(pitch = 0.96f, speechRate = 1.02f)
            else -> VoiceProfile(pitch = 1.15f, speechRate = 1.02f)
        }

        fun sanitizeForSpeech(raw: String): String {
            return raw
                .replace("ฅ^•ﻌ•^ฅ", "")
                .replace(Regex("[*_`~#]"), " ")
                .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF\\u2600-\\u27BF]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
