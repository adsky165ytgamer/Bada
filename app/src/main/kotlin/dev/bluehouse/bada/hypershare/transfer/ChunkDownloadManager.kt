package dev.bluehouse.bada.hypershare.transfer

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.firebase.Timestamp
import dev.bluehouse.bada.hypershare.data.db.ShareMetadataRepository
import dev.bluehouse.bada.hypershare.data.db.SharePayloadType
import dev.bluehouse.bada.hypershare.data.db.ShareRecord
import dev.bluehouse.bada.hypershare.data.db.ShareStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface ReceiveVerificationResult {
    data class Ready(val record: ShareRecord) : ReceiveVerificationResult

    data class Unavailable(val reason: String) : ReceiveVerificationResult
}

data class ReceiveDownloadOutcome(
    val record: ShareRecord,
    val savedDisplayPath: String,
    val savedUri: Uri?,
)

/**
 * Receive orchestrator:
 * 1. Fetch share metadata first and verify availability (status == READY) & expiry.
 * 2. For TEXT/LINK shares, expose text/url directly without touching file storage.
 * 3. For FILE shares, download bounded pairs of chunks with retry and stream directly
 *    to MediaStore.Downloads / File OutputStream via ContentResolver.
 */
class ChunkDownloadManager(
    private val appContext: Context,
    private val repository: ShareMetadataRepository,
    private val storageClient: ChunkStorageClient,
) {
    private val _downloadProgress = MutableStateFlow(TransferProgress())
    val downloadProgress: StateFlow<TransferProgress> = _downloadProgress.asStateFlow()

    suspend fun fetchAndVerifyShare(shareId: String): Result<ReceiveVerificationResult> {
        val fetched = repository.fetchShareForReceive(shareId)
        return fetched.map { record ->
            when {
                record == null -> ReceiveVerificationResult.Unavailable("No HyperShare found for code \"$shareId\".")
                record.statusEnum() == ShareStatus.CANCELLED ->
                    ReceiveVerificationResult.Unavailable("This share was cancelled by ${record.deviceName}.")
                record.statusEnum() == ShareStatus.EXPIRED || record.isExpiredNow(Timestamp.now().seconds) ->
                    ReceiveVerificationResult.Unavailable("This share has expired.")
                record.statusEnum() == ShareStatus.UPLOADING ->
                    ReceiveVerificationResult.Unavailable(
                        "Sender (${record.deviceName}) is still uploading (${record.uploadedChunks}/${record.totalChunks} chunks).",
                    )
                else -> ReceiveVerificationResult.Ready(record)
            }
        }
    }

    suspend fun downloadFileShare(record: ShareRecord): Result<ReceiveDownloadOutcome> =
        withContext(Dispatchers.IO) {
            if (record.payloadTypeEnum() != SharePayloadType.FILE) {
                return@withContext Result.failure(IllegalArgumentException("Share ${record.shareId} is not a FILE payload"))
            }
            if (record.statusEnum() != ShareStatus.READY || record.isExpiredNow()) {
                return@withContext Result.failure(IllegalStateException("Share ${record.shareId} is unavailable or expired"))
            }

            val totalChunks = record.totalChunks.toInt().coerceAtLeast(1)
            val sink =
                ContentResolverStreamSource.openDownloadSink(
                    context = appContext,
                    fileName = record.fileName,
                    mimeType = record.mimeType,
                )

            try {
                _downloadProgress.value =
                    TransferProgress(
                        shareId = record.shareId,
                        fileName = record.fileName,
                        completedChunks = 0L,
                        totalChunks = totalChunks.toLong(),
                        bytesTransferred = 0L,
                        totalBytes = record.totalBytes,
                        isActive = true,
                        statusLabel = "Downloading 0 / $totalChunks chunks",
                    )

                var bytesWritten = 0L
                val windowSize = ChunkedTransferEngine.MAX_ACTIVE_CHUNKS
                var startIdx = 0

                while (startIdx < totalChunks) {
                    val endIdx = minOf(startIdx + windowSize, totalChunks)
                    val orderedBuffers =
                        coroutineScope {
                            (startIdx until endIdx)
                                .map { chunkIdx ->
                                    async { downloadChunkWithRetry(record.shareId, chunkIdx) }
                                }.map { it.await() }
                        }

                    orderedBuffers.forEachIndexed { offset, chunkBytes ->
                        sink.outputStream.write(chunkBytes)
                        bytesWritten += chunkBytes.size
                        val completed = (startIdx + offset + 1).toLong()
                        _downloadProgress.value =
                            TransferProgress(
                                shareId = record.shareId,
                                fileName = record.fileName,
                                completedChunks = completed,
                                totalChunks = totalChunks.toLong(),
                                bytesTransferred = bytesWritten.coerceAtMost(record.totalBytes),
                                totalBytes = record.totalBytes,
                                isActive = true,
                                statusLabel = "Received chunk $completed / $totalChunks",
                            )
                    }
                    startIdx = endIdx
                }

                sink.outputStream.flush()
                sink.commit()

                _downloadProgress.value =
                    TransferProgress(
                        shareId = record.shareId,
                        fileName = record.fileName,
                        completedChunks = totalChunks.toLong(),
                        totalChunks = totalChunks.toLong(),
                        bytesTransferred = record.totalBytes,
                        totalBytes = record.totalBytes,
                        isActive = false,
                        statusLabel = "Saved to ${sink.displayPathLabel}",
                    )

                Result.success(
                    ReceiveDownloadOutcome(
                        record = record,
                        savedDisplayPath = sink.displayPathLabel,
                        savedUri = sink.resultUri,
                    ),
                )
            } catch (e: CancellationException) {
                sink.abort()
                _downloadProgress.value = TransferProgress()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Chunk download failed for ${record.shareId}: ${e.message}", e)
                sink.abort()
                _downloadProgress.value = TransferProgress()
                Result.failure(e)
            }
        }

    private suspend fun downloadChunkWithRetry(
        shareId: String,
        chunkIndex: Int,
    ): ByteArray {
        var lastError: Exception? = null
        repeat(ChunkedTransferEngine.MAX_CHUNK_RETRIES) { attempt ->
            try {
                return storageClient.downloadChunk(shareId, chunkIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Download chunk $chunkIndex attempt ${attempt + 1} failed: ${e.message}")
                if (attempt < ChunkedTransferEngine.MAX_CHUNK_RETRIES - 1) {
                    delay(RETRY_BASE_DELAY_MS * (1L shl attempt))
                }
            }
        }
        throw lastError ?: IOException("Chunk $chunkIndex download failed")
    }

    private companion object {
        const val TAG = "ChunkDownloadManager"
        const val RETRY_BASE_DELAY_MS = 250L
    }
}
