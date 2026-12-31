package com.mochipet

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.mochipet.ai.CompanionBrain
import com.mochipet.ai.HybridAiEngine
import com.mochipet.data.PetStore
import com.mochipet.firebase.FirebaseAuthManager
import com.mochipet.firebase.FirestoreRepository
import com.mochipet.voice.VoiceInteractionManager

/**
 * Lightweight dependency container shared across Activities, ViewModels, and Services.
 */
class MochiAppContainer(application: Application) {
    val store: PetStore = PetStore(application)
    val hybridAiEngine: HybridAiEngine = HybridAiEngine()
    val companionBrain: CompanionBrain = CompanionBrain(hybridAiEngine)
    val authManager: FirebaseAuthManager by lazy { FirebaseAuthManager() }
    val firestoreRepo: FirestoreRepository by lazy { FirestoreRepository() }
    val voiceManager: VoiceInteractionManager by lazy { VoiceInteractionManager(application) }
}

class MochiApplication : Application() {

    lateinit var container: MochiAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        installAppCheck()
        container = MochiAppContainer(this)
    }

    private fun installAppCheck() {
        runCatching {
            val providerFactory = if (BuildConfig.DEBUG) {
                val cls = Class.forName("com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory")
                cls.getMethod("getInstance").invoke(null) as com.google.firebase.appcheck.AppCheckProviderFactory
            } else {
                PlayIntegrityAppCheckProviderFactory.getInstance()
            }
            Firebase.appCheck.installAppCheckProviderFactory(providerFactory)
        }
    }
}
