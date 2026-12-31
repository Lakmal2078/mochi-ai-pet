package com.mochipet.firebase

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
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
 * Manages Firebase Authentication with Email/Password and Google Sign-In.
 *
 * Google Sign-In uses a 3-tier resilient flow:
 * 1. Credential Manager with [GetSignInWithGoogleOption] (official explicit button flow)
 * 2. Credential Manager with [GetGoogleIdOption] (fallback)
 * 3. Firebase Auth [OAuthProvider] ("google.com") Chrome Custom Tab flow (universal fallback)
 */
class FirebaseAuthManager(
    private val auth: FirebaseAuth = Firebase.auth,
) {
    companion object {
        private const val TAG = "MochiAuth"
    }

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
        require(trimmed.isNotEmpty()) { "Please enter your email address." }
        auth.sendPasswordResetEmail(trimmed).await()
        Unit
    }

    /**
     * Launches Google Sign-In using Credential Manager ([GetSignInWithGoogleOption] ->
     * [GetGoogleIdOption]) and falls back to Firebase Auth OAuth web flow if Credential Manager
     * is unavailable or misconfigured on the device.
     */
    suspend fun signInWithGoogle(context: Context): Result<AuthUser> = runCatching {
        val activity = context.findActivity()
            ?: error("Unable to locate an active Activity for Google Sign-In.")
        val webClientId = resolveDefaultWebClientId(activity)

        if (webClientId != null) {
            val credentialManager = CredentialManager.create(activity)

            // Tier 1: Explicit "Sign in with Google" button flow (immune to One Tap cooldowns)
            val buttonResponse = tryCredentialRequest(
                credentialManager = credentialManager,
                activity = activity,
                request = GetCredentialRequest.Builder()
                    .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
                    .build(),
                tierLabel = "GetSignInWithGoogleOption",
            )
            if (buttonResponse != null) {
                return@runCatching signInWithGoogleCredentialResponse(buttonResponse)
            }

            // Tier 2: General Google ID option fallback
            val googleIdResponse = tryCredentialRequest(
                credentialManager = credentialManager,
                activity = activity,
                request = GetCredentialRequest.Builder()
                    .addCredentialOption(
                        GetGoogleIdOption.Builder()
                            .setFilterByAuthorizedAccounts(false)
                            .setServerClientId(webClientId)
                            .setAutoSelectEnabled(false)
                            .build(),
                    )
                    .build(),
                tierLabel = "GetGoogleIdOption",
            )
            if (googleIdResponse != null) {
                return@runCatching signInWithGoogleCredentialResponse(googleIdResponse)
            }
        }

        // Tier 3: Universal Firebase Auth OAuth web flow (Chrome Custom Tab)
        Log.i(TAG, "Falling back to Firebase OAuthProvider google.com flow")
        val provider = OAuthProvider.newBuilder("google.com")
            .addCustomParameter("prompt", "select_account")
            .build()
        val authResult = auth.startActivityForSignInWithProvider(activity, provider).await()
        val fbUser = authResult.user ?: error("Google Sign-In succeeded without user record.")
        fbUser.toAuthUser()
    }

    private suspend fun tryCredentialRequest(
        credentialManager: CredentialManager,
        activity: Activity,
        request: GetCredentialRequest,
        tierLabel: String,
    ): GetCredentialResponse? {
        return try {
            credentialManager.getCredential(context = activity, request = request)
        } catch (cancel: GetCredentialCancellationException) {
            throw IllegalStateException("Google Sign-In was cancelled.", cancel)
        } catch (e: GetCredentialException) {
            Log.w(TAG, "$tierLabel failed (${e.type}): ${e.errorMessage}", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "$tierLabel unexpected error: ${e.message}", e)
            null
        }
    }

    private suspend fun signInWithGoogleCredentialResponse(response: GetCredentialResponse): AuthUser {
        val credential = response.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            val authResult = auth.signInWithCredential(firebaseCredential).await()
            val fbUser = authResult.user ?: error("Google Sign-In succeeded without user record.")
            return fbUser.toAuthUser()
        }
        error("Unexpected credential type received from Credential Manager.")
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

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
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
