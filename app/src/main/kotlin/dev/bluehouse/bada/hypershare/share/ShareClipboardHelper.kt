package dev.bluehouse.bada.hypershare.share

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent

object ShareClipboardHelper {
    fun copyToClipboard(
        context: Context,
        label: String,
        text: String,
    ): Boolean {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        return true
    }

    fun shareShortLink(
        context: Context,
        title: String,
        shareUrl: String,
        recipientHint: String? = null,
    ) {
        val body =
            if (!recipientHint.isNullOrBlank()) {
                "HyperShare ($title) for $recipientHint: $shareUrl"
            } else {
                "HyperShare ($title): $shareUrl"
            }
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "HyperShare: $title")
                putExtra(Intent.EXTRA_TEXT, body)
            }
        context.startActivity(Intent.createChooser(intent, "Send HyperShare link"))
    }
}
