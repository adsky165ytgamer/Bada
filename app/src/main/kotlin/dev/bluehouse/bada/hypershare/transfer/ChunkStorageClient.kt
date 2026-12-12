package dev.bluehouse.bada.hypershare.transfer

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import dev.bluehouse.bada.BuildConfig
import dev.bluehouse.bada.hypershare.data.db.BlobStorageMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

interface ChunkStorageClient {
    val storageMode: BlobStorageMode

    suspend fun uploadChunk(
        shareId: String,
        chunkIndex: Int,
        bytes: ByteArray,
    )

    suspend fun downloadChunk(
        shareId: String,
        chunkIndex: Int,
    ): ByteArray

    suspend fun deleteShareBlobs(shareId: String)

    suspend fun pruneExpiredBlobs(
        activeShareIds: Set<String>,
        maxAgeMillis: Long,
    ): Int
}

/**
 * Disk-backed bounded blob storage under cacheDir/hypershare_blobs/{shareId}/.
 * Streams chunks directly to/from disk so RAM only holds active in-flight chunks,
 * and cleans up expired directories automatically.
 */
class LocalBlobChunkStorage(
    context: Context,
) : ChunkStorageClient {
    private val rootDir = File(context.applicationContext.cacheDir, "hypershare_blobs")

    override val storageMode: BlobStorageMode = BlobStorageMode.LOCAL_BLOB

    override suspend fun uploadChunk(
        shareId: String,
        chunkIndex: Int,
        bytes: ByteArray,
    ) = withContext(Dispatchers.IO) {
        val shareDir = shareDirectory(shareId).apply { mkdirs() }
        val chunkFile = File(shareDir, chunkFileName(chunkIndex))
        val tmpFile = File(shareDir, "${chunkFileName(chunkIndex)}.tmp")
        tmpFile.outputStream().use { out ->
            out.write(bytes)
            out.flush()
        }
        if (!tmpFile.renameTo(chunkFile)) {
            tmpFile.copyTo(chunkFile, overwrite = true)
            tmpFile.delete()
        }
        Unit
    }

    override suspend fun downloadChunk(
        shareId: String,
        chunkIndex: Int,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val chunkFile = File(shareDirectory(shareId), chunkFileName(chunkIndex))
            if (!chunkFile.exists()) {
                throw IOException("Missing local chunk $chunkIndex for share $shareId")
            }
            chunkFile.readBytes()
        }

    override suspend fun deleteShareBlobs(shareId: String) {
        withContext(Dispatchers.IO) {
            shareDirectory(shareId).deleteRecursively()
        }
    }

    override suspend fun pruneExpiredBlobs(
        activeShareIds: Set<String>,
        maxAgeMillis: Long,
    ): Int =
        withContext(Dispatchers.IO) {
            if (!rootDir.exists()) return@withContext 0
            val now = System.currentTimeMillis()
            var removed = 0
            rootDir.listFiles()?.forEach { dir ->
                if (!dir.isDirectory) return@forEach
                val isInactive = dir.name !in activeShareIds
                val isTooOld = (now - dir.lastModified()) > maxAgeMillis
                if (isInactive && isTooOld) {
                    if (dir.deleteRecursively()) {
                        removed++
                    }
                }
            }
            removed
        }

    private fun shareDirectory(shareId: String): File {
        val safeId = shareId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        return File(rootDir, safeId)
    }

    private fun chunkFileName(index: Int): String = "chunk_${index.toString().padStart(5, '0')}.bin"
}

/**
 * Cloudflare Worker + R2 chunk object storage client.
 * Routes chunks via signed Firebase ID token to BuildConfig.CLOUDFLARE_EDGE_URL.
 */
class CloudflareR2ChunkStorage(
    private val edgeBaseUrl: String,
    private val fallbackLocal: LocalBlobChunkStorage,
) : ChunkStorageClient {
    override val storageMode: BlobStorageMode = BlobStorageMode.CLOUDFLARE_R2

    private suspend fun bearerToken(): String {
        val user =
            Firebase.auth.currentUser
                ?: throw IllegalStateException("Authenticated Google user required for Cloudflare R2 upload")
        return user.getIdToken(false).await().token
            ?: throw IllegalStateException("Missing Firebase ID token for Cloudflare R2 request")
    }

    override suspend fun uploadChunk(
        shareId: String,
        chunkIndex: Int,
        bytes: ByteArray,
    ) = withContext(Dispatchers.IO) {
        val token = bearerToken()
        val base = edgeBaseUrl.trim().trimEnd('/')
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$base/chunks/$shareId/$chunkIndex")
            conn =
                (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setFixedLengthStreamingMode(bytes.size)
                }
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Cloudflare R2 chunk upload failed with HTTP $code")
            }
        } finally {
            conn?.disconnect()
        }
    }

    override suspend fun downloadChunk(
        shareId: String,
        chunkIndex: Int,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val token = bearerToken()
            val base = edgeBaseUrl.trim().trimEnd('/')
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$base/chunks/$shareId/$chunkIndex")
                conn =
                    (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = TIMEOUT_MS
                        readTimeout = TIMEOUT_MS
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("Cloudflare R2 chunk download failed with HTTP $code")
                }
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn?.disconnect()
            }
        }

    override suspend fun deleteShareBlobs(shareId: String) {
        withContext(Dispatchers.IO) {
            try {
                val token = bearerToken()
                val base = edgeBaseUrl.trim().trimEnd('/')
                val url = URL("$base/chunks/$shareId")
                val conn =
                    (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "DELETE"
                        connectTimeout = TIMEOUT_MS
                        readTimeout = TIMEOUT_MS
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                try {
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "R2 delete failed for $shareId: ${e.message}")
            }
            fallbackLocal.deleteShareBlobs(shareId)
        }
    }

    override suspend fun pruneExpiredBlobs(
        activeShareIds: Set<String>,
        maxAgeMillis: Long,
    ): Int = fallbackLocal.pruneExpiredBlobs(activeShareIds, maxAgeMillis)

    private companion object {
        const val TAG = "CloudflareR2Chunk"
        const val TIMEOUT_MS = 15_000
    }
}

object ChunkStorageFactory {
    fun create(
        context: Context,
        edgeBaseUrl: String = BuildConfig.CLOUDFLARE_EDGE_URL,
    ): ChunkStorageClient {
        val local = LocalBlobChunkStorage(context)
        val trimmed = edgeBaseUrl.trim()
        return if (trimmed.isNotBlank()) {
            CloudflareR2ChunkStorage(trimmed, local)
        } else {
            local
        }
    }
}
