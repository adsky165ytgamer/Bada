package dev.bluehouse.bada.hypershare.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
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
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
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
import java.security.MessageDigest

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

data class AppSigningInfo(
    val packageName: String,
    val sha1: String?,
    val sha256: String?,
    val matchesRegisteredDebugCert: Boolean,
)

enum class GoogleSignInMethod(val label: String) {
    FIREBASE_OAUTH("Google Web OAuth"),
    CREDENTIAL_ONE_TAP("Credential One-Tap"),
    CREDENTIAL_SIGN_IN_BUTTON("Sign in with Google Sheet"),
}

object AuthSessionManager {
    private const val TAG = "HyperShareAuth"
    private const val AUTO_SIGN_IN_TIMEOUT_MS = 3_500L
    const val REGISTERED_DEBUG_SHA1 = "36:2D:C0:D5:32:83:A4:41:B1:98:B8:F0:E3:03:AC:0D:9C:4E:9D:BE"
    const val REGISTERED_DEBUG_SHA256 = "2A:77:F2:75:AC:12:F5:30:1D:00:F3:96:5B:E5:B8:8E:40:E1:47:4E:B5:8A:58:E4:87:93:26:CB:A8:B8:44:B5"
    private const val REPO_DEBUG_SHA1 = "5A:A9:CE:9C:30:5C:5C:A5:01:A2:53:49:6D:E4:77:62:36:29:31:82"
    private const val REPO_DEBUG_SHA256 = "DC:C3:7E:1A:B9:EE:55:51:9B:95:A7:18:EE:3D:BB:CA:71:21:AB:F2:A3:97:79:FC:B0:DF:74:6A:FE:F9:1C:D8"
    const val FIREBASE_ANDROID_APP_SETTINGS_URL =
        "https://console.firebase.google.com/project/gen-lang-client-0410555856/settings/general/android:dev.bluehouse.bada"

    fun ensureFirebaseInitialized(context: Context): Boolean =
        runCatching {
            val appContext = context.applicationContext ?: context
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext) != null
            } else {
                true
            }
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun readAppSigningInfo(context: Context): AppSigningInfo {
        val packageName = context.packageName
        val signatureBytes =
            runCatching {
                val pm = context.packageManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info =
                        pm.getPackageInfo(
                            packageName,
                            PackageManager.GET_SIGNING_CERTIFICATES,
                        )
                    val signingInfo = info.signingInfo
                    val certs =
                        if (signingInfo?.hasMultipleSigners() == true) {
                            signingInfo.apkContentsSigners
                        } else {
                            signingInfo?.signingCertificateHistory
                        }
                    certs?.firstOrNull()?.toByteArray()
                } else {
                    val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                    info.signatures?.firstOrNull()?.toByteArray()
                }
            }.getOrNull()

        val sha1 = signatureBytes?.let { digestHex(it, "SHA-1") }
        val sha256 = signatureBytes?.let { digestHex(it, "SHA-256") }
        val matchesPrimary =
            sha1.equals(REGISTERED_DEBUG_SHA1, ignoreCase = true) &&
                sha256.equals(REGISTERED_DEBUG_SHA256, ignoreCase = true)
        val matchesRepoKeystore =
            sha1.equals(REPO_DEBUG_SHA1, ignoreCase = true) &&
                sha256.equals(REPO_DEBUG_SHA256, ignoreCase = true)
        return AppSigningInfo(
            packageName = packageName,
            sha1 = sha1,
            sha256 = sha256,
            matchesRegisteredDebugCert = matchesPrimary || matchesRepoKeystore,
        )
    }

    private fun digestHex(
        bytes: ByteArray,
        algorithm: String,
    ): String {
        val digest = MessageDigest.getInstance(algorithm).digest(bytes)
        return digest.joinToString(":") { b -> "%02X".format(b) }
    }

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
        if (!ensureFirebaseInitialized(context)) {
            onUnauthenticated()
            return
        }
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
                val response =
                    withTimeoutOrNull(AUTO_SIGN_IN_TIMEOUT_MS) {
                        credentialManager.getCredential(activity, request)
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
        ensureFirebaseInitialized(context)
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
            } catch (e: FirebaseAuthException) {
                Log.e(TAG, "Google OAuth sign-in failed (${e.errorCode})", e)
                if (e.errorCode == "ERROR_INVALID_CERT_HASH") {
                    val signingInfo = readAppSigningInfo(context)
                    onAuthError(
                        "Firebase rejected this APK's signing certificate (SHA-1: ${signingInfo.sha1 ?: "unknown"}). " +
                            "Add this SHA-1 & SHA-256 to Android app ${signingInfo.packageName} in Firebase Console below.",
                    )
                } else {
                    onAuthError(
                        e.localizedMessage
                            ?: "Google OAuth failed (${e.errorCode}).",
                    )
                }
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
     * Kept compliant with single-option-per-request and Activity context requirements.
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

        ensureFirebaseInitialized(context)
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onAuthError("Unexpected credential type returned by Google Sign-In")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                val reauthHint =
                    if (e.message?.contains("16") == true || e.message?.contains("reauth", ignoreCase = true) == true) {
                        val sha1 = readAppSigningInfo(context).sha1
                        " Play Services blocked token issuance ([16] Account reauth failed) — " +
                            "verify APK SHA-1 (${sha1 ?: "unknown"}) is added in Firebase Console."
                    } else {
                        " Try Google Web OAuth instead."
                    }
                onAuthCancelled(
                    "Credential sheet returned cancelled (${e.message ?: "no token"}).$reauthHint",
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

        ensureFirebaseInitialized(context)
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onAuthError("Unexpected credential type returned by Google One-Tap")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google One-Tap cancelled: ${e.message}", e)
                val reauthHint =
                    if (e.message?.contains("16") == true || e.message?.contains("reauth", ignoreCase = true) == true) {
                        val sha1 = readAppSigningInfo(context).sha1
                        " Verify APK SHA-1 (${sha1 ?: "unknown"}) is registered in Firebase Console."
                    } else {
                        " Try Google Web OAuth."
                    }
                onAuthCancelled(
                    "One-Tap sheet was cancelled (${e.message ?: "no credential"}).$reauthHint",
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
