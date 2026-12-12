package dev.bluehouse.bada.hypershare.data.db

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class SharePayloadType {
    TEXT,
    LINK,
    FILE,
    ;

    companion object {
        fun fromWire(raw: String?): SharePayloadType =
            entries.firstOrNull { it.name == raw } ?: TEXT
    }
}

enum class ShareStatus {
    UPLOADING,
    READY,
    EXPIRED,
    CANCELLED,
    ;

    companion object {
        fun fromWire(raw: String?): ShareStatus =
            entries.firstOrNull { it.name == raw } ?: UPLOADING
    }
}

enum class BlobStorageMode {
    LOCAL_BLOB,
    CLOUDFLARE_R2,
    ;

    companion object {
        fun fromWire(raw: String?): BlobStorageMode =
            entries.firstOrNull { it.name == raw } ?: LOCAL_BLOB
    }
}

@Keep
@IgnoreExtraProperties
data class UserSessionProfile(
    @DocumentId val docId: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val cloudflareVerified: Boolean = false,
    val edgeMode: String = "LOCAL_FALLBACK",
    val edgeSessionHint: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ShareRecord(
    @DocumentId val docId: String = "",
    val shareId: String = "",
    val ownerId: String = "",
    val deviceName: String = "",
    val payloadType: String = SharePayloadType.TEXT.name,
    val fileName: String = "",
    val mimeType: String = "text/plain",
    val totalBytes: Long = 0L,
    val chunkSize: Long = 0L,
    val totalChunks: Long = 0L,
    val uploadedChunks: Long = 0L,
    val status: String = ShareStatus.UPLOADING.name,
    val shareUrl: String = "",
    val expiresAt: Timestamp? = null,
    val textPayload: String? = null,
    val storageMode: String? = null,
    val edgeTokenHint: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun payloadTypeEnum(): SharePayloadType = SharePayloadType.fromWire(payloadType)

    fun statusEnum(): ShareStatus = ShareStatus.fromWire(status)

    fun storageModeEnum(): BlobStorageMode = BlobStorageMode.fromWire(storageMode)

    fun isExpiredNow(nowSeconds: Long = Timestamp.now().seconds): Boolean {
        if (statusEnum() == ShareStatus.EXPIRED || statusEnum() == ShareStatus.CANCELLED) {
            return true
        }
        val expiry = expiresAt ?: return false
        return expiry.seconds <= nowSeconds
    }
}
