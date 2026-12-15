package com.streamnext.app.ui.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.streamnext.app.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "CineHubAuth"

data class LocalSessionState(
    val isActive: Boolean = false,
    val userId: String = "local_invitado",
    val displayName: String = "Modo Local"
)

object LocalSessionStore {
    private const val PREFS_NAME = "cinehub_local_auth"
    private const val KEY_ACTIVE = "non_google_active"
    private const val KEY_DISPLAY_NAME = "non_google_display_name"
    private const val KEY_USER_ID = "non_google_user_id"

    fun load(context: Context): LocalSessionState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val active = prefs.getBoolean(KEY_ACTIVE, false)
        val name = prefs.getString(KEY_DISPLAY_NAME, "Modo Local").orEmpty().ifBlank { "Modo Local" }
        val userId = prefs.getString(KEY_USER_ID, "local_invitado").orEmpty().ifBlank { "local_invitado" }
        return LocalSessionState(
            isActive = active,
            userId = if (userId.startsWith("local_")) userId else "local_invitado",
            displayName = name
        )
    }

    fun startNonGoogleSession(context: Context, displayName: String): LocalSessionState {
        val cleanName = displayName.trim().take(32).ifBlank { "Modo Local" }
        val slug = cleanName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifBlank { "invitado" }
        val localId = "local_$slug"
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_DISPLAY_NAME, cleanName)
            .putString(KEY_USER_ID, localId)
            .apply()
        return LocalSessionState(
            isActive = true,
            userId = localId,
            displayName = cleanName
        )
    }

    fun clear(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_ACTIVE, false)
            .apply()
    }
}

fun isGoogleSignInPossible(context: Context): Boolean {
    return try {
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (e: Exception) {
            ""
        }
        if (clientId.isBlank() || clientId.contains("remixed") || clientId.contains("placeholder")) {
            return false
        }
        val pm = context.packageManager
        val gmsAvailable = runCatching {
            pm.getPackageInfo("com.google.android.gms", 0) != null
        }.getOrDefault(false)

        gmsAvailable
    } catch (e: Exception) {
        false
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    if (!isGoogleSignInPossible(context)) {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (e: Exception) {
        onUnauthenticated()
        return
    }

    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()

    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val result = withTimeoutOrNull(2500L) {
                credentialManager.getCredential(context, request)
            }
            if (result == null) {
                onUnauthenticated()
                return@launch
            }
            val credential = result.credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                val authCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
                Firebase.auth.signInWithCredential(authCredential).await()
                LocalSessionStore.clear(context)
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Auto sign-in skipped: ${e.message}")
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (e: Exception) {
        onAuthError("Falta la configuración de Google Sign-In en este proyecto.")
        return
    }
    if (!isGoogleSignInPossible(context)) {
        onAuthError("Google Play Services no está disponible en este dispositivo. Puedes usar «Iniciar sesión sin Google».")
        return
    }

    val activity = context as? Activity
    if (activity == null) {
        onAuthError("No se pudo iniciar el selector de cuentas.")
        return
    }

    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        try {
            val result = credentialManager.getCredential(activity, request)
            val credential = result.credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                val authCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
                Firebase.auth.signInWithCredential(authCredential).await()
                LocalSessionStore.clear(context)
                onAuthSuccess()
            } else {
                onAuthError("Tipo de credencial inesperado.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In failed", e)
            onAuthError(e.localizedMessage ?: "No se pudo iniciar sesión con Google.")
        }
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    context: Context? = null,
    onSignOutComplete: () -> Unit = {}
) {
    context?.let { LocalSessionStore.clear(it) }
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
