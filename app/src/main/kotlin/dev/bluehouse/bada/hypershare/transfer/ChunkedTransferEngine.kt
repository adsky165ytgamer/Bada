package dev.bluehouse.bada.hypershare.transfer

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.firebase.Timestamp
import dev.bluehouse.bada.hypershare.data.db.BlobStorageMode
import dev.bluehouse.bada.hypershare.data.db.ShareMetadataRepository
import dev.bluehouse.bada.hypershare.data.db.SharePayloadType
import dev.bluehouse.bada.hypershare.data.db.ShareRecord
import dev.bluehouse.bada.hypershare.data.db.ShareStatus
import dev.bluehouse.bada.hypershare.share.ShareLinkGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

data class TransferProgress(
    val shareId: String = "",
    val fileName: String = "",
    val completedChunks: Long = 0L,
    val totalChunks: Long = 0L,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val isActive: Boolean = false,
    val statusLabel: String = "",
) {
    val fraction: Float
        get() =
            when {
                totalBytes > 0L -> (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                totalChunks > 0L -> (completedChunks.toFloat() / totalChunks.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
}

/**
 * Streams files via ContentResolver in bounded 512 KB chunks with 1-2 concurrent chunk
 * uploads (Semaphore(2)) and exponential per-chunk retry.
 */
class ChunkedTransferEngine(
    private val appContext: Context,
    private val repository: ShareMetadataRepository,
    private val storageClient: ChunkStorageClient,
) {
    private val _uploadProgress = MutableStateFlow(TransferProgress())
    val uploadProgress: StateFlow<TransferProgress> = _uploadProgress.asStateFlow()

    suspend fun uploadFileShare(
        uri: Uri,
        ownerId: String,
        deviceName: String,
        edgeTokenHint: String?,
        expiryHours: Long = DEFAULT_EXPIRY_HOURS,
    ): Result<ShareRecord> =
        withContext(Dispatchers.IO) {
            var shareIdForCleanup: String? = null
            try {
                val meta = ContentResolverStreamSource.readMetadata(appContext, uri)
                require(meta.totalBytes <= MAX_SHARE_FILE_BYTES) {
                    "File exceeds 2 GiB HyperShare limit"
                }

                val chunkSize = DEFAULT_CHUNK_SIZE_BYTES
                val totalChunks =
                    if (meta.totalBytes == 0L) {
                        1L
                    } else {
                        ceil(meta.totalBytes.toDouble() / chunkSize.toDouble()).toLong().coerceAtLeast(1L)
                    }
                require(totalChunks <= MAX_CHUNK_COUNT) {
                    "File requires too many chunks ($totalChunks); max is $MAX_CHUNK_COUNT"
                }

                val shareId = ShareLinkGenerator.newShareId()
                shareIdForCleanup = shareId
                val shareUrl = ShareLinkGenerator.buildWebUrl(shareId)
                val expiresAt = Timestamp(Date(System.currentTimeMillis() + expiryHours * 3_600_000L))

                val initialRecord =
                    ShareRecord(
                        shareId = shareId,
                        ownerId = ownerId,
                        deviceName = deviceName,
                        payloadType = SharePayloadType.FILE.name,
                        fileName = meta.displayName,
                        mimeType = meta.mimeType,
                        totalBytes = meta.totalBytes,
                        chunkSize = chunkSize.toLong(),
                        totalChunks = totalChunks,
                        uploadedChunks = 0L,
                        status = ShareStatus.UPLOADING.name,
                        shareUrl = shareUrl,
                        expiresAt = expiresAt,
                        storageMode = storageClient.storageMode.name,
                        edgeTokenHint = edgeTokenHint,
                    )

                val created = repository.createShare(initialRecord).getOrThrow()

                _uploadProgress.value =
                    TransferProgress(
                        shareId = shareId,
                        fileName = meta.displayName,
                        completedChunks = 0L,
                        totalChunks = totalChunks,
                        bytesTransferred = 0L,
                        totalBytes = meta.totalBytes,
                        isActive = true,
                        statusLabel = "Streaming chunks (0 / $totalChunks)",
                    )

                streamAndUploadChunks(
                    uri = uri,
                    shareId = shareId,
                    fileName = meta.displayName,
                    chunkSize = chunkSize,
                    totalChunks = totalChunks,
                    totalBytes = meta.totalBytes,
                    storageMode = storageClient.storageMode,
                    edgeTokenHint = edgeTokenHint,
                )

                repository.updateUploadProgress(
                    shareId = shareId,
                    uploadedChunks = totalChunks,
                    status = ShareStatus.READY,
                    storageMode = storageClient.storageMode,
                    edgeTokenHint = edgeTokenHint,
                ).getOrThrow()

                _uploadProgress.value =
                    TransferProgress(
                        shareId = shareId,
                        fileName = meta.displayName,
                        completedChunks = totalChunks,
                        totalChunks = totalChunks,
                        bytesTransferred = meta.totalBytes,
                        totalBytes = meta.totalBytes,
                        isActive = false,
                        statusLabel = "Ready to share",
                    )

                Result.success(
                    created.copy(
                        uploadedChunks = totalChunks,
                        status = ShareStatus.READY.name,
                    ),
                )
            } catch (e: CancellationException) {
                shareIdForCleanup?.let { id ->
                    runCatching { storageClient.deleteShareBlobs(id) }
                    runCatching { repository.markShareStatus(id, ShareStatus.CANCELLED) }
                }
                _uploadProgress.value = TransferProgress()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Chunked file upload failed: ${e.message}", e)
                shareIdForCleanup?.let { id ->
                    runCatching { storageClient.deleteShareBlobs(id) }
                    runCatching { repository.markShareStatus(id, ShareStatus.CANCELLED) }
                }
                _uploadProgress.value = TransferProgress()
                Result.failure(e)
            }
        }

    private suspend fun streamAndUploadChunks(
        uri: Uri,
        shareId: String,
        fileName: String,
        chunkSize: Int,
        totalChunks: Long,
        totalBytes: Long,
        storageMode: BlobStorageMode,
        edgeTokenHint: String?,
    ) {
        val stream =
            appContext.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to open selected file via ContentResolver")

        val activeChunkGate = Semaphore(MAX_ACTIVE_CHUNKS)
        val completedCount = AtomicInteger(0)
        val transferredBytes = AtomicLong(0L)

        stream.use { input ->
            coroutineScope {
                var chunkIndex = 0
                if (totalBytes == 0L) {
                    activeChunkGate.withPermit {
                        uploadChunkWithRetry(shareId, 0, ByteArray(0))
                    }
                    completedCount.set(1)
                } else {
                    while (true) {
                        val chunkBytes = ContentResolverStreamSource.readNextChunk(input, chunkSize) ?: break
                        val currentIndex = chunkIndex
                        chunkIndex++

                        // Acquire semaphore BEFORE launching next read/upload so at most
                        // MAX_ACTIVE_CHUNKS buffers reside in RAM at any instant.
                        activeChunkGate.acquire()
                        launch {
                            try {
                                uploadChunkWithRetry(shareId, currentIndex, chunkBytes)
                                val done = completedCount.incrementAndGet().toLong()
                                val bytesDone = transferredBytes.addAndGet(chunkBytes.size.toLong())
                                _uploadProgress.value =
                                    TransferProgress(
                                        shareId = shareId,
                                        fileName = fileName,
                                        completedChunks = done,
                                        totalChunks = totalChunks,
                                        bytesTransferred = bytesDone.coerceAtMost(totalBytes),
                                        totalBytes = totalBytes,
                                        isActive = true,
                                        statusLabel = "Uploaded chunk $done of $totalChunks",
                                    )
                                if (done % PROGRESS_FLUSH_INTERVAL == 0L && done < totalChunks) {
                                    repository.updateUploadProgress(
                                        shareId = shareId,
                                        uploadedChunks = done,
                                        status = ShareStatus.UPLOADING,
                                        storageMode = storageMode,
                                        edgeTokenHint = edgeTokenHint,
                                    )
                                }
                            } finally {
                                activeChunkGate.release()
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun uploadChunkWithRetry(
        shareId: String,
        chunkIndex: Int,
        bytes: ByteArray,
    ) {
        var lastError: Exception? = null
        repeat(MAX_CHUNK_RETRIES) { attempt ->
            try {
                storageClient.uploadChunk(shareId, chunkIndex, bytes)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Chunk $chunkIndex attempt ${attempt + 1} failed: ${e.message}")
                if (attempt < MAX_CHUNK_RETRIES - 1) {
                    delay(RETRY_BASE_DELAY_MS * (1L shl attempt))
                }
            }
        }
        throw lastError ?: IOException("Chunk $chunkIndex upload failed")
    }

    suspend fun cleanupStorageForShare(shareId: String) {
        storageClient.deleteShareBlobs(shareId)
    }

    suspend fun pruneExpiredBlobs(activeShareIds: Set<String>): Int =
        storageClient.pruneExpiredBlobs(activeShareIds, BLOB_PRUNE_MAX_AGE_MS)

    companion object {
        private const val TAG = "ChunkedTransferEngine"
        const val DEFAULT_CHUNK_SIZE_BYTES = 512 * 1024 // 512 KB bounded buffer
        const val MAX_ACTIVE_CHUNKS = 2
        const val MAX_CHUNK_RETRIES = 3
        private const val RETRY_BASE_DELAY_MS = 250L
        private const val PROGRESS_FLUSH_INTERVAL = 2L
        private const val DEFAULT_EXPIRY_HOURS = 24L
        private const val MAX_SHARE_FILE_BYTES = 2_147_483_648L
        private const val MAX_CHUNK_COUNT = 10_000L
        private const val BLOB_PRUNE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    }
}
