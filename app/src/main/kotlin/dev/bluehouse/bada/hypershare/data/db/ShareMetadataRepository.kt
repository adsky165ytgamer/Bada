package dev.bluehouse.bada.hypershare.data.db

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import dev.bluehouse.bada.R
import dev.bluehouse.bada.hypershare.auth.EdgeVerificationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Date

class ShareMetadataRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id),
        ),
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    suspend fun upsertUserSession(
        userId: String,
        deviceName: String,
        edgeResult: EdgeVerificationResult,
    ): Result<Unit> {
        val docPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user session write." }
            require(VALID_ID_REGEX.matches(userId)) { "Invalid userId format" }
            val cleanDevice = deviceName.trim().ifBlank { "Android Device" }.take(MAX_DEVICE_NAME_LEN)
            val hint = edgeResult.sessionHint.trim().take(MAX_EDGE_SESSION_HINT_LEN).ifBlank { null }

            val docRef = db.collection(COLLECTION_USERS).document(userId)
            val existingSnapshot = docRef.get().await()
            if (existingSnapshot.exists()) {
                val updatePayload =
                    mapOf(
                        "deviceName" to cleanDevice,
                        "cloudflareVerified" to edgeResult.verified,
                        "edgeMode" to edgeResult.mode.wireValue,
                        "edgeSessionHint" to hint,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ).filterValues { it != null }
                docRef.update(updatePayload).await()
            } else {
                val createPayload =
                    mapOf(
                        "userId" to uid,
                        "deviceName" to cleanDevice,
                        "cloudflareVerified" to edgeResult.verified,
                        "edgeMode" to edgeResult.mode.wireValue,
                        "edgeSessionHint" to hint,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ).filterValues { it != null }
                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeMyShares(ownerId: String): Flow<List<ShareRecord>> =
        flow {
            val uid = requireUserId()
            check(uid == ownerId) { "Signed-in user mismatch for share list query." }
            val path = COLLECTION_SHARES
            emitAll(
                db.collection(COLLECTION_SHARES)
                    .whereEqualTo("ownerId", ownerId)
                    .snapshots()
                    .map { snapshot ->
                        snapshot
                            .toObjects(
                                ShareRecord::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                            ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                    }.catch { error ->
                        val firestoreError =
                            generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                        }
                        throw error
                    },
            )
        }

    suspend fun createShare(share: ShareRecord): Result<ShareRecord> {
        val docPath = "$COLLECTION_SHARES/${share.shareId}"
        return try {
            val uid = requireUserId()
            require(VALID_ID_REGEX.matches(share.shareId)) {
                "Share ID must be 1..128 URL-safe alphanumeric/dash/underscore characters"
            }
            val cleanDevice = share.deviceName.trim().ifBlank { "Android Device" }.take(MAX_DEVICE_NAME_LEN)
            val cleanFileName = share.fileName.trim().take(MAX_FILE_NAME_LEN)
            val cleanMimeType = share.mimeType.trim().ifBlank { "application/octet-stream" }.take(MAX_MIME_LEN)
            val cleanShareUrl = share.shareUrl.trim()
            require(cleanShareUrl.length in MIN_URL_LEN..MAX_URL_LEN) { "Invalid shareUrl length" }
            require(share.totalBytes in 0L..MAX_FILE_BYTES) { "Total bytes exceeds 2 GiB limit" }
            require(share.chunkSize in 0L..MAX_CHUNK_BYTES) { "Chunk size exceeds 1 MiB limit" }
            require(share.totalChunks in 0L..MAX_CHUNKS) { "Total chunks exceeds 10,000 limit" }
            require(share.uploadedChunks in 0L..share.totalChunks) { "Invalid uploadedChunks count" }

            val cleanText = share.textPayload?.take(MAX_TEXT_PAYLOAD_LEN)
            val nowMs = System.currentTimeMillis()
            val expiryTimestamp =
                share.expiresAt?.takeIf { it.toDate().time > nowMs + 10_000L }
                    ?: Timestamp(Date(nowMs + DEFAULT_EXPIRY_MILLIS))

            val payload =
                mapOf(
                    "shareId" to share.shareId,
                    "ownerId" to uid,
                    "deviceName" to cleanDevice,
                    "payloadType" to share.payloadTypeEnum().name,
                    "fileName" to cleanFileName,
                    "mimeType" to cleanMimeType,
                    "totalBytes" to share.totalBytes,
                    "chunkSize" to share.chunkSize,
                    "totalChunks" to share.totalChunks,
                    "uploadedChunks" to share.uploadedChunks,
                    "status" to share.statusEnum().name,
                    "shareUrl" to cleanShareUrl,
                    "expiresAt" to expiryTimestamp,
                    "textPayload" to cleanText,
                    "storageMode" to share.storageMode,
                    "edgeTokenHint" to share.edgeTokenHint?.take(MAX_EDGE_TOKEN_HINT_LEN),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterValues { it != null }

            db.collection(COLLECTION_SHARES)
                .document(share.shareId)
                .set(payload)
                .await()

            Result.success(
                share.copy(
                    docId = share.shareId,
                    ownerId = uid,
                    deviceName = cleanDevice,
                    fileName = cleanFileName,
                    mimeType = cleanMimeType,
                    shareUrl = cleanShareUrl,
                    expiresAt = expiryTimestamp,
                    textPayload = cleanText,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateUploadProgress(
        shareId: String,
        uploadedChunks: Long,
        status: ShareStatus,
        storageMode: BlobStorageMode? = null,
        edgeTokenHint: String? = null,
    ): Result<Unit> {
        val docPath = "$COLLECTION_SHARES/$shareId"
        return try {
            requireUserId()
            require(VALID_ID_REGEX.matches(shareId)) { "Invalid shareId" }
            val updateMap =
                mapOf(
                    "uploadedChunks" to uploadedChunks,
                    "status" to status.name,
                    "storageMode" to storageMode?.name,
                    "edgeTokenHint" to edgeTokenHint?.take(MAX_EDGE_TOKEN_HINT_LEN),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterValues { it != null }
            db.collection(COLLECTION_SHARES)
                .document(shareId)
                .update(updateMap)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markShareStatus(
        shareId: String,
        status: ShareStatus,
    ): Result<Unit> {
        val docPath = "$COLLECTION_SHARES/$shareId"
        return try {
            requireUserId()
            require(VALID_ID_REGEX.matches(shareId)) { "Invalid shareId" }
            require(status == ShareStatus.EXPIRED || status == ShareStatus.CANCELLED) {
                "Only EXPIRED or CANCELLED allowed on status transition"
            }
            db.collection(COLLECTION_SHARES)
                .document(shareId)
                .update(
                    mapOf(
                        "status" to status.name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun fetchShareForReceive(shareId: String): Result<ShareRecord?> {
        val trimmedId = shareId.trim()
        val docPath = "$COLLECTION_SHARES/$trimmedId"
        return try {
            requireUserId()
            require(VALID_ID_REGEX.matches(trimmedId)) { "Invalid share code format" }
            val snapshot =
                db.collection(COLLECTION_SHARES)
                    .document(trimmedId)
                    .get()
                    .await()
            if (!snapshot.exists()) {
                return Result.success(null)
            }
            val record =
                snapshot.toObject(
                    ShareRecord::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            Result.success(record)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteShare(shareId: String): Result<Unit> {
        val docPath = "$COLLECTION_SHARES/$shareId"
        return try {
            requireUserId()
            require(VALID_ID_REGEX.matches(shareId)) { "Invalid shareId" }
            db.collection(COLLECTION_SHARES)
                .document(shareId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun expireStaleShares(shares: List<ShareRecord>): Int {
        val nowSeconds = Timestamp.now().seconds
        var expiredCount = 0
        for (share in shares) {
            val status = share.statusEnum()
            val expiry = share.expiresAt
            if ((status == ShareStatus.READY || status == ShareStatus.UPLOADING) &&
                expiry != null &&
                expiry.seconds <= nowSeconds
            ) {
                val res = markShareStatus(share.shareId, ShareStatus.EXPIRED)
                if (res.isSuccess) {
                    expiredCount++
                }
            }
        }
        return expiredCount
    }

    companion object {
        const val COLLECTION_USERS = "users"
        const val COLLECTION_SHARES = "shares"
        const val MAX_TEXT_PAYLOAD_LEN = 32_768
        const val DEFAULT_EXPIRY_MILLIS = 24L * 60L * 60L * 1000L

        private const val MAX_DEVICE_NAME_LEN = 120
        private const val MAX_FILE_NAME_LEN = 255
        private const val MAX_MIME_LEN = 128
        private const val MIN_URL_LEN = 8
        private const val MAX_URL_LEN = 512
        private const val MAX_FILE_BYTES = 2_147_483_648L
        private const val MAX_CHUNK_BYTES = 1_048_576L
        private const val MAX_CHUNKS = 10_000L
        private const val MAX_EDGE_TOKEN_HINT_LEN = 128
        private const val MAX_EDGE_SESSION_HINT_LEN = 256

        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")
    }
}
