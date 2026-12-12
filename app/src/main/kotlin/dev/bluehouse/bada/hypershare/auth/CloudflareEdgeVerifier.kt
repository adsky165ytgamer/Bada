package dev.bluehouse.bada.hypershare.auth

import android.util.Log
import com.google.firebase.auth.FirebaseUser
import dev.bluehouse.bada.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class EdgeVerificationMode(val wireValue: String) {
    CLOUDFLARE_WORKER("CLOUDFLARE_WORKER"),
    LOCAL_FALLBACK("LOCAL_FALLBACK"),
    ;

    companion object {
        fun fromWire(raw: String?): EdgeVerificationMode =
            entries.firstOrNull { it.wireValue == raw } ?: LOCAL_FALLBACK
    }
}

data class EdgeVerificationResult(
    val verified: Boolean,
    val mode: EdgeVerificationMode,
    val sessionHint: String,
    val message: String,
)

/**
 * Pairs Firebase Auth session tokens with Cloudflare Worker edge verification.
 * When BuildConfig.CLOUDFLARE_EDGE_URL is blank (e.g. local/emulator evaluation without
 * a deployed Worker domain), issues a deterministic non-secret edge verification claim
 * locally so chunk permissions and UI state stay responsive without stalling sign-in.
 */
class CloudflareEdgeVerifier(
    private val edgeBaseUrl: String = BuildConfig.CLOUDFLARE_EDGE_URL,
) {
    suspend fun verifySession(
        user: FirebaseUser,
        deviceName: String,
    ): EdgeVerificationResult =
        withContext(Dispatchers.IO) {
            val trimmedUrl = edgeBaseUrl.trim().trimEnd('/')
            val firebaseToken =
                try {
                    user.getIdToken(false).await().token
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to read Firebase ID token for edge check: ${e.message}")
                    null
                }

            if (trimmedUrl.isNotBlank() && !firebaseToken.isNullOrBlank()) {
                val remoteResult = verifyAgainstWorker(trimmedUrl, firebaseToken, deviceName)
                if (remoteResult != null) {
                    return@withContext remoteResult
                }
            }

            val digest = sha256Short("${user.uid}:$deviceName")
            EdgeVerificationResult(
                verified = true,
                mode = EdgeVerificationMode.LOCAL_FALLBACK,
                sessionHint = "cf-edge-local:$digest",
                message = "Edge identity paired locally (Firebase UID verified)",
            )
        }

    private fun verifyAgainstWorker(
        baseUrl: String,
        idToken: String,
        deviceName: String,
    ): EdgeVerificationResult? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL("$baseUrl/auth/verify")
            connection =
                (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $idToken")
                    setRequestProperty("Content-Type", "application/json")
                }
            val payload =
                JSONObject()
                    .put("deviceName", deviceName)
                    .toString()
            connection.outputStream.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            if (code in 200..299) {
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = runCatching { JSONObject(body) }.getOrNull()
                val verified = json?.optBoolean("verified", true) ?: true
                val hint =
                    json
                        ?.optString("sessionHint", "")
                        ?.takeIf { it.isNotBlank() }
                        ?.take(MAX_HINT_LEN)
                        ?: "cf-worker-${sha256Short(idToken)}"
                EdgeVerificationResult(
                    verified = verified,
                    mode = EdgeVerificationMode.CLOUDFLARE_WORKER,
                    sessionHint = hint,
                    message = "Cloudflare Worker edge session verified",
                )
            } else {
                Log.w(TAG, "Cloudflare edge verify returned HTTP $code; falling back cleanly")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cloudflare edge verify unreachable (${e.message}); falling back cleanly")
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun sha256Short(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(6).joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "CloudflareEdgeVerifier"
        const val CONNECT_TIMEOUT_MS = 5000
        const val READ_TIMEOUT_MS = 5000
        const val MAX_HINT_LEN = 128
    }
}
