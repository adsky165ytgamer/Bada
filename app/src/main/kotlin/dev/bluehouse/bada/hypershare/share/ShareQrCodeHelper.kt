package dev.bluehouse.bada.hypershare.share

import android.graphics.Bitmap
import dev.bluehouse.bada.send.QrBitmapRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ShareQrCodeHelper {
    suspend fun generateQrBitmap(
        shareUrl: String,
        sizePx: Int = 560,
    ): Bitmap? =
        withContext(Dispatchers.Default) {
            val sanitized = shareUrl.trim()
            if (sanitized.isBlank() || sizePx <= 0) {
                return@withContext null
            }
            runCatching { QrBitmapRenderer.render(sanitized, sizePx) }.getOrNull()
        }
}
