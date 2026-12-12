package dev.bluehouse.bada.hypershare.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class ContentUriMetadata(
    val displayName: String,
    val mimeType: String,
    val totalBytes: Long,
)

interface DownloadSink {
    val outputStream: OutputStream
    val displayPathLabel: String
    val resultUri: Uri?

    fun commit()

    fun abort()
}

/**
 * Memory-safe ContentResolver streaming helper.
 * Never loads full files into ByteArrays or Bundles; streams via InputStream/OutputStream
 * in bounded chunk buffers and cleans up aborted MediaStore entries.
 */
object ContentResolverStreamSource {
    private const val COUNT_BUFFER_BYTES = 32 * 1024

    fun readMetadata(
        context: Context,
        uri: Uri,
    ): ContentUriMetadata {
        val resolver = context.contentResolver
        var displayName = ""
        var reportedSize = -1L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) {
                    displayName = cursor.getString(nameIdx).orEmpty()
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    reportedSize = cursor.getLong(sizeIdx)
                }
            }
        }

        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "shared_file"
        }

        val mimeType =
            resolver.getType(uri)?.takeIf { it.isNotBlank() }
                ?: "application/octet-stream"

        val totalBytes =
            if (reportedSize > 0L) {
                reportedSize
            } else {
                measureStreamLength(resolver, uri)
            }

        return ContentUriMetadata(
            displayName = displayName.take(255),
            mimeType = mimeType.take(128),
            totalBytes = totalBytes.coerceAtLeast(0L),
        )
    }

    fun readNextChunk(
        inputStream: InputStream,
        maxChunkBytes: Int,
    ): ByteArray? {
        val buffer = ByteArray(maxChunkBytes)
        var totalRead = 0
        while (totalRead < maxChunkBytes) {
            val bytesRead = inputStream.read(buffer, totalRead, maxChunkBytes - totalRead)
            if (bytesRead == -1) {
                break
            }
            totalRead += bytesRead
        }
        return when {
            totalRead == 0 -> null
            totalRead == maxChunkBytes -> buffer
            else -> buffer.copyOf(totalRead)
        }
    }

    fun openDownloadSink(
        context: Context,
        fileName: String,
        mimeType: String,
    ): DownloadSink {
        val sanitizedName = sanitizeFileName(fileName)
        val safeMime = mimeType.ifBlank { "application/octet-stream" }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values =
                ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, sanitizedName)
                    put(MediaStore.Downloads.MIME_TYPE, safeMime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/HyperShare")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
            val itemUri =
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Unable to create MediaStore download entry")
            val stream =
                resolver.openOutputStream(itemUri)
                    ?: run {
                        resolver.delete(itemUri, null, null)
                        throw IOException("Unable to open OutputStream for MediaStore download")
                    }
            return object : DownloadSink {
                override val outputStream: OutputStream = stream
                override val displayPathLabel: String = "Downloads/HyperShare/$sanitizedName"
                override val resultUri: Uri = itemUri

                override fun commit() {
                    runCatching { outputStream.close() }
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(itemUri, done, null, null)
                }

                override fun abort() {
                    runCatching { outputStream.close() }
                    runCatching { resolver.delete(itemUri, null, null) }
                }
            }
        }

        val downloadsRoot =
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val targetDir = File(downloadsRoot, "HyperShare").apply { mkdirs() }
        val targetFile = uniqueTargetFile(targetDir, sanitizedName)
        val tempFile = File(targetDir, "${targetFile.name}.part")
        val stream = FileOutputStream(tempFile)
        return object : DownloadSink {
            override val outputStream: OutputStream = stream
            override val displayPathLabel: String = targetFile.absolutePath
            override val resultUri: Uri = Uri.fromFile(targetFile)

            override fun commit() {
                runCatching { outputStream.close() }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
            }

            override fun abort() {
                runCatching { outputStream.close() }
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun measureStreamLength(
        resolver: ContentResolver,
        uri: Uri,
    ): Long {
        var total = 0L
        resolver.openInputStream(uri)?.use { stream ->
            val scratch = ByteArray(COUNT_BUFFER_BYTES)
            while (true) {
                val read = stream.read(scratch)
                if (read == -1) break
                total += read
            }
        }
        return total
    }

    private fun sanitizeFileName(raw: String): String =
        raw
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .ifBlank { "hypershare_${System.currentTimeMillis()}" }
            .take(180)

    private fun uniqueTargetFile(
        dir: File,
        name: String,
    ): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }
}
