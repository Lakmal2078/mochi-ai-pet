package com.mochipet.firebase

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.auth.auth
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

data class AuthUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val isEmailVerified: Boolean,
    val providerIds: List<String>,
) {
    val label: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: email?.takeIf { it.isNotBlank() }
            ?: uid.take(8)
}

/**
 * Manages Firebase Authentication with Email/Password and Google Sign-In (Credential Manager).
 */
class FirebaseAuthManager(
    private val auth: FirebaseAuth = Firebase.auth,
) {
    val currentUser: AuthUser?
        get() = auth.currentUser?.toAuthUser()

    fun observeAuthState(): Flow<AuthUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser?.toAuthUser())
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String? = null,
    ): Result<AuthUser> = runCatching {
        FirestoreCodec.validateEmailPassword(email, password)?.let { error(it) }
        val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
        val fbUser = result.user ?: error("Account creation succeeded without user record.")
        val cleanName = displayName?.trim()?.take(80).orEmpty()
        if (cleanName.isNotEmpty()) {
            val profileUpdate = UserProfileChangeRequest.Builder()
                .setDisplayName(cleanName)
                .build()
            fbUser.updateProfile(profileUpdate).await()
        }
        (auth.currentUser ?: fbUser).toAuthUser()
    }

    suspend fun signInWithEmail(email: String, password: String): Result<AuthUser> = runCatching {
        FirestoreCodec.validateEmailPassword(email, password)?.let { error(it) }
        val result = auth.signInWithEmailAndPassword(email.trim(), password).await()
        val fbUser = result.user ?: error("Sign-in succeeded without user record.")
        fbUser.toAuthUser()
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        val trimmed = email.trim()
        require(trimmed.isNotEmpty()) { "කරුණාකර Email ලිපිනය ඇතුළත් කරන්න." }
        auth.sendPasswordResetEmail(trimmed).await()
        Unit
    }

    /**
     * Launches Google Sign-In via Android Credential Manager and exchanges the Google ID token
     * with Firebase Authentication.
     *
     * Requires an Activity [Context] so Credential Manager can display the account picker sheet.
     */
    suspend fun signInWithGoogle(activityContext: Context): Result<AuthUser> = runCatching {
        val webClientId = resolveDefaultWebClientId(activityContext)
            ?: error("Google Sign-In Web Client ID (default_web_client_id) සොයාගත නොහැක.")

        val credentialManager = CredentialManager.create(activityContext)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val response = try {
            credentialManager.getCredential(
                context = activityContext,
                request = request,
            )
        } catch (_: GetCredentialCancellationException) {
            error("Google Sign-In අවලංගු කරන ලදී.")
        } catch (_: NoCredentialException) {
            error("මෙම උපාංගයේ Google ගිණුමක් සොයාගත නොහැක. කරුණාකර Google ගිණුමක් එක් කරන්න.")
        }

        val credential = response.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            val authResult = auth.signInWithCredential(firebaseCredential).await()
            val fbUser = authResult.user ?: error("Google Sign-In succeeded without user record.")
            fbUser.toAuthUser()
        } else {
            error("Unexpected credential type received from Credential Manager.")
        }
    }

    suspend fun signOut(context: Context? = null) {
        auth.signOut()
        if (context != null) {
            runCatching {
                CredentialManager.create(context)
                    .clearCredentialState(ClearCredentialStateRequest())
            }
        }
    }

    private fun resolveDefaultWebClientId(context: Context): String? {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId == 0) return null
        return runCatching { context.getString(resId).trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun FirebaseUser.toAuthUser(): AuthUser = AuthUser(
        uid = uid,
        email = email,
        displayName = displayName,
        isEmailVerified = isEmailVerified,
        providerIds = providerData.map { it.providerId }.filter { it != "firebase" },
    )
}
