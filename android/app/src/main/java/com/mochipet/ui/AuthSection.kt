package com.mochipet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mochipet.firebase.AuthUser
import com.mochipet.ui.theme.MochiTheme

@Composable
fun FirebaseAccountCard(
    user: AuthUser?,
    busy: Boolean,
    errorMessage: String?,
    onEmailSignIn: (email: String, password: String) -> Unit,
    onEmailSignUp: (email: String, password: String, displayName: String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onPasswordReset: (email: String) -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MochiTheme.colors
    val focusManager = LocalFocusManager.current

    var isRegisterMode by rememberSaveable { mutableStateOf(false) }
    var displayName by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var showSignOutConfirm by rememberSaveable { mutableStateOf(false) }

    var emailError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }

    fun submitEmailAuth() {
        val trimmedEmail = email.trim()
        emailError = when {
            trimmedEmail.isEmpty() -> "Enter your email address."
            !trimmedEmail.contains("@") -> "Enter a valid email address (e.g., name@example.com)."
            else -> null
        }
        passwordError = when {
            password.isEmpty() -> "Enter your password."
            isRegisterMode && password.length < 6 -> "Use at least 6 characters for your password."
            else -> null
        }
        if (emailError != null || passwordError != null) return
        if (isRegisterMode) {
            onEmailSignUp(trimmedEmail, password, displayName.trim())
        } else {
            onEmailSignIn(trimmedEmail, password)
        }
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            title = { Text("Sign Out of Firebase?") },
            text = {
                Text("Cloud sync will pause on this device until you sign in again. Local pet data stays safe.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutConfirm = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error),
                ) { Text("Sign Out") }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) { Text("Cancel") }
            },
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (user != null) Icons.Default.CloudDone else Icons.Default.AccountCircle,
                    contentDescription = null,
                    tint = if (user != null) colors.success else colors.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (user != null) "Firebase Cloud Connected" else "Firebase Account",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (user != null) {
                            "${user.label} • Firestore Sync Active"
                        } else {
                            "Sign in with Email or Google to sync your companion & memories"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (user != null) {
                user.email?.let { userEmail ->
                    Text(
                        text = "Email: $userEmail",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (user.providerIds.isNotEmpty()) {
                    val providersText = user.providerIds.joinToString(", ") {
                        when (it) {
                            "google.com" -> "Google"
                            "password" -> "Email/Password"
                            else -> it
                        }
                    }
                    Text(
                        text = "Provider: $providersText",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onSyncNow,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Now", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { showSignOutConfirm = true },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sign Out", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = !isRegisterMode,
                        onClick = {
                            isRegisterMode = false
                            emailError = null
                            passwordError = null
                        },
                        label = { Text("Sign In") },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = isRegisterMode,
                        onClick = {
                            isRegisterMode = true
                            emailError = null
                            passwordError = null
                        },
                        label = { Text("Create Account") },
                        modifier = Modifier.weight(1f),
                    )
                }

                if (isRegisterMode) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Name (Optional)") },
                        placeholder = { Text("e.g., Kasun…") },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        if (emailError != null) emailError = null
                    },
                    label = { Text("Email") },
                    placeholder = { Text("you@example.com…") },
                    singleLine = true,
                    enabled = !busy,
                    isError = emailError != null,
                    supportingText = emailError?.let { err -> { Text(err) } },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        if (passwordError != null) passwordError = null
                    },
                    label = { Text("Password") },
                    placeholder = { Text("At least 6 characters…") },
                    singleLine = true,
                    enabled = !busy,
                    isError = passwordError != null,
                    supportingText = passwordError?.let { err -> { Text(err) } },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            submitEmailAuth()
                        },
                    ),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                errorMessage?.let { err ->
                    Text(
                        text = err,
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Button(
                    onClick = { submitEmailAuth() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (busy) {
                            if (isRegisterMode) "Creating Account…" else "Signing In…"
                        } else {
                            if (isRegisterMode) "Create Account with Email" else "Sign In with Email"
                        },
                    )
                }

                if (!isRegisterMode) {
                    TextButton(
                        onClick = {
                            val trimmed = email.trim()
                            if (trimmed.isBlank() || !trimmed.contains("@")) {
                                emailError = "Enter your account email first to receive a reset link."
                            } else {
                                emailError = null
                                onPasswordReset(trimmed)
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text("Forgot Password?", style = MaterialTheme.typography.bodySmall)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f))
                    Text(
                        text = "  OR  ",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f))
                }

                OutlinedButton(
                    onClick = onGoogleSignIn,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Sign In with Google", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
