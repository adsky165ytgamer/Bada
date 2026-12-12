package dev.bluehouse.bada.hypershare.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.MutableContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import dev.bluehouse.bada.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal tailrec fun Context?.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> =
    callbackFlow {
        val listener =
            FirebaseAuth.AuthStateListener { firebaseAuth ->
                trySend(firebaseAuth.currentUser)
            }
        addAuthStateListener(listener)
        awaitClose { removeAuthStateListener(listener) }
    }

enum class GoogleSignInMethod(val label: String) {
    FIREBASE_OAUTH("Google Web OAuth"),
    CREDENTIAL_ONE_TAP("Credential One-Tap"),
    CREDENTIAL_SIGN_IN_BUTTON("Sign in with Google Sheet"),
}

object AuthSessionManager {
    private const val TAG = "HyperShareAuth"
    private const val AUTO_SIGN_IN_TIMEOUT_MS = 3_500L

    /**
     * Checks both an active FirebaseAuth session and any pending OAuthProvider redirect result
     * before attempting silent Credential Manager auto sign-in (`GetGoogleIdOption`).
     */
    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager,
        onAuthSuccess: () -> Unit,
        onUnauthenticated: () -> Unit,
        scope: CoroutineScope,
    ) {
        if (Firebase.auth.currentUser != null) {
            onAuthSuccess()
            return
        }

        scope.launch {
            try {
                val pendingTask = Firebase.auth.pendingAuthResult
                if (pendingTask != null) {
                    val result = pendingTask.await()
                    if (result.user != null) {
                        onAuthSuccess()
                        return@launch
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Pending OAuth sign-in check failed: ${e.message}")
            }

            val activity =
                context.findActivity() ?: run {
                    onUnauthenticated()
                    return@launch
                }
            val clientId =
                try {
                    context.getString(R.string.default_web_client_id)
                } catch (_: Exception) {
                    onUnauthenticated()
                    return@launch
                }

            val googleIdOption =
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(true)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(true)
                    .build()
            val request =
                GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

            try {
                val mutableContext = MutableContextWrapper(activity)
                val response =
                    withTimeoutOrNull(AUTO_SIGN_IN_TIMEOUT_MS) {
                        credentialManager.getCredential(mutableContext, request)
                    }
                val cred = response?.credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onUnauthenticated()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onUnauthenticated()
            }
        }
    }

    /**
     * Primary interactive Google Sign-In using Firebase Federated OAuthProvider ("google.com").
     * Uses Chrome Custom Tabs / Firebase Auth handler directly, avoiding Play Services Credential
     * Manager emulator cancellation issues while creating a full Google-authenticated FirebaseUser.
     */
    fun signInWithGoogleOAuth(
        context: Context,
        forceAccountChooser: Boolean = true,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        scope: CoroutineScope,
    ) {
        val activity =
            context.findActivity() ?: run {
                onAuthError("Unable to launch Google OAuth without an Activity context")
                return
            }

        val providerBuilder =
            OAuthProvider.newBuilder("google.com")
                .setScopes(listOf("email", "profile"))
        if (forceAccountChooser) {
            providerBuilder.addCustomParameter("prompt", "select_account")
        }
        val provider = providerBuilder.build()

        scope.launch {
            try {
                val pending = Firebase.auth.pendingAuthResult
                val result =
                    if (pending != null) {
                        pending.await()
                    } else {
                        Firebase.auth.startActivityForSignInWithProvider(activity, provider).await()
                    }
                if (result.user != null) {
                    onAuthSuccess()
                } else {
                    onAuthError("Google OAuth completed without returning a user session.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Google OAuth sign-in failed", e)
                onAuthError(
                    e.localizedMessage
                        ?: "Google OAuth sign-in failed or was closed before completing.",
                )
            }
        }
    }

    /**
     * Credential Manager interactive sign-in using GetSignInWithGoogleOption.
     * Kept compliant with single-option-per-request and MutableContextWrapper.
     */
    fun onGoogleSignInClicked(
        context: Context,
        credentialManager: CredentialManager,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        scope: CoroutineScope,
        onAuthCancelled: (String?) -> Unit = {},
    ) {
        val activity =
            context.findActivity() ?: run {
                onAuthError("Unable to launch Google Sign-In without an Activity context")
                return
            }
        val clientId =
            try {
                context.getString(R.string.default_web_client_id)
            } catch (_: Exception) {
                onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
                return
            }

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request =
            GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()

        scope.launch {
            try {
                val mutableContext = MutableContextWrapper(activity)
                val cred = credentialManager.getCredential(mutableContext, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onAuthError("Unexpected credential type returned by Google Sign-In")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                onAuthCancelled(
                    "Credential sheet returned cancelled (${e.message ?: "no token"}). Try Google Web OAuth instead.",
                )
            } catch (e: NoCredentialException) {
                Log.w(TAG, "No matching Credential Manager account found: ${e.message}", e)
                onAuthError(
                    "No ready Google credential found on this device. Use Google Web OAuth to sign in.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Google Sign-In failed", e)
                onAuthError(e.localizedMessage ?: "Sign in failed")
            }
        }
    }

    /**
     * Credential Manager One-Tap / Account Sheet using GetGoogleIdOption with
     * setFilterByAuthorizedAccounts(false) in its own separate GetCredentialRequest.
     */
    fun signInWithGoogleOneTapSheet(
        context: Context,
        credentialManager: CredentialManager,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        scope: CoroutineScope,
        onAuthCancelled: (String?) -> Unit = {},
    ) {
        val activity =
            context.findActivity() ?: run {
                onAuthError("Unable to open Google account sheet without an Activity context")
                return
            }
        val clientId =
            try {
                context.getString(R.string.default_web_client_id)
            } catch (_: Exception) {
                onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
                return
            }

        val googleIdOption =
            GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(clientId)
                .setAutoSelectEnabled(false)
                .build()
        val request =
            GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

        scope.launch {
            try {
                val mutableContext = MutableContextWrapper(activity)
                val cred = credentialManager.getCredential(mutableContext, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onAuthError("Unexpected credential type returned by Google One-Tap")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google One-Tap cancelled: ${e.message}", e)
                onAuthCancelled(
                    "One-Tap sheet was cancelled (${e.message ?: "no credential"}). Try Google Web OAuth.",
                )
            } catch (e: NoCredentialException) {
                Log.w(TAG, "Google One-Tap found no credentials: ${e.message}", e)
                onAuthError(
                    "No Google account available via One-Tap here. Use Google Web OAuth to sign in.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Google One-Tap sign-in failed", e)
                onAuthError(e.localizedMessage ?: "One-Tap sign-in failed")
            }
        }
    }

    /**
     * Switches the active Google account cleanly: clears stored Credential Manager selection and
     * opens the Google Web OAuth account chooser (`prompt=select_account`).
     */
    fun switchGoogleAccount(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onSwitched: () -> Unit,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Clear credential state before account switch: ${e.message}")
            }
            signInWithGoogleOAuth(
                context = context,
                forceAccountChooser = true,
                onAuthSuccess = onSwitched,
                onAuthError = onError,
                scope = scope,
            )
        }
    }

    suspend fun refreshUserProfileAndToken(user: FirebaseUser): Result<String?> =
        try {
            user.reload().await()
            val tokenResult = user.getIdToken(true).await()
            Result.success(tokenResult.signInProvider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    fun signOut(
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onBeforeAuthSignOut: suspend () -> Unit = {},
        onSignOutComplete: () -> Unit = {},
    ) {
        scope.launch {
            withContext(NonCancellable) {
                try {
                    onBeforeAuthSignOut()
                } catch (e: Exception) {
                    Log.w(TAG, "Pre-sign-out cleanup warning: ${e.message}")
                }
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
}
